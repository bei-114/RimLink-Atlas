using System;
using System.Collections.Generic;
using System.IO;
using System.Xml;
using RimWorld;
using Verse;

namespace MinecraftRimLink
{
    public sealed partial class RimLinkGameComponent : GameComponent
    {
        private readonly Game game;
        private string boundChannel = "";
        private int boundMapId = -1;
        private int receiverId = -1;
        private int receiverX, receiverZ;
        private List<string> processed = new List<string>();
        private readonly HashSet<string> uncertain = new HashSet<string>(StringComparer.Ordinal);
        private List<OutgoingEntry> outgoing = new List<OutgoingEntry>();
        private readonly HashSet<string> badOutgoingAcks = new HashSet<string>(StringComparer.Ordinal);
        private string lastShipError = "";
        private IEnumerator<string> pendingFiles;
        private string enumeratingChannel;
        private int ticks;
        private bool runNewColonyTest;
        private string lastError = "";
        public string BoundChannel { get { return boundChannel; } }
        private ChestStatus chestStatus;
        private long chestReadAt;

        internal void ReadChestStatus(string[] rows)
        {
            chestStatus = ChestStatus.Read(rows);
            chestReadAt = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();
            ReadRestock(rows,chestReadAt);
        }

        internal ChestStatus ReceivingChest
        {
            get
            {
                long age = DateTimeOffset.UtcNow.ToUnixTimeMilliseconds() - chestReadAt;
                return age >= 0 && age <= 5000 ? chestStatus : null;
            }
        }

        internal string DepotReceipt
        {
            get
            {
                for (int i = outgoing.Count - 1; i >= 0; i--)
                {
                    OutgoingEntry entry = outgoing[i];
                    if (entry.Channel != boundChannel) continue;
                    string label;
                    switch (entry.State)
                    {
                        case "accepted": label = "已签收"; break;
                        case "reserved": label = "检查存档中"; break;
                        case "published": label = "等待 MC 签收"; break;
                        case "refunded": label = "已拒收，物品退到地图中心附近"; break;
                        default: label = "需核对记录，请勿重复发送"; break;
                    }
                    if (badOutgoingAcks.Contains(entry.Id) && (entry.State == "published" || entry.State == "reserved"))
                        label = "回执异常，需核对记录";
                    return entry.Item + " × " + entry.Count + "   ·   " + label + "   #" + entry.Id.Substring(0,8);
                }
                return "暂无发货记录";
            }
        }
        internal string IncomingReceipt
        {
            get
            {
                for (int i = processed.Count - 1; i >= 0; i--)
                {
                    if (String.IsNullOrEmpty(processed[i])) continue;
                    string[] p = processed[i].Split(':');
                    int amount;
                    if (p.Length == 4 && p[0] == boundChannel && Protocol.ValidId(p[1]) &&
                        Protocol.ValidItem(p[2]) && int.TryParse(p[3],out amount) && amount > 0 && amount <= 256)
                        return p[2] + " × " + amount + "   ·   已签收   #" + p[1].Substring(0,8);
                }
                return "暂无签收记录";
            }
        }

        private static readonly string[] OutgoingStates = { "reserved", "published", "accepted", "refunded", "rejected", "failed", "uncertain" };
        private static readonly string[] UnresolvedOutgoingStates = { "reserved", "published", "uncertain", "rejected" };

        public sealed class OutgoingEntry : IExposable
        {
            public string Id = "";
            public string Item = "";
            public string State = "";
            public string Channel = "";
            public int Count;
            public void ExposeData()
            {
                Scribe_Values.Look(ref Id, "id", "", false);
                Scribe_Values.Look(ref Item, "item", "", false);
                Scribe_Values.Look(ref State, "state", "", false);
                Scribe_Values.Look(ref Channel, "channel", "", false);
                Scribe_Values.Look(ref Count, "count", 0, false);
            }
        }

        public int UnresolvedOutgoingCount()
        {
            int count = 0;
            foreach (OutgoingEntry entry in outgoing) if (Array.IndexOf(UnresolvedOutgoingStates, entry.State) >= 0) count++;
            return count;
        }

        internal static string ItemOfDef(ThingDef def)
        {
            if (def==null || def.category!=ThingCategory.Item || def.MadeFromStuff || def.stackLimit<=1)return null;
            return Goods.Alias(def.defName);
        }

        // The wire format carries commodity counts only. Never turn rotten food into fresh supplies.
        private static string Shippable(Thing thing)
        {
            string item = ItemOfDef(thing.def);
            if (item == null || thing.stackCount <= 0 || !thing.Spawned) return null;
            CompRottable rot = thing.TryGetComp<CompRottable>();
            return rot == null || rot.Stage == RotStage.Fresh ? item : null;
        }

        private static bool AvailableForRestock(Thing thing)
        {
            return !thing.IsForbidden(Faction.OfPlayer)
                && !thing.Map.reservationManager.IsReservedByAnyoneOf(thing,Faction.OfPlayer);
        }

        internal static Dictionary<string,int> Stock(Building_Storage depot,bool restocking=false)
        {
            Dictionary<string,int> available = new Dictionary<string,int>(StringComparer.Ordinal);
            foreach(string kind in Goods.Items) available[kind] = 0;
            if (depot == null || !depot.Spawned) return available;
            Map map = depot.Map;
            foreach (IntVec3 cell in depot.AllSlotCellsList())
            {
                if (!cell.InBounds(map)) continue;
                foreach (Thing thing in cell.GetThingList(map))
                {
                    string item = Shippable(thing);
                    if (item != null && (!restocking || AvailableForRestock(thing)))
                        available[item] = (int)Math.Min(Int32.MaxValue,(long)available[item] + thing.stackCount);
                }
            }
            return available;
        }

        // Keep the original API for callers that still send the first available commodity.
        public void Ship(Building_Storage depot)
        {
            StopRestock("手动发货");
            Reserve(depot, null, 0, true, true);
        }

        internal void SendExact(Building_Storage depot, string item, int amount, bool allowOffline)
        {
            StopRestock("手动发货");
            Reserve(depot, item, amount, false, allowOffline);
        }

        /// Removes up to 256 mapped items from the depot, journals a reserved shipment, then creates a unique checkpoint.
        /// The request file is published only after the save flush is observed, mirroring the Minecraft sender's discipline.
        private void Reserve(Building_Storage depot, string chosen, int amount, bool automatic, bool allowOffline, bool restocking=false)
        {
            RimLinkMod mod = RimLinkMod.Instance;
            if (Current.Game != game || mod == null || !mod.Settings.Enabled || !Protocol.ValidChannel(boundChannel) || mod.Settings.Channel != boundChannel)
                throw new InvalidOperationException("Enable receiving in mod settings with a valid channel bound to this loaded game before shipping.");
            Map map = ChooseMap();
            if (map == null) throw new InvalidOperationException("The bound player home map must be loaded to ship.");
            if (!(depot is RimLinkSupplyDepot) || !depot.Spawned || depot.Map != map || depot.Faction != Faction.OfPlayer)
                throw new InvalidOperationException("Select a player-owned link depot on the bound map.");
            if (Current.Game.Info.permadeathMode) throw new InvalidOperationException("Shipping requires a reloadable test colony.");
            if (GameDataSaveLoader.SavingIsTemporarilyDisabled) throw new InvalidOperationException("Saving is temporarily disabled. Shipping is blocked until saving works.");
            if (UnresolvedOutgoingCount() > 0) throw new InvalidOperationException("Resolve the outstanding shipment first. Rejected/uncertain needs manual audit.");
            if (outgoing.Count >= 64) throw new InvalidOperationException("Outgoing journal is full. Audit accepted records first.");

            Dictionary<string,int> available = Stock(depot,restocking);
            ChestStatus chest = ReceivingChest;
            if (automatic)
            {
                foreach (string item in Goods.Items)
                {
                    if (available[item] == 0) continue;
                    chosen = item;
                    amount = Math.Min(256, available[item]);
                    break;
                }
                if (chosen == null) throw new InvalidOperationException("No shippable items on this depot.");
            }
            if (chest == null && !allowOffline) throw new InvalidOperationException("收货箱信息已超时，请重新确认。");
            DepotTransfer.Validate(available, chest, chosen, amount);

            string id = Guid.NewGuid().ToString("N");
            Request request = new Request { Id = id, Channel = boundChannel, Item = chosen, Count = amount };
            string directory = Protocol.ChannelSubDirectory(boundChannel, "rw-requests");
            string finalPath;
            string tempPath = Protocol.StageRwRequest(directory, request, out finalPath);

            OutgoingEntry entry = new OutgoingEntry();
            entry.Id = id; entry.Item = chosen; entry.Count = amount; entry.State = "reserved"; entry.Channel = boundChannel;

            List<Thing> removed = new List<Thing>();
            int removedCount = 0;
            try
            {
                foreach (IntVec3 cell in depot.AllSlotCellsList())
                {
                    if (removedCount >= amount) break;
                    if (!cell.InBounds(map)) continue;
                    List<Thing> snapshot = new List<Thing>(cell.GetThingList(map));
                    for (int i = snapshot.Count - 1; i >= 0 && removedCount < amount; i--)
                    {
                        Thing thing = snapshot[i];
                        if (Shippable(thing) != chosen || (restocking && !AvailableForRestock(thing))) continue;
                        int take = Math.Min(amount - removedCount, thing.stackCount);
                        Thing part = thing.SplitOff(take);
                        if (part == null || part.stackCount != take) throw new InvalidOperationException("SplitOff mismatch");
                        removedCount += take;
                        removed.Add(part);
                        if (part.Spawned) part.DeSpawn();
                    }
                }
                if (removedCount != amount) throw new InvalidOperationException("Removed " + removedCount + " of " + amount);
            }
            catch (Exception error)
            {
                RestoreSplit(map, removed, removedCount);
                try { File.Delete(tempPath); } catch { }
                throw new InvalidOperationException("Shipment aborted before publishing: " + error.Message);
            }
            outgoing.Add(entry);
            try
            {
                foreach (Thing part in removed) part.Destroy(DestroyMode.Vanish);
                if (!SaveReservation(entry)) throw new IOException("Checkpoint readback failed");
                Protocol.PublishStaged(tempPath, finalPath);
                entry.State = "published";
                Log.Message("[RimLink] Shipment published id=" + id + " item=" + chosen + " x" + amount + " channel=" + boundChannel);
                Messages.Message(LastShipment, MessageTypeDefOf.PositiveEvent, false);
            }
            catch (Exception error)
            {
                entry.State = "uncertain";
                throw new InvalidOperationException("Reserved shipment " + id + " needs audit; no retry or refund. " + error.Message);
            }
        }

        public string LastShipment
        {
            get
            {
                if (outgoing.Count == 0) return "";
                OutgoingEntry e = outgoing[outgoing.Count-1];
                return "RimLink " + e.Item + " x" + e.Count + " " + e.State + " " + e.Id;
            }
        }

        // Verify this exact reservation from the completed save. Never infer success
        // from timestamps, another colony's autosave or a path supplied by a save.
        private static bool SaveReservation(OutgoingEntry entry)
        {
            string name = "RimLink-" + entry.Id;
            string path = GenFilePaths.FilePathForSavedGame(name);
            if (File.Exists(path)) throw new IOException("Checkpoint already exists");
            GameDataSaveLoader.SaveGame(name);
            bool verified = false;
            XmlReaderSettings settings = new XmlReaderSettings { DtdProcessing = DtdProcessing.Prohibit, XmlResolver = null };
            using (XmlReader reader = XmlReader.Create(path, settings))
            {
                while (reader.Read())
                {
                    if (reader.NodeType != XmlNodeType.Element || reader.Name != "rimLinkOutgoing") continue;
                    XmlDocument doc = new XmlDocument();
                    doc.XmlResolver = null;
                    XmlNode list = doc.ReadNode(reader);
                    foreach (XmlNode row in list.ChildNodes)
                    {
                        if (row["id"] == null || row["id"].InnerText != entry.Id) continue;
                        verified = row["state"].InnerText == "reserved" && row["channel"].InnerText == entry.Channel
                            && row["item"].InnerText == entry.Item && row["count"].InnerText == entry.Count.ToString();
                    }
                }
            }
            return verified;
        }

        private static void RestoreSplit(Map map, List<Thing> removed, int expected)
        {
            int restored = 0;
            foreach (Thing part in removed)
            {
                try
                {
                    List<IntVec3> cells = FindDeliveryCells(map, 1);
                    if (cells.Count == 0) break;
                    Thing result = GenSpawn.Spawn(part, cells[0], map, WipeMode.Vanish);
                    if (Object.ReferenceEquals(result, part) && part.Spawned) restored += part.stackCount;
                }
                catch { }
            }
            if (restored != expected) Log.Error("[RimLink] Restore after aborted shipment is incomplete. restored=" + restored + " expected=" + expected);
        }

        private void ProcessOutgoing()
        {
            Map map = ChooseMap();
            if (map == null) return;
            foreach (OutgoingEntry entry in outgoing)
            {
                if (entry.Channel != boundChannel || (entry.State != "reserved" && entry.State != "published")) continue;
                Request request = new Request { Id = entry.Id, Channel = entry.Channel, Item = entry.Item, Count = entry.Count };
                try
                {
                    if (entry.State == "reserved")
                    {
                        string path = Path.Combine(Protocol.ChannelSubDirectory(entry.Channel,"rw-requests"),entry.Id + ".xml");
                        if (!File.Exists(path)) { entry.State = "uncertain"; Log.Warning("[RimLink] Unpublished reservation; inspect " + entry.Id); continue; }
                        Request disk = Protocol.ReadRequest(path,entry.Id,entry.Channel);
                        if (disk.Item != entry.Item || disk.Count != entry.Count) throw new InvalidDataException("Request payload mismatch");
                        entry.State = "published";
                        Log.Message("[RimLink] Recovered published shipment from checkpoint id=" + entry.Id);
                    }
                    string ack = Path.Combine(Protocol.ChannelSubDirectory(entry.Channel,"rw-acks"),entry.Id + ".xml");
                    if (!File.Exists(ack)) continue;
                    string status = Protocol.AckStatus(ack,request);
                    if (status == "accepted") entry.State = "accepted";
                    else
                    {
                        string failure;
                        bool safe;
                        entry.State = "uncertain";
                        if (Deliver(map,request,out failure,out safe)) entry.State = "refunded";
                        else Log.Error("[RimLink] Refund failed; manual audit needed " + entry.Id + " " + failure);
                    }
                    Log.Message("[RimLink] Shipment receipt " + LastShipment);
                    Messages.Message(LastShipment, MessageTypeDefOf.NeutralEvent, false);
                }
                catch (Exception error)
                {
                    if (badOutgoingAcks.Add(entry.Id)) Log.Warning("[RimLink] Invalid outbound receipt or request blocks refund. id=" + entry.Id + " " + error.Message);
                }
            }
        }

        public RimLinkGameComponent(Game game) { this.game = game; }

        internal bool ReceivesHere(RimLinkSupplyDepot depot)
        {
            return depot != null && depot.Spawned && receiverId == depot.thingIDNumber && receiverId > 0
                && depot.Map.uniqueID == boundMapId && depot.Faction == Faction.OfPlayer;
        }

        internal void SetReceiver(RimLinkSupplyDepot depot, bool enabled)
        {
            if (depot == null || !depot.Spawned || depot.Map != ChooseMap() || depot.Faction != Faction.OfPlayer) return;
            receiverId = enabled ? depot.thingIDNumber : -1;
            receiverX = depot.Position.x;
            receiverZ = depot.Position.z;
        }

        private RimLinkSupplyDepot Receiver(Map map)
        {
            IntVec3 target = new IntVec3(receiverX,0,receiverZ);
            if (receiverId <= 0 || map == null || !target.InBounds(map)) return null;
            foreach (Thing thing in target.GetThingList(map))
            {
                RimLinkSupplyDepot depot = thing as RimLinkSupplyDepot;
                if (ReceivesHere(depot)) return depot;
            }
            return null;
        }

        internal string ReceiverHint(RimLinkSupplyDepot depot)
        {
            RimLinkSupplyDepot receiver = Receiver(depot.Map);
            if (receiver == null) return "收货点    地图中心附近。点击「附近收货」可改为这里。";
            return "收货点    " + (receiver == depot ? "本站" : "其他中转站") + " " + receiver.Position + " 附近。空位不足时改送地图中心。";
        }
        private readonly Atlas atlas = new Atlas();
        public override void GameComponentOnGUI() { atlas.Gui(this); }
        public override void GameComponentUpdate()
        {
            atlas.UpdatePortraits(this);
            if (Current.Game == game && plan != null)
            {
                try { CheckRestock(); }
                catch (Exception error)
                {
                    StopRestock("无法确认当前连接和货架");
                    Log.Warning("[RimLink] Automatic supply disconnected: " + error.Message);
                }
            }
        }
        public void Bind(string channel)
        {
            if (channel != "" && !Protocol.ValidChannel(channel)) throw new ArgumentException("Invalid channel.");
            if (UnresolvedOutgoingCount() != 0) throw new InvalidOperationException("An outstanding shipment blocks rebinding.");
            Map target = null;
            if (channel != "")
            {
                foreach (Map map in Find.Maps) if (map.IsPlayerHome) { target = map; break; }
                if (target == null) throw new InvalidOperationException("A player home map is required to bind receiving.");
            }
            boundChannel = channel;
            StopRestock("频道更改");
            stockSample = null;
            chestStatus = null;
            if (target == null || target.uniqueID != boundMapId) receiverId = -1;
            boundMapId = target == null ? -1 : target.uniqueID;
            if (pendingFiles != null) { pendingFiles.Dispose(); pendingFiles = null; }
        }

        public override void ExposeData()
        {
            atlas.Expose();
            Scribe_Values.Look(ref boundChannel, "rimLinkBoundChannel", "", false);
            Scribe_Values.Look(ref boundMapId, "rimLinkBoundMapId", -1, false);
            Scribe_Values.Look(ref receiverId, "rimLinkReceiverId", -1, false);
            Scribe_Values.Look(ref receiverX, "rimLinkReceiverX", 0, false);
            Scribe_Values.Look(ref receiverZ, "rimLinkReceiverZ", 0, false);
            Scribe_Collections.Look(ref processed, "rimLinkProcessed", LookMode.Value);
            if (processed == null) processed = new List<string>();
            if (boundChannel == null || (boundChannel != "" && !Protocol.ValidChannel(boundChannel))) boundChannel = "";
            Scribe_Collections.Look(ref outgoing, "rimLinkOutgoing", LookMode.Deep);
            if (outgoing == null) outgoing = new List<OutgoingEntry>();
            if (Scribe.mode != LoadSaveMode.PostLoadInit) return;
            for (int i = outgoing.Count - 1; i >= 0; i--)
            {
                OutgoingEntry entry = outgoing[i];
                if (entry == null || !Protocol.ValidChannel(entry.Channel) || !Protocol.ValidId(entry.Id) || String.IsNullOrEmpty(entry.Item) || entry.Count < 1 || entry.Count > 256 || Array.IndexOf(OutgoingStates, entry.State) < 0)
                {
                    outgoing.RemoveAt(i);
                    continue;
                }
            }
            badOutgoingAcks.Clear();

        }

        public override void StartedNewGame()
        {
            // The normal game path never auto-binds. This is only an isolated new-game test.
            if (IsIsolatedTest()) runNewColonyTest = true;
        }

        public override void GameComponentTick()
        {
            if (Current.Game == game && ticks % 15 == 0) atlas.Tick(this);
            if (++ticks % 60 != 0 || Current.Game != game || Find.Maps.Count == 0) return;
            if (runNewColonyTest)
            {
                runNewColonyTest = false;
                try { NewColonyTest.Run(this); }
                catch (Exception error) { Log.Error("[RimLink] CHECK FAIL new-colony test " + error); }
            }
            RimLinkMod mod = RimLinkMod.Instance;
            if (mod == null || !mod.Settings.Enabled || !Protocol.ValidChannel(boundChannel) || mod.Settings.Channel != boundChannel) return;
            try { Scan(); lastError = ""; }
            catch (Exception error)
            {
                StopRestock("收货检查出错");
                string message = error.GetType().Name + ": " + error.Message;
                if (message != lastError) { Log.Warning("[RimLink] Receiver paused this scan. " + message); lastError = message; }
            }
            try { ProcessOutgoing(); lastShipError = ""; }
            catch (Exception error)
            {
                StopRestock("回执检查出错");
                string message = error.GetType().Name + ": " + error.Message;
                if (message != lastShipError) { Log.Warning("[RimLink] Outgoing processing paused this scan. " + message); lastShipError = message; }
            }
            try { TickRestock(); }
            catch (Exception error)
            {
                StopRestock("发货失败，请检查货运记录");
                Log.Warning("[RimLink] Automatic supply stopped: " + error.Message);
            }
        }

        internal static bool IsIsolatedTest()
        {
            if (Environment.GetEnvironmentVariable("MINECRAFT_RIMLINK_TEST") != "1") return false;
            string expected = Environment.GetEnvironmentVariable("MINECRAFT_RIMLINK_TEST_SAVEDATA");
            if (String.IsNullOrEmpty(expected) || !Path.IsPathFullyQualified(expected)) return false;
            string actual = Path.GetFullPath(GenFilePaths.SaveDataFolderPath).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar);
            return String.Equals(actual, Path.GetFullPath(expected).TrimEnd(Path.DirectorySeparatorChar, Path.AltDirectorySeparatorChar), StringComparison.OrdinalIgnoreCase) && Protocol.ValidChannel(Environment.GetEnvironmentVariable("MINECRAFT_RIMLINK_TEST_CHANNEL"));
        }

        public void Scan()
        {
            RimLinkMod mod = RimLinkMod.Instance;
            if (Current.Game != game || mod == null || !mod.Settings.Enabled || !Protocol.ValidChannel(boundChannel) || mod.Settings.Channel != boundChannel || Find.Maps.Count == 0) return;
            Map map = ChooseMap();
            if (map == null) return;
            string directory = Protocol.ChannelDirectory(boundChannel);
            string requests = Path.Combine(directory, "requests"), acks = Path.Combine(directory, "acks");
            if (!Directory.Exists(requests)) return;
            if (pendingFiles == null || enumeratingChannel != boundChannel)
            {
                if (pendingFiles != null) pendingFiles.Dispose();
                pendingFiles = Directory.EnumerateFiles(requests, "*.xml", SearchOption.TopDirectoryOnly).GetEnumerator();
                enumeratingChannel = boundChannel;
            }
            // Retain the enumerator across ticks so historical files cannot starve new ones.
            // Every enumerated file consumes budget, including invalid names and old receipts.
            int newDeliveries = 0;
            for (int examined = 0; examined < 128 && newDeliveries < 16; examined++)
            {
                bool hasNext;
                try { hasNext = pendingFiles.MoveNext(); }
                catch { pendingFiles.Dispose(); pendingFiles = null; throw; }
                if (!hasNext) { pendingFiles.Dispose(); pendingFiles = null; break; }
                string path = pendingFiles.Current;
                string id = Path.GetFileNameWithoutExtension(path);
                if (!Protocol.ValidId(id) || Path.GetFileName(path) != id + ".xml") continue;
                string key = boundChannel + ":" + id;
                if (uncertain.Contains(key)) continue;
                string ack = Path.Combine(acks, id + ".xml");
                Request request;
                try { request = Protocol.ReadRequest(path, id, boundChannel); }
                catch (Exception error)
                {
                    if (!File.Exists(ack)) Protocol.WriteAck(acks, id, boundChannel, false, 0, "Invalid request: " + error.Message);
                    continue;
                }
                string record = key + ":" + request.Item + ":" + request.Count;
                if (File.Exists(ack))
                {
                    try { if (Protocol.AcceptedAck(ack, request) && !processed.Contains(record)) processed.Add(record); }
                    catch (Exception error) { Log.Warning("[RimLink] Existing invalid receipt blocks delivery " + id + " " + error.Message); }
                    continue;
                }
                if (processed.Contains(record))
                {
                    Protocol.WriteAck(acks, id, boundChannel, true, request.Count, "Previously delivered to this save");
                    continue;
                }
                bool conflicting = false;
                foreach (string old in processed) if (old.StartsWith(key + ":", StringComparison.Ordinal)) { conflicting = true; break; }
                if (conflicting) { Protocol.WriteAck(acks, id, boundChannel, false, 0, "Request ID reused with another payload"); continue; }
                string stateDirectory = Path.Combine(directory, "receiver-state");
                Directory.CreateDirectory(stateDirectory);
                string inflight = Path.Combine(stateDirectory, id + ".inflight");
                if (File.Exists(inflight))
                {
                    uncertain.Add(key);
                    Log.Error("[RimLink] Durable in-flight marker without receipt or save ledger blocks retry. Inspect manually. id=" + id);
                    continue;
                }
                // A durable marker is written before touching the map. A crash can leave an
                // undelivered request blocked, which requires explicit manual reconciliation.
                using (FileStream marker = new FileStream(inflight, FileMode.CreateNew, FileAccess.Write, FileShare.None))
                {
                    byte[] bytes = System.Text.Encoding.UTF8.GetBytes(record);
                    marker.Write(bytes, 0, bytes.Length);
                    marker.Flush(true);
                }
                newDeliveries++;
                StopRestock("收到 MC 反向货物");
                string failure;
                bool rollbackSafe;
                if (Deliver(map, request, out failure, out rollbackSafe, Receiver(map)))
                {
                    // Record before writing the receipt. Both are separate from the next colony save.
                    processed.Add(record);
                    Protocol.WriteAck(acks, id, boundChannel, true, request.Count, "Delivered to colony");
                    Log.Message("[RimLink] Delivered " + request.Item + " x" + request.Count + " id=" + id + " map=" + map.uniqueID);
                }
                else if (rollbackSafe) Protocol.WriteAck(acks, id, boundChannel, false, 0, failure);
                else
                {
                    uncertain.Add(key);
                    Log.Error("[RimLink] Uncertain partial delivery, no refund-safe receipt. Inspect manually, do not resend. id=" + id + " " + failure);
                }
            }
        }

        internal Map ChooseMap()
        {
            foreach (Map map in Find.Maps) if (map.uniqueID == boundMapId && map.IsPlayerHome) return map;
            return null;
        }

        internal static List<IntVec3> FindDeliveryCells(Map map, int batches)
        {
            return FreeCellsNear(map, batches, map.Center, 40);
        }

        private static List<IntVec3> FreeCellsNear(Map map, int batches, IntVec3 center, int reach)
        {
            List<IntVec3> cells = new List<IntVec3>();
            // Empty cells prevent merges and ensure rollback owns every affected stack.
            for (int radius = 0; radius <= reach && cells.Count < batches; radius++)
                for (int dx = -radius; dx <= radius && cells.Count < batches; dx++)
                    for (int dz = -radius; dz <= radius && cells.Count < batches; dz++)
                    {
                        if (Math.Abs(dx) != radius && Math.Abs(dz) != radius) continue;
                        IntVec3 cell = new IntVec3(center.x + dx, 0, center.z + dz);
                        if (cell.InBounds(map) && !cell.Fogged(map) && cell.Standable(map) && cell.GetThingList(map).Count == 0) cells.Add(cell);
                    }
            return cells;
        }

        private static bool Deliver(Map map, Request request, out string failure, out bool rollbackSafe, RimLinkSupplyDepot receiver = null)
        {
            failure = "";
            rollbackSafe = true;
            string defName = Goods.DefFor(request.Item);
            if (defName == null) { failure = "Unknown item"; return false; }
            ThingDef def = DefDatabase<ThingDef>.GetNamedSilentFail(defName);
            if (def == null || ItemOfDef(def)!=request.Item) { failure = "Item definition unavailable"; return false; }
            int batches = 1 + (request.Count - 1) / def.stackLimit;
            List<IntVec3> cells = receiver == null ? null : FreeCellsNear(map,batches,receiver.Position,8);
            if (cells == null || cells.Count != batches) cells = FindDeliveryCells(map,batches);
            if (cells.Count != batches) { failure = "Not enough empty walkable delivery cells near map center"; return false; }
            List<Thing> created = new List<Thing>();
            try
            {
                int remaining = request.Count, total = 0;
                for (int i = 0; i < batches; i++)
                {
                    int amount = Math.Min(remaining, def.stackLimit);
                    Thing thing = ThingMaker.MakeThing(def);
                    created.Add(thing);
                    thing.stackCount = amount;
                    Thing result = GenSpawn.Spawn(thing, cells[i], map, WipeMode.Vanish);
                    if (!Object.ReferenceEquals(result, thing) || !thing.Spawned || thing.Map != map || thing.Position != cells[i] || thing.stackCount != amount) throw new InvalidOperationException("Spawn validation failed for batch " + i);
                    remaining -= amount;
                    total += thing.stackCount;
                }
                int observed = 0;
                foreach (Thing thing in created)
                {
                    if (!thing.Spawned || thing.Map != map) throw new InvalidOperationException("A generated batch disappeared.");
                    observed += thing.stackCount;
                }
                if (remaining != 0 || total != request.Count || observed != request.Count) throw new InvalidOperationException("Generated total does not match request.");
                return true;
            }
            catch (Exception error)
            {
                failure = "Delivery failed: " + error.Message;
                foreach (Thing thing in created)
                {
                    try { if (!thing.Destroyed) thing.Destroy(DestroyMode.Vanish); }
                    catch { rollbackSafe = false; }
                    if (thing.Spawned || !thing.Destroyed) rollbackSafe = false;
                }
                return false;
            }
        }
    }
}
