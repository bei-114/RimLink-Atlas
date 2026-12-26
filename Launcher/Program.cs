using System;
using System.Diagnostics;
using System.IO;
using System.Threading;
using System.Windows.Forms;

namespace RimLink.AtlasLauncher
{
    internal sealed class Session : IDisposable
    {
        internal readonly Pair Pair;
        internal long Since;
        Process colony;
        internal bool StartedRim { get { return colony != null && !colony.HasExited; } }
        internal Session(Pair pair) { Pair = pair; }
        internal static Process FindColony(Pair pair) {
            var existing = Process.GetProcessesByName("RimWorld");
            if (existing.Length == 0) return null;
            bool matched = false;
            try {
                if (existing.Length == 1 && string.Equals(existing[0].MainModule.FileName, pair.Rim, StringComparison.OrdinalIgnoreCase)) {
                    // Query only this RimWorld process. PCL and Java arguments may contain private account data.
                    string query = "SELECT CommandLine FROM Win32_Process WHERE ProcessId=" + existing[0].Id;
                    using (var lookup = new System.Management.ManagementObjectSearcher(query))
                    using (var result = lookup.Get()) {
                        foreach(System.Management.ManagementObject row in result) using (row) {
                            var args = (string)row["CommandLine"] ?? "";
                            if (args.IndexOf("-savedatafolder=\"" + pair.Colony + "\"", StringComparison.OrdinalIgnoreCase) >= 0) {
                                matched=true;
                                return existing[0];
                            }
                        }
                    }
                }
            } finally {
                if (!matched) foreach (var app in existing) app.Dispose();
            }
            throw new InvalidOperationException("RimWorld 已运行，无法确认使用的是联动档。请保存并正常退出 RimWorld 后重试。PCL 可以保持打开。");
        }
        internal void Start(Func<Pair,Process> find, Func<ProcessStartInfo,Process> open, Action<Process> handoff,
                            Action preflight = null) {
            if (StartedRim && Since > 0) return;
            Since = 0;
            Pair.Check();
            if (preflight != null) preflight();
            if (!StartedRim) {
                Dispose();
                colony = find(Pair) ?? open(Pair.StartInfo());
                if (!StartedRim) throw new InvalidOperationException("RimWorld 启动失败，请检查游戏文件。");
            }
            long since = Pulse.Now;
            handoff(colony);
            Since = since;
        }
        internal void Launch(bool existingOnly = false) {
            string root = JoinTicket.Root(Pair.Mailbox);
            Start(FindColony, info => {
                if (existingOnly) throw new InvalidOperationException("没有找到已启动的配对 RimWorld。");
                return Process.Start(info);
            }, p => JoinTicket.Write(root,Pair.Channel,Pair.World,Pair.Mailbox,p),
            () => JoinTicket.Probe(root,Pair.Channel));
        }
        public void Dispose() {
            if (colony != null) colony.Dispose();
            colony = null;
            Since = 0;
        }
    }

    internal static class Program
    {
        [System.Runtime.InteropServices.DllImport("user32.dll")]
        static extern bool SetProcessDPIAware();

        [STAThread]
        static int Main(string[] args) {
            bool check = args.Length == 1 && args[0] == "--check";
            bool probe = args.Length == 1 && args[0] == "--probe";
            bool attach = args.Length == 1 && args[0] == "--attach";
            bool resume = args.Length == 1 && args[0] == "--resume";
            bool preview = args.Length == 1 && args[0] == "--preview";
            if (args.Length != 0 && !check && !preview && !probe && !attach && !resume) return 2;
            var pair = Pair.Local(AppDomain.CurrentDomain.BaseDirectory);
            if (check || probe || attach) {
                try {
                    if (attach) {
                        using(var job = new Session(pair)) job.Launch(true);
                        Console.WriteLine("Attached to existing RimWorld");
                    } else {
                        pair.Check();
                        if (probe) {
                            JoinTicket.Probe(JoinTicket.Root(pair.Mailbox),Pair.Channel);
                            Console.WriteLine("Pairing directory writable");
                        }
                    }
                    Console.WriteLine("OK " + Release.Version + " " + Pair.Instance + " " + Pair.Channel + " " + pair.Save);
                    return 0;
                } catch (Exception ex) { Console.Error.WriteLine(ex.Message); return 1; }
            }
            SetProcessDPIAware();
            Application.EnableVisualStyles();
            Application.SetCompatibleTextRenderingDefault(false);
            bool first;
            using (var mutex = new Mutex(false, @"Local\RimLinkAtlasLauncher-10-Local", out first)) {
                if (!first) {
                    MessageBox.Show("双开助手已在运行，请切回原窗口。", "RimLink Atlas");
                    return 0;
                }
                using(var job=new Session(pair)) Application.Run(new Dashboard(job, preview, resume));
                GC.KeepAlive(mutex);
            }
            return 0;
        }
    }
}
