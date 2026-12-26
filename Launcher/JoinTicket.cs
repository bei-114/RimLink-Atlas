using System;
using System.Diagnostics;
using System.Globalization;
using System.IO;
using System.Text;

namespace RimLink.AtlasLauncher
{
    // The independent MC process reads this outside both the save and the modpack.
    // Match AtlasLaunch.project exactly. A project ticket can only name its own mailbox.
    public static class JoinTicket
    {
        public static string ProjectHome {
            get { return Path.Combine(Environment.GetFolderPath(Environment.SpecialFolder.UserProfile),
                @"Documents\deepseek-harness\default-workspace\minecraft-rimworld\SharedWorld"); }
        }
        public static string Root(string mailbox) {
            string integration = Path.Combine(ProjectHome, "Integration");
            if (Path.GetFullPath(mailbox).Equals(Path.Combine(integration, "mailbox"), StringComparison.OrdinalIgnoreCase))
                return integration;
            return Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData);
        }
        static string Location(string local, string channel) {
            if (!System.Text.RegularExpressions.Regex.IsMatch(channel, @"\Arimlink-atlas-[0-9]{2}\z")
                || !Path.IsPathRooted(local)) throw new InvalidDataException("找不到本机联动目录。");
            string dir = Path.Combine(local, "RimLinkAtlas");
            Directory.CreateDirectory(dir);
            return Path.Combine(dir, channel + ".join");
        }
        // Test a disposable sibling, never truncate or refresh an existing session.
        public static void Probe(string local, string channel) {
            try {
                string file = Location(local, channel);
                if (Directory.Exists(file) || File.Exists(file) &&
                    (File.GetAttributes(file) & (FileAttributes.ReadOnly | FileAttributes.ReparsePoint)) != 0)
                    throw new UnauthorizedAccessException();
                string probe = file + "." + Guid.NewGuid().ToString("N") + ".tmp";
                using (var stream = new FileStream(probe, FileMode.CreateNew, FileAccess.ReadWrite,
                    FileShare.None, 128, FileOptions.DeleteOnClose)) {
                    stream.WriteByte(42);
                    stream.Position = 0;
                    if (stream.ReadByte() != 42) throw new IOException();
                }
            } catch (Exception e) {
                if (!(e is IOException) && !(e is UnauthorizedAccessException)) throw;
                throw new InvalidOperationException("无法写入配对目录。请在原安装目录使用联动助手。"
                    + Environment.NewLine + Path.Combine(local,"RimLinkAtlas"), e);
            }
        }
        static string Millis(DateTime utc) {
            return ((utc.Ticks - 621355968000000000L) / 10000L).ToString(CultureInfo.InvariantCulture);
        }
        public static void Write(string local, string channel, string world, string mailbox, Process colony) {
            if (colony.HasExited)
                throw new InvalidOperationException("RimWorld 已退出，请检查游戏后重试。");
            string file = Location(local, channel);
            string stage = file + "." + Guid.NewGuid().ToString("N") + ".tmp";
            string[] rows = { "ATLAS-JOIN-1", Millis(DateTime.UtcNow),
                colony.Id.ToString(CultureInfo.InvariantCulture), Millis(colony.StartTime.ToUniversalTime()),
                Path.GetFullPath(world), Path.GetFullPath(mailbox) };
            try {
                File.WriteAllLines(stage, rows, new UTF8Encoding(false));
                if (File.Exists(file)) File.Replace(stage, file, null);
                else File.Move(stage, file);
            } finally { if (File.Exists(stage)) File.Delete(stage); }
        }
    }
}
