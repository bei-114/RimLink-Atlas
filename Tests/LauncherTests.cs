using System;
using System.Collections.Generic;
using System.Diagnostics;
using System.Drawing;
using System.IO;
using System.IO.Compression;
using System.Linq;
using System.Reflection;
using System.Text;
using System.Windows.Forms;

namespace RimLink.AtlasLauncher
{
    internal static class LauncherTests
    {
        static int count;
        static void Check(bool ok, string detail) {
            if (!ok) throw new Exception("FAIL " + detail);
            count++;
        }
        static void Refuse(Action run, string detail) {
            try { run(); }
            catch (InvalidDataException) { count++; return; }
            catch (InvalidOperationException) { count++; return; }
            throw new Exception("FAIL accepted " + detail);
        }
        static void Put(string file, string data) {
            Directory.CreateDirectory(Path.GetDirectoryName(file));
            File.WriteAllText(file, data);
        }
        static void Word(BinaryWriter b, string value) {
            byte[] raw = Encoding.UTF8.GetBytes(value);
            b.Write((byte)(raw.Length >> 8)); b.Write((byte)raw.Length); b.Write(raw);
        }
        static void Ledger(string dest, string channel) {
            Directory.CreateDirectory(Path.GetDirectoryName(dest));
            using (var output = File.Create(dest))
            using (var compressed = new GZipStream(output, CompressionMode.Compress))
            using (var w = new BinaryWriter(compressed)) {
                w.Write((byte)10); Word(w, "");
                w.Write((byte)10); Word(w, "data");
                w.Write((byte)9); Word(w, "entries"); w.Write(new byte[]{10,0,0,0,1});
                w.Write((byte)8); Word(w,"channel"); Word(w, Pair.Channel); w.Write((byte)0);
                w.Write((byte)8); Word(w, "channel"); Word(w, channel);
                w.Write(new byte[]{0,0});
            }
        }
        static readonly string sessionId = Guid.NewGuid().ToString();
        static void Frame(Pair p, bool rim, long now, string session, int ack) {
            var a = Enumerable.Repeat("-", rim ? 8 : 18).ToArray();
            a[0] = rim ? "RW1" : "MC1"; a[1] = now.ToString(); a[2] = session; a[3] = "20";
            if (!rim) a[13] = ack.ToString();
            Put(Path.Combine(p.Frames, rim ? "rw.frame" : "mc.frame"), string.Join("\t", a)+"\n");
        }
        static bool Online(Pair p, long since, long now) {
            return Pulse.Connected(Pulse.Read(p.Frames, false, since, now), Pulse.Read(p.Frames, true, since, now));
        }
        static int Dummy(bool rim, string[] args) {
            string home = Environment.GetEnvironmentVariable("RIMLINK_CHECK_ROOT");
            if (string.IsNullOrEmpty(home)) return 3;
            var pair = Sandbox(home);
            string path = Path.GetFullPath(Assembly.GetExecutingAssembly().Location);
            if (path != (rim ? pair.Rim : pair.Client)) return 4;
            if (Environment.CurrentDirectory != (rim ? pair.Game : pair.Pcl)) return 5;
            if (Environment.GetEnvironmentVariable("RIMLINK_ATLAS") != "1"
                || Environment.GetEnvironmentVariable("MINECRAFT_RIMLINK_DIR") != pair.Mailbox
                || Environment.GetEnvironmentVariable("RIMLINK_ATLAS_DATA") != pair.Colony
                || Environment.GetEnvironmentVariable("MINECRAFT_RIMLINK_TEST") != "0"
                || !string.IsNullOrEmpty(Environment.GetEnvironmentVariable("ATLAS_DUAL_LAB"))
                || !string.IsNullOrEmpty(Environment.GetEnvironmentVariable("RIMLINK_DRIVER"))) return 6;
            if (rim && (args.Length != 7 || args[0] != "-savedatafolder=" + pair.Colony)) return 7;
            if (!rim) return 8;
            for (int tick=0; tick<200 && !File.Exists(Path.Combine(home,"done")); tick++) System.Threading.Thread.Sleep(50);
            return 0;
        }
        static Pair Sandbox(string root) {
            return new Pair(Path.Combine(root, "独立存档 [test]"), Path.Combine(root, "PCL two"), Path.Combine(root, "Steam 游戏"));
        }
        static void Render(Form form, string path) {
            using (var screen = new Bitmap(form.Width, form.Height)) {
                form.DrawToBitmap(screen, new Rectangle(Point.Empty, form.Size));
                screen.Save(path, System.Drawing.Imaging.ImageFormat.Png);
            }
        }
        [STAThread]
        static int Main(string[] args) {
            string me = Assembly.GetExecutingAssembly().Location;
            string name = Path.GetFileName(me);
            if (name == "RimWorld.exe" || name == "Plain Craft Launcher 2.exe") return Dummy(name == "RimWorld.exe", args);
            if (args.Length != 2) return 2;
            string folder = Path.GetDirectoryName(me);
            var p = Sandbox(folder);
            Environment.SetEnvironmentVariable("RIMLINK_CHECK_ROOT", folder);
            Environment.SetEnvironmentVariable("RIMLINK_DRIVER", "no");
            Environment.SetEnvironmentVariable("ATLAS_DUAL_LAB", "no");
            Environment.SetEnvironmentVariable("MINECRAFT_RIMLINK_TEST", "1");
            foreach (string path in new[]{p.Client, p.Rim, p.Dll, p.Jar, p.Frames + @"\mc.frame"})
                Directory.CreateDirectory(Path.GetDirectoryName(path));
            File.Copy(me,p.Client);
            File.Copy(me,p.Rim);
            File.Copy(Path.Combine(args[0], "Minecraft/build/libs/rimlink-" + Release.Version + ".jar"), p.Jar);
            File.Copy(Path.Combine(args[0], "RimWorld/Assemblies/MinecraftRimLink.dll"), p.Dll);
            Put(Path.Combine(p.Mod, ".rimlink-demo-owned"), "");
            Put(Path.Combine(p.Profile, "RimLinkAtlas.json"), "{}");
            Put(Path.Combine(p.World, "level.dat"), "fixture");
            string record = Path.Combine(p.World, "data", "rimlink_transfers.dat");
            Ledger(record, Pair.Channel);
            string mods = Path.Combine(p.Colony,"Config/ModsConfig.xml");
            string config = Path.Combine(p.Colony,"Config/Mod_MinecraftRimLinkDemo_RimLinkMod.xml");
            string xml = "<ModSettings><receiverEnabled>true</receiverEnabled><receiverChannel>" + Pair.Channel + "</receiverChannel></ModSettings>";
            Put(mods,"<activeMods><li>ludeon.rimworld</li><li>local.minecraft.rimlink</li></activeMods>");
            Put(config, xml);
            string latest = Path.Combine(p.Colony,"Saves/Autosave-2.rws");
            string valid = "<save><rimLinkBoundChannel>" + Pair.Channel + "</rimLinkBoundChannel></save>";
            Put(latest, valid);
            string other = Path.Combine(p.Colony, "Saves/Other.rws");
            Put(other, valid.Replace("-10", "-15"));
            File.SetLastWriteTimeUtc(other,DateTime.UtcNow.AddMinutes(5));
            p.Check();
            Check(p.Save == "Autosave-2","newer unrelated save ignored");
            var job = new Session(p);
            Func<Pair,Process> free = ignored => null;
            string handFile = Path.Combine(folder,"RimLinkAtlas",Pair.Channel + ".join");
            Action<Process> publish = process => JoinTicket.Write(folder,Pair.Channel,p.World,p.Mailbox,process);
            Process child=null;
            int launches = 0;
            Func<ProcessStartInfo,Process> fake = start => {
                Check(start.FileName == p.Rim, "only starts isolated RimWorld, not PCL");
                start.WindowStyle = ProcessWindowStyle.Hidden;
                start.CreateNoWindow = true;
                launches++;
                return child=Process.Start(start);
            };
            string integration = Path.Combine(JoinTicket.ProjectHome,"Integration");
            Check(JoinTicket.Root(Path.Combine(integration,"mailbox")) == integration, "installed project never writes to AppData");
            Check(JoinTicket.Root(p.Mailbox) == Environment.GetFolderPath(Environment.SpecialFolder.LocalApplicationData),
                "independent pair uses legacy route");
            string blocked = Path.Combine(folder,"blocked");
            Put(blocked,"sentinel");
            Refuse(()=>job.Start(free,fake,publish,()=>JoinTicket.Probe(blocked,Pair.Channel)), "blocked pairing directory");
            Check(launches==0 && !job.StartedRim && File.ReadAllText(blocked)=="sentinel","no game launched on preflight failure");
            Refuse(()=>JoinTicket.Probe(folder,"../bad"),"invalid channel");
            JoinTicket.Probe(folder,Pair.Channel);
            Check(!File.Exists(handFile) && !Directory.EnumerateFiles(Path.GetDirectoryName(handFile)).Any(), "probe leaves no ticket");
            Refuse(() => job.Start(pair=>{throw new InvalidOperationException("other colony");}, fake, publish), "active unrelated instance");
            Ledger(record, "rimlink-atlas-66");
            Refuse(() => job.Start(free, fake, publish), "history is not the active binding");
            Ledger(record, Pair.Channel);
            Put(config, xml.Replace("true", "false"));
            Refuse(() => job.Start(free,fake,publish), "receiver disabled");
            Put(config, xml);
            Put(latest, "<save/>");
            Refuse(() => job.Start(free,fake,publish), "no matching save");
            Put(latest, valid.Substring(0, valid.Length-7));
            Refuse(() => job.Start(free,fake,publish), "truncated latest save");
            Put(latest, valid);
            string duplicate = Path.Combine(p.Profile, "mods", "rimlink-other.jar");
            Put(duplicate, "extra");
            Refuse(() => job.Start(free,fake,publish), "duplicate");
            File.Move(duplicate, duplicate + ".disabled");
            Check(launches == 0, "all checks before launch");
            job.Start(free,fake,publish);
            job.Start(free,fake,publish);
            Check(launches == 1,"single launch");
            Check(File.Exists(handFile), "join file written");
            var hand = File.ReadAllLines(handFile);
            Check(hand.Length == 6 && hand[0] == "ATLAS-JOIN-1" && hand[2] == child.Id.ToString()
                && hand[4] == p.World && hand[5] == p.Mailbox, "correct process, world and mailbox");
            using (var partial = new Session(p)) {
                Refuse(() => partial.Start(pair=>Process.GetCurrentProcess(),fake, proc=>{throw new InvalidOperationException("fixture");}),"failed join");
                partial.Start(free,fake, proc=>Check(proc.Id==Process.GetCurrentProcess().Id,"reuse detected instance"));
                Check(partial.StartedRim && launches==1, "retry without relaunch");
            }
            JoinTicket.Probe(folder,Pair.Channel);
            Check(File.ReadAllLines(handFile).SequenceEqual(hand), "probe preserves running pair");
            File.SetAttributes(handFile, FileAttributes.ReadOnly);
            try { Refuse(()=>JoinTicket.Probe(folder,Pair.Channel),"read-only ticket"); }
            finally { File.SetAttributes(handFile,FileAttributes.Normal); }
            publish(child);
            Check(File.ReadAllLines(handFile)[2] == child.Id.ToString(),"atomic ticket refresh");
            Application.EnableVisualStyles();
            using (var view = new Dashboard(job,false)) {
                view.StartPosition = FormStartPosition.Manual;
                view.Location = new Point(-32000,-32000);
                view.ShowInTaskbar = false;
                view.Show();
                Application.DoEvents();
                view.BeginLaunch();
                Check(view.Controls.Cast<Control>().Any(c=>c.Visible && c.Text=="关闭助手"),"close button");
                Check(view.Controls.Cast<Control>().Any(c=>c.Visible && c.Text=="PCL 路径"),"in-app PCL path button");
                using (var dialog = view.PathDialog()) {
                    dialog.StartPosition = FormStartPosition.Manual;
                    dialog.Location = new Point(-32000,-32000);
                    dialog.Show();
                    Application.DoEvents();
                    var client = dialog.Controls.OfType<TextBox>().Single();
                    Check(client.ReadOnly && client.Text == "\"" + p.Client + "\"" && client.SelectedText == client.Text,"copy path without shell");
                    Render(dialog, Path.Combine(args[1],"path.png"));
                }
                Render(view, Path.Combine(args[1],"waiting.png"));
                long now = Pulse.Now;
                Frame(p,true,now-10000,sessionId,0);
                Frame(p,false,now-10000,sessionId,19);
                Check(!Online(p, now-20000, now), "old frames");
                Frame(p,true,now,sessionId,0);
                Frame(p,false,now,Guid.NewGuid().ToString(),19);
                Check(!Online(p, job.Since, now), "wrong session");
                Frame(p,false,now,sessionId,0);
                Check(!Online(p, job.Since, now), "missing ack");
                Frame(p,false,now,sessionId,19);
                Check(!Online(p, now+1, now+10), "previous process");
                Check(Online(p, job.Since, now), "real ack");
                view.RefreshState();
                Render(view, Path.Combine(args[1],"ready.png"));
                Put(Path.Combine(p.Frames,"mc.frame"),"bad header");
                Check(!Online(p,job.Since,now),"malformed");
            }
            Put(Path.Combine(folder,"done"),"close");
            Check(child.WaitForExit(5000) && child.ExitCode == 0, "child paths, clean flags and working directory");
            Check(!job.StartedRim, "detect closed colony");
            job.Dispose();
            // Replay only the handshake metadata of the recorded game pair when available.
            string original = Path.Combine(args[0], "Integration/rc8checks/pair90/SharedWorld/Integration/mailbox/channels/rimlink-atlas-90/atlas");
            if (File.Exists(Path.Combine(original, "mc.frame")) && File.Exists(Path.Combine(original, "rw.frame"))) {
                var times = new[] {"mc.frame","rw.frame"}.Select(n => long.Parse(
                    File.ReadLines(Path.Combine(original,n)).First().Split('\t')[1])).ToArray();
                long then = times.Max();
                Check(Pulse.Connected(Pulse.Read(original,false,then-5000,then),Pulse.Read(original,true,then-5000,then)), "saved dual-game exchange");
                Check(!Pulse.Connected(Pulse.Read(original,false,then+1,then+2),Pulse.Read(original,true,then+1,then+2)), "previous launch rejected");
                Console.WriteLine("PASS isolated RC8 game frames at recording time, rejected after restart");
            }
            File.AppendAllText(p.Jar,"different build");
            Refuse(() => p.Check(),"custom JAR");
            using (var fail = new Dashboard(new Session(p),false)) {
                fail.StartPosition=FormStartPosition.Manual;
                fail.Location=new Point(-32000,-32000);
                fail.ShowInTaskbar=false;
                fail.Show();
                Application.DoEvents();
                Check(fail.Controls.Cast<Control>().Any(c=>c.Visible && c.Text=="重试启动"),"retry button");
                Render(fail, Path.Combine(args[1],"fail.png"));
            }
            Check(File.ReadAllText(latest)==valid, "save unchanged");
            Console.WriteLine("PASS " + count + " launcher checks, independent PCL and scoped game handoff");
            return 0;
        }
    }
}
