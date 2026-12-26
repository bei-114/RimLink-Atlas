using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Windows.Forms;

namespace RimLink.AtlasLauncher
{
    internal sealed class Dashboard : Form
    {
        const int W = 680, H = 460;
        static Color Hex(int value) { return Color.FromArgb(unchecked((int)0xff000000) | value); }
        static readonly Color Back = Hex(0x10191f), Card = Hex(0x1b2b34), Muted = Hex(0xb0c2cb),
            White = Hex(0xf3f6f7), Green = Hex(0x86e3bd), Sand = Hex(0xffc278), Line = Hex(0x33464f);
        readonly Session job;
        readonly bool preview;
        bool resume;
        readonly float scale;
        readonly Button action, close, locate;
        readonly Timer clock = new Timer { Interval = 800 };
        string heading = "正在检查配对环境", note = "核对两个模组、世界频道和殖民地存档。";
        bool failed, online, mcLive, rwLive, once;

        internal Dashboard(Session session, bool previewOnly, bool resumeOnly = false) {
            resume = resumeOnly;
            job = session;
            preview = previewOnly;
            AutoScaleMode = AutoScaleMode.None;
            DoubleBuffered = true;
            Text = "RimLink Atlas   ·   地表同步版";
            BackColor = Back;
            StartPosition = FormStartPosition.CenterScreen;
            FormBorderStyle = FormBorderStyle.FixedSingle;
            MaximizeBox = false;
            using (var g = CreateGraphics()) {
                var space = Screen.FromControl(this).WorkingArea;
                scale = Math.Min(g.DpiX / 96f, Math.Min((space.Width-28f)/W, (space.Height-64f)/H));
            }
            ClientSize = new Size(Px(W), Px(H));
            action = ControlButton("重试启动", 376, 144, true);
            locate = ControlButton("PCL 路径", 245, 119, false);
            locate.Click += delegate {
                using (var info = PathDialog()) info.ShowDialog(this);
            };
            close = ControlButton("关闭助手", 532, 120, false);
            action.Visible = false;
            action.Click += delegate { BeginLaunch(); };
            close.Click += delegate { Close(); };
            clock.Tick += delegate { RefreshState(); };
            Shown += delegate { BeginInvoke((Action)BeginLaunch); };
        }
        int Px(int n) { return (int)Math.Round(n * scale); }
        internal Form PathDialog() {
            var info = new Form {
                Text = "PCL 路径", StartPosition = FormStartPosition.CenterParent,
                AutoScaleMode = AutoScaleMode.None, FormBorderStyle = FormBorderStyle.FixedDialog,
                MaximizeBox = false, MinimizeBox = false, ShowInTaskbar = false,
                ClientSize = new Size(Px(564),Px(162)), BackColor = Back, ForeColor = White,
                Font = new Font("Microsoft YaHei UI",14 * scale,FontStyle.Regular,GraphicsUnit.Pixel)
            };
            var file = new TextBox {
                Text = "\"" + job.Pair.Client + "\"", ReadOnly = true, BorderStyle = BorderStyle.FixedSingle,
                Multiline = true, WordWrap = true, ScrollBars = ScrollBars.Vertical,
                AccessibleName = "PCL 程序路径", TabIndex = 0, HideSelection = false,
                Bounds = new Rectangle(Px(22),Px(51),Px(520),Px(48)), BackColor = Card, ForeColor = White
            };
            info.Controls.Add(file);
            info.Controls.Add(new Label {
                Text = "PCL 已打开时，直接在任务栏切回 PCL 即可。",
                Bounds = new Rectangle(Px(20),Px(19),Px(526),Px(32)), ForeColor = Green
            });
            info.Controls.Add(new Label {
                Text = "需要打开时，按 Ctrl+C 复制路径，再按 Win+R 粘贴并回车。",
                Bounds = new Rectangle(Px(20),Px(105),Px(526),Px(45)), ForeColor = Muted
            });
            info.Shown += delegate { file.Focus(); file.SelectAll(); };
            info.KeyPreview = true;
            info.KeyDown += delegate(object sender, KeyEventArgs e) { if(e.KeyCode == Keys.Escape) info.Close(); };
            return info;
        }
        Button ControlButton(string label, int x, int width, bool primary) {
            var b = new Button {
                Text = label, Bounds = new Rectangle(Px(x), Px(395), Px(width), Px(39)),
                Font = new Font("Microsoft YaHei UI", 14 * scale, FontStyle.Bold, GraphicsUnit.Pixel),
                BackColor = primary ? Green : Card, ForeColor = primary ? Back : White,
                Cursor = Cursors.Hand, FlatStyle = FlatStyle.Flat, AccessibleName = label
            };
            b.FlatAppearance.BorderSize = 0;
            Controls.Add(b);
            return b;
        }
        internal void BeginLaunch() {
            clock.Stop();
            action.Visible = false;
            failed = once = online = mcLive = rwLive = false;
            try {
                if (preview) {
                    job.Pair.Check();
                    heading = "配对检查通过";
                    note = "当前为预览模式，两个游戏都没有启动。";
                } else {
                    job.Launch(resume);
                    resume = false;
                    RefreshState();
                    clock.Start();
                }
            } catch (Exception e) {
                failed = true;
                heading = job.StartedRim ? "联动设置失败，RimWorld 已保留" : "启动前需要检查";
                note = e.Message;
                action.Text = resume || job.StartedRim ? "重新配对" : "重试启动";
                action.Visible = !preview;
            }
            Invalidate();
        }
        internal void RefreshState() {
            if (!job.StartedRim) {
                clock.Stop();
                online = mcLive = rwLive = false;
                heading = "RimWorld 已退出";
                action.Text = "重试启动";
                note = "重新启动时可以保留 PCL 和 MC。请先确认游戏进度已保存。";
                action.Visible = true;
                Invalidate();
                return;
            }
            long now = Pulse.Now;
            var mc = Pulse.Read(job.Pair.Frames, false, job.Since, now);
            var rw = Pulse.Read(job.Pair.Frames, true, job.Since, now);
            mcLive = mc != null;
            rwLive = rw != null;
            online = Pulse.Connected(mc, rw);
            if (online) {
                once = true;
                heading = "已连接";
                note = "两边正在交换数据。回到 Minecraft 按 V 打开联动面板，退出前请分别保存。";
            } else if (mcLive && rwLive && mc.Session != rw.Session) {
                heading = "正在重新配对";
                note = "两端的连接编号不同。如果持续出现，请核对存档、频道及是否有重复进程。";
            } else if (mcLive && rwLive) {
                heading = "等待双向确认";
                note = "两个游戏都发来了数据，正在等待 Minecraft 确认收到殖民地的回复。";
            } else if (mcLive) {
                heading = "等待殖民地";
                note = "请载入下方配对存档，解除暂停并处理游戏弹窗。";
            } else if (once || rwLive) {
                heading = "连接已暂停";
                note = "请确认两个游戏仍在运行，回到 MC 主世界，并解除两端暂停。";
            } else {
                heading = "配对已就绪，等待进入游戏";
                note = "从 PCL 启动下方实例，已打开的 PCL 可以直接用。两边载入对应的存档并解除暂停。";
            }
            Invalidate();
        }
        static void Fill(Graphics g, Color color, int x, int y, int w, int h) {
            using (var b = new SolidBrush(color)) g.FillRectangle(b, x,y,w,h);
        }
        static void Write(Graphics g, string s, int x, int y, int w, int h, int size, Color color, bool bold = false, bool wrap = false) {
            using (var b = new SolidBrush(color))
            using (var f = new Font("Microsoft YaHei UI", size, bold ? FontStyle.Bold : FontStyle.Regular, GraphicsUnit.Pixel))
            using (var format = new StringFormat()) {
                format.FormatFlags = wrap ? 0 : StringFormatFlags.NoWrap;
                format.Trimming = StringTrimming.EllipsisCharacter;
                format.LineAlignment = StringAlignment.Center;
                g.DrawString(s, f, b, new RectangleF(x,y,w,h), format);
            }
        }
        void Side(Graphics g, int x, bool rim) {
            bool live = rim ? rwLive : mcLive;
            Fill(g, Card, x,197,305,175);
            Fill(g, live ? Green : Line, x,197,305,3);
            Write(g, rim ? "RimWorld" : "Minecraft", x+16,208,167,32,20,White,true);
            Write(g, live ? "已收到数据" : rim ? "独立存档" : "从 PCL 启动", x+206,211,95,26,13,live?Green:Muted);
            Write(g, rim ? "从载入游戏选择" : "在 PCL 选择实例并启动", x+17,250,266,21,13,Muted);
            Write(g, rim ? job.Pair.Save ?? "等待检查" : Pair.Instance, x+15,272,274,32,19,Green,true);
            Write(g, rim ? "进入后解除暂停，保持游戏运行" : "单人游戏  /  " + Pair.Channel, x+16,322,276,27,14,White);
        }
        protected override void OnPaint(PaintEventArgs e) {
            base.OnPaint(e);
            var g = e.Graphics;
            g.ScaleTransform(scale, scale);
            g.TextRenderingHint = System.Drawing.Text.TextRenderingHint.ClearTypeGridFit;
            Fill(g, Green, 28,28,20,20);
            Fill(g, Sand, 47,44,20,20);
            Fill(g, Back, 44,40,9,9);
            Write(g, "RimLink Atlas", 80,17,425,51,27,White,true);
            Write(g, "RC8  ·  地表同步版", 498,25,160,34,14,Muted);
            Color accent = online || preview && !failed ? Green : Sand;
            Fill(g, online ? Hex(0x193a34) : Hex(0x202e36),28,84,624,96);
            Fill(g, accent,28,84,4,96);
            Write(g,heading,46,92,582,32,19,accent,true);
            Write(g,note,46,123,583,50,14,White,false,true);
            Side(g,28,false);
            Side(g,347,true);
            Write(g,"关闭助手不会退出游戏。",26,396,215,38,13,Muted);
        }
        protected override void Dispose(bool disposing) {
            if (disposing) clock.Dispose();
            base.Dispose(disposing);
        }
    }
}
