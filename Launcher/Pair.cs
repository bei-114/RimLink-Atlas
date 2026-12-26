using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Security.Cryptography;
using System.Text;
using System.Xml;

namespace RimLink.AtlasLauncher
{
    // The launcher has no account handling and never issues a game command.
    // Installed paths are resolved locally. A release folder is not a new game profile.
    internal sealed class Pair
    {
        internal const string Channel = "rimlink-atlas-10";
        internal const string Instance = "RimLinkAtlas";
        internal readonly string Home, Pcl, Game;
        internal Pair(string home, string pcl, string game) {
            Home = Path.GetFullPath(home);
            Pcl = Path.GetFullPath(pcl);
            Game = Path.GetFullPath(game);
        }
        internal string Mailbox { get { return Path.Combine(Home, "Integration", "mailbox"); } }
        internal string Colony { get { return Path.Combine(Home, "Integration", "AtlasColony"); } }
        internal string Frames { get { return Path.Combine(Mailbox, "channels", Channel, "atlas"); } }
        internal string Profile { get { return Path.Combine(Pcl, ".minecraft", "versions", Instance); } }
        internal string World { get { return Path.Combine(Profile, "saves", Channel); } }
        internal string Client { get { return Path.Combine(Pcl, "Plain Craft Launcher 2.exe"); } }
        internal string Rim { get { return Path.Combine(Game, "RimWorld.exe"); } }
        internal string Mod { get { return Path.Combine(Game, "Mods", "MinecraftRimLinkDemo"); } }
        internal string Jar { get { return Path.Combine(Profile, "mods", "rimlink-" + Release.Version + ".jar"); } }
        internal string Dll { get { return Path.Combine(Mod, "Assemblies", "MinecraftRimLink.dll"); } }
        internal string Save { get; private set; }

        internal static Pair Local(string app) {
            string docs = Environment.GetFolderPath(Environment.SpecialFolder.MyDocuments);
            string original = JoinTicket.ProjectHome;
            string[] choices = {app, Path.Combine(app, "SharedWorld"), Path.Combine(app, "..", "SharedWorld"), original,
                Path.Combine(docs, @"deepseek-harness\default-workspace\minecraft-rimworld\SharedWorld")};
            string home = choices.FirstOrDefault(p => Directory.Exists(Path.Combine(p, "Integration", "AtlasColony", "Saves")));
            string game = Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.ProgramFilesX86),
                @"Steam\steamapps\common\RimWorld");
            return new Pair(home ?? original, Path.Combine(docs, "PCL2"), game);
        }

        private static void NeedFile(string path, string label) {
            if (!File.Exists(path)) throw new InvalidDataException("找不到" + label + "。" + Environment.NewLine + path);
        }
        internal static void CheckBuild(string path, string expected, string side) {
            NeedFile(path, side + " 模组");
            using (var input = File.OpenRead(path))
            using (var hash = SHA256.Create()) {
                string id = BitConverter.ToString(hash.ComputeHash(input)).Replace("-", "");
                if (!id.Equals(expected, StringComparison.OrdinalIgnoreCase))
                    throw new InvalidDataException(side + " 模组版本不匹配。请先保存并退出两个游戏，双击 Update-RimLink.cmd 更新配对模组。");
            }
        }
        // Only read the requested XML fields. No player names, inventories or login data are logged.
        static string Field(string path, string name) {
            var settings = new XmlReaderSettings { DtdProcessing = DtdProcessing.Prohibit, XmlResolver = null };
            using (var xml = XmlReader.Create(path, settings)) {
                if (xml.ReadToFollowing(name)) {
                    string text = xml.ReadElementContentAsString().Trim();
                    while (xml.Read()) { } // Reject truncated autosaves even if the channel appears near the top.
                    return text;
                }
            }
            return "";
        }
        static bool ModActive(string path) {
            using (var xml = XmlReader.Create(path, new XmlReaderSettings { DtdProcessing = DtdProcessing.Prohibit, XmlResolver = null })) {
                if (!xml.ReadToFollowing("activeMods")) return false;
                using (var active = xml.ReadSubtree()) {
                    while (active.ReadToFollowing("li")) {
                        if (active.ReadString().Trim().Equals("local.minecraft.rimlink", StringComparison.OrdinalIgnoreCase)) return true;
                    }
                }
            }
            return false;
        }
        string PickSave() {
            string folder = Path.Combine(Colony, "Saves");
            if (!Directory.Exists(folder)) throw new InvalidDataException("未找到配对殖民地。请在已配置 Atlas 的电脑上使用此入口。");
            foreach (var f in new DirectoryInfo(folder).GetFiles("*.rws")
                         .OrderByDescending(f => f.LastWriteTimeUtc).ThenBy(f => f.Name, StringComparer.OrdinalIgnoreCase)) {
                try {
                    if (Field(f.FullName, "rimLinkBoundChannel") == Channel) return Path.GetFileNameWithoutExtension(f.Name);
                } catch (XmlException) {
                    throw new InvalidDataException("无法读取存档 " + f.Name + "，请先检查文件，避免误读旧进度。");
                }
            }
            throw new InvalidDataException("找不到与 " + Channel + " 绑定的殖民地存档。请检查原配对目录。");
        }
        internal void Check() {
            Save = null;
            NeedFile(Client, " PCL 启动器");
            NeedFile(Rim, " RimWorld");
            NeedFile(Path.Combine(Profile, Instance + ".json"), " MC 联动实例");
            NeedFile(Path.Combine(World, "level.dat"), " MC 配对世界");
            string data = Path.Combine(World, "data", "rimlink_transfers.dat");
            NeedFile(data, " MC 频道记录");
            if (ChannelReader.Read(data) != Channel)
                throw new InvalidDataException("MC 世界绑定的频道与联动档不同。请检查 " + Channel + "。");
            NeedFile(Path.Combine(Mod, ".rimlink-demo-owned"), "专用模组标记");
            CheckBuild(Jar, Release.Jar, "Minecraft");
            CheckBuild(Dll, Release.Dll, "RimWorld");
            if (Directory.GetFiles(Path.GetDirectoryName(Jar), "rimlink*.jar").Length != 1)
                throw new InvalidDataException("RimLinkAtlas 中有多份联动模组，请仅保留一份启用的 RC8。");
            string mods = Path.Combine(Colony, "Config", "ModsConfig.xml");
            string ini = Path.Combine(Colony, "Config", "Mod_MinecraftRimLinkDemo_RimLinkMod.xml");
            NeedFile(mods, "独立殖民地配置");
            NeedFile(ini, "殖民地联动设置");
            if (!ModActive(mods) || !Field(ini, "receiverEnabled").Equals("true", StringComparison.OrdinalIgnoreCase)
                || Field(ini, "receiverChannel") != Channel)
                throw new InvalidDataException("请检查独立殖民地的 RimLink 模组是否启用，频道应为 " + Channel + "。");
            if (!Directory.Exists(Path.Combine(Mailbox, "channels", Channel)))
                throw new InvalidDataException("未找到原配对邮箱。请检查 SharedWorld 目录。");
            Save = PickSave();
        }
        internal ProcessStartInfo StartInfo() {
            var start = new ProcessStartInfo {
                FileName = Rim, WorkingDirectory = Game,
                Arguments = "-savedatafolder=\"" + Colony + "\" -screen-fullscreen 0 -screen-width 1152 -screen-height 768",
                UseShellExecute = false
            };
            var env = start.EnvironmentVariables;
            env["MINECRAFT_RIMLINK_DIR"] = Mailbox;
            env["RIMLINK_ATLAS_DATA"] = Colony;
            env["RIMLINK_ATLAS"] = "1";
            foreach (var key in new[] { "MINECRAFT_RIMLINK_DEMO", "MINECRAFT_RIMLINK_TESTWOOD", "MINECRAFT_RIMLINK_TEST",
                    "MINECRAFT_RIMLINK_ROUNDTRIP", "RIMLINK_ATLAS_PROBE" }) env[key] = "0";
            foreach (var key in new[] { "RIMLINK_DRIVER", "ATLAS_DUAL_LAB" }) env.Remove(key);
            return start;
        }
    }

    // MC stores both the active channel and historical per-transfer channels. Only
    // use the data.channel string in the compressed SavedData root compound.
    internal sealed class ChannelReader
    {
        readonly BinaryReader input;
        int left = 16 * 1024 * 1024;
        ChannelReader(BinaryReader r) { input = r; }
        static InvalidDataException Invalid() { return new InvalidDataException("无法确认 MC 频道。请检查存档的 rimlink_transfers.dat。"); }
        int Byte() { if (--left < 0) throw Invalid(); return input.ReadByte(); }
        int U16() { return Byte() * 256 + Byte(); }
        int Count() {
            int n = U16() << 16 | U16();
            if (n < 0 || n > left) throw Invalid();
            return n;
        }
        string Text() {
            int n = U16();
            if ((left -= n) < 0) throw Invalid();
            var data = input.ReadBytes(n);
            if (data.Length != n) throw Invalid();
            return Encoding.UTF8.GetString(data);
        }
        void SkipBytes(int n) {
            if (n < 0 || (left -= n) < 0) throw Invalid();
            while (n > 0) {
                int read = input.BaseStream.Read(buffer, 0, Math.Min(n, buffer.Length));
                if (read == 0) throw Invalid();
                n -= read;
            }
        }
        readonly byte[] buffer = new byte[4096];
        string channel;
        void Value(int kind, int depth, int route) {
            if (depth > 64) throw Invalid();
            switch (kind) {
                case 1: case 2: case 3: case 4: case 5: case 6:
                    SkipBytes(kind <= 4 ? 1 << (kind - 1) : kind == 5 ? 4 : 8);
                    return;
                case 7: case 11: case 12:
                    SkipBytes(Count() * (kind == 7 ? 1 : kind == 11 ? 4 : 8));
                    return;
                case 8:
                    if (route == 2) {
                        if (channel != null) throw Invalid();
                        channel = Text();
                    } else SkipBytes(U16());
                    return;
                case 9:
                    int type = Byte(), count = Count();
                    for (int i=0; i<count; i++) Value(type, depth+1, -1);
                    return;
                case 10:
                    int k;
                    while ((k = Byte()) != 0) {
                        string name = Text();
                        int next = route == 0 && name == "data" && k == 10 ? 1 :
                                   route == 1 && name == "channel" && k == 8 ? 2 : -1;
                        Value(k, depth+1, next);
                    }
                    return;
                default: throw Invalid();
            }
        }
        internal static string Read(string path) {
            using (var file = File.OpenRead(path))
            using (var zip = new GZipStream(file, CompressionMode.Decompress))
            using (var input = new BinaryReader(zip)) {
                var r = new ChannelReader(input);
                if (r.Byte() != 10) throw Invalid();
                r.Text();
                r.Value(10, 0, 0);
                if (r.channel == null || zip.ReadByte() >= 0) throw Invalid();
                return r.channel;
            }
        }
    }

    internal sealed class Pulse
    {
        internal Guid Session;
        internal int Sequence, Ack;
        internal long Stamp;
        internal static long Now { get { return (DateTime.UtcNow.Ticks - 621355968000000000L) / 10000L; } }
        internal static Pulse Read(string folder, bool rim, long since, long now) {
            try {
                string file = Path.Combine(folder, rim ? "rw.frame" : "mc.frame");
                using (var input = File.Open(file, FileMode.Open, FileAccess.Read, FileShare.ReadWrite | FileShare.Delete))
                using (var lines = new StreamReader(input, Encoding.UTF8)) {
                    if (input.Length == 0 || input.Length > 256 * 1024) return null;
                    var parts = (lines.ReadLine() ?? "").Split('\t');
                    var f = new Pulse();
                    if (parts.Length != (rim ? 8 : 18) || parts[0] != (rim ? "RW1" : "MC1")
                        || !long.TryParse(parts[1], out f.Stamp) || f.Stamp < since || f.Stamp <= now - 5000 || f.Stamp > now + 500
                        || !Guid.TryParseExact(parts[2], "D", out f.Session) || f.Session == Guid.Empty
                        || !int.TryParse(parts[3], out f.Sequence) || f.Sequence < 1
                        || (!rim && (!int.TryParse(parts[13], out f.Ack) || f.Ack < 0))) return null;
                    return f;
                }
            } catch (IOException) { return null; }
              catch (UnauthorizedAccessException) { return null; }
        }
        internal static bool Connected(Pulse mc, Pulse rw) {
            return mc != null && rw != null && mc.Session == rw.Session && mc.Ack > 0 && mc.Ack <= rw.Sequence;
        }
    }

}
