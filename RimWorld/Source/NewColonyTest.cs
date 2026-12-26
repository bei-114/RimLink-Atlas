using System;
using System.IO;
using System.Collections.Generic;
using Verse;
using RimWorld;

namespace MinecraftRimLink
{
    public static class NewColonyTest
    {
        private static int Count(Map map, string defName)
        {
            int count = 0;
            foreach (Thing thing in map.listerThings.AllThings) if (thing.def.defName == defName) count += thing.stackCount;
            return count;
        }

        private static void Check(bool condition, string label)
        {
            if (!condition) throw new InvalidOperationException("CHECK FAIL " + label);
            Log.Message("[RimLink] CHECK PASS " + label);
        }

        public static void Run(RimLinkGameComponent component)
        {
            if (!RimLinkGameComponent.IsIsolatedTest()) throw new InvalidOperationException("Isolated test environment is required.");
            string channel = Environment.GetEnvironmentVariable("MINECRAFT_RIMLINK_TEST_CHANNEL");
            RimLinkMod mod = RimLinkMod.Instance;
            mod.Settings.Enabled = true;
            mod.Settings.Channel = channel;
            component.Bind(channel);
            Map map = component.ChooseMap();
            Check(map != null, "new colony map exists id=" + (map == null ? "none" : map.uniqueID.ToString()));
            Log.Message("[RimLink] CHECK test started only from StartedNewGame in " + GenFilePaths.SaveDataFolderPath);
            if (Environment.GetEnvironmentVariable("MINECRAFT_RIMLINK_ROUNDTRIP") == "1")
            {
                RoundTrip(component, map, channel);
                return;
            }
            // Test requests use fresh IDs. Never overwrite a request or receipt from Minecraft.
            string directory = Protocol.ChannelDirectory(channel);
            string requests = Path.Combine(directory, "requests"), acks = Path.Combine(directory, "acks");
            List<Request> tests = new List<Request>();
            string[] items = { "wood", "iron", "food" }, defs = { "WoodLog", "Steel", "RawCorn" };
            int[] before = new int[3];
            for (int i = 0; i < items.Length; i++)
            {
                before[i] = Count(map, defs[i]);
                Request request = new Request { Id = Guid.NewGuid().ToString("N"), Channel = channel, Item = items[i], Count = 256 };
                Check(Protocol.WriteRequest(requests, request), "write test request " + items[i]);
                tests.Add(request);
            }
            component.Scan();
            int[] after = new int[3];
            for (int i = 0; i < items.Length; i++)
            {
                after[i] = Count(map, defs[i]);
                // Existing queued Minecraft requests can add more of the same resource.
                Check(after[i] >= before[i] + 256, "real map " + defs[i] + " before=" + before[i] + " after=" + after[i] + " delta>=256");
                Check(Protocol.AcceptedAck(Path.Combine(acks, tests[i].Id + ".xml"), tests[i]), "accepted exact count=256 " + items[i]);
            }
            component.Scan();
            for (int i = 0; i < items.Length; i++) Check(Count(map, defs[i]) == after[i], "duplicate scan no increase " + defs[i]);
            // Remove only this test's own receipt to exercise the save-component ledger path.
            string ownAck = Path.Combine(acks, tests[0].Id + ".xml");
            Check(Path.GetFileName(ownAck) == tests[0].Id + ".xml", "test receipt ownership");
            File.Delete(ownAck);
            component.Scan();
            Check(Count(map, defs[0]) == after[0] && Protocol.AcceptedAck(ownAck, tests[0]), "component ledger deduplicates missing receipt");
            Request bad = new Request { Id = Guid.NewGuid().ToString("N"), Channel = channel, Item = "unsupported-test-item", Count = 1 };
            Check(Protocol.WriteRequest(requests, bad), "write invalid-item test request");
            component.Scan();
            string badAck = Path.Combine(acks, bad.Id + ".xml");
            Check(File.Exists(badAck) && !Protocol.AcceptedAck(badAck, bad), "unknown item rejected");
            // Save only this new, explicitly isolated test colony. Never replace an existing save.
            string savePath = GenFilePaths.FilePathForSavedGame(channel);
            Check(!File.Exists(savePath), "new test save target is unused " + savePath);
            mod.WriteSettings();
            GameDataSaveLoader.SaveGame(channel);
            Check(File.Exists(savePath) && new FileInfo(savePath).Length > 0, "NEW_COLONY_SAVED file=" + savePath + " bytes=" + new FileInfo(savePath).Length);
            Log.Message("[RimLink] CHECK PASS NEW_COLONY_TEST_COMPLETE channel=" + channel + " map=" + map.uniqueID + " real ThingMaker/GenSpawn, no old save loaded by this mod");
        }

        private static void RoundTrip(RimLinkGameComponent component, Map map, string channel)
        {
            string folder = Protocol.ChannelDirectory(channel);
            string[] files = Directory.GetFiles(Path.Combine(folder,"requests"),"*.xml");
            Check(files.Length == 1, "one actual Minecraft request");
            Request input = Protocol.ReadRequest(files[0],Path.GetFileNameWithoutExtension(files[0]),channel);
            string ack = Path.Combine(folder,"acks",input.Id + ".xml");
            Check(input.Item == "wood" && input.Count == 16 && !File.Exists(ack), "fresh wood x16 id=" + input.Id);
            if (File.Exists(GenFilePaths.FilePathForSavedGame(channel))) throw new IOException("Test colony already exists");
            HashSet<Thing> original = new HashSet<Thing>(map.listerThings.AllThings);
            int before = Count(map,"WoodLog");
            var mod = RimLinkMod.Instance;
            mod.Settings.Enabled = false;
            component.Scan();
            mod.Settings.Enabled = true;
            mod.Settings.Channel = "mismatched-channel";
            component.Scan();
            Check(Count(map,"WoodLog") == before && !File.Exists(ack), "disabled and mismatched settings do not deliver");
            mod.Settings.Channel = channel;
            mod.WriteSettings();
            component.Scan();
            int after = Count(map,"WoodLog");
            Check(after == before + 16 && Protocol.AcceptedAck(ack,input), "WoodLog before=" + before + " after=" + after + " accepted id=" + input.Id);
            component.Scan();
            Check(Count(map,"WoodLog") == after, "duplicate scan unchanged");
            Thing cargo = null;
            foreach (Thing thing in map.listerThings.AllThings)
                if (!original.Contains(thing) && thing.def.defName == "WoodLog") cargo = thing;
            Check(cargo != null && cargo.stackCount == 16, "identified exact newly spawned stack " + cargo);
            ThingDef definition = DefDatabase<ThingDef>.GetNamed("RimLinkSupplyDepot");
            RimLinkSupplyDepot depot = (RimLinkSupplyDepot)ThingMaker.MakeThing(definition,ThingDefOf.WoodLog);
            depot.SetFaction(Faction.OfPlayer);
            foreach (IntVec3 cell in RimLinkGameComponent.FindDeliveryCells(map,96))
            {
                IntVec3 left = new IntVec3(cell.x-1,0,cell.z), right = new IntVec3(cell.x+1,0,cell.z);
                if (!left.Standable(map) || !right.Standable(map) || left.GetThingList(map).Count != 0 || right.GetThingList(map).Count != 0) continue;
                GenSpawn.Spawn(depot,cell,map,Rot4.North,WipeMode.Vanish);
                break;
            }
            Check(depot.Spawned && depot.Map == map,"spawned depot at " + depot.Position);
            cargo.DeSpawn();
            GenSpawn.Spawn(cargo,depot.Position,map,WipeMode.Vanish);
            Check(cargo.Spawned && Count(map,"WoodLog")==after,"moved exact stack onto depot");
            Command_Action command = null;
            foreach (Gizmo gizmo in depot.GetGizmos())
            {
                Command_Action action = gizmo as Command_Action;
                if (action != null && action.defaultLabel == "跨界物资") command = action;
            }
            Check(command != null,"found shipping gizmo");
            command.action();
            DepotWindow window = Find.WindowStack.WindowOfType<DepotWindow>();
            Check(window != null && Count(map,"WoodLog")==after, "opened supply selection without debiting");
            window.Dispatch("wood",16,true);
            window.Close();
            Check(component.LastShipment.Contains("published") && Count(map,"WoodLog")==before && cargo.Destroyed, "depot debited WoodLog after=" + Count(map,"WoodLog") + " " + component.LastShipment);
            bool blocked=false;
            try { component.Ship(depot); } catch (InvalidOperationException error) { blocked=error.Message.Contains("outstanding"); }
            Check(blocked,"second shipment blocked");
            GameDataSaveLoader.SaveGame(channel);
            Check(File.Exists(GenFilePaths.FilePathForSavedGame(channel)),"ROUNDTRIP_SAVED "+channel);
        }
    }
}
