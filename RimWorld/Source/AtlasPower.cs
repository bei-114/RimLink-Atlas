using System;
using System.Text;
using Verse;
using RimWorld;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        // A selected building and a redstone endpoint form one short-lived link.
        // The capability is renewed on each selection, even when reselecting the same building.
        Building powerTarget;
        string powerKey="";
        readonly PowerInput powerInput=new PowerInput();
        long powerSeen;
        string powerLabel="";
        bool PowerInputAllowed(Building target){
            var flick=target.GetComp<CompFlickable>();
            return flick!=null&&flick.GetType()==typeof(CompFlickable);
        }
        bool IsPowerTarget(Building target,Map map){
            if(target==null||!target.Spawned||target.Destroyed||target.Map!=map||target.Faction!=Faction.OfPlayer||
               target.Position.Fogged(map)||target.IsForbidden(Faction.OfPlayer))return false;
            return target.GetComp<CompPowerTrader>()!=null||target.def.defName=="PowerSwitch"&&PowerInputAllowed(target);
        }
        bool Powered(Building target){
            var trader=target.GetComp<CompPowerTrader>();
            return trader!=null?trader.PowerOn:target.GetComp<CompFlickable>().SwitchIsOn;
        }
        string PowerLabel(){return powerTarget==null?"选择电力端":"解绑电力端";}
        string PowerStatus(){
            if(powerTarget==null)return "MC 拉杆读状态，红石灯请求拨动";
            if(Now-powerSeen>4500)return "电力信号暂停";
            return powerLabel+" · "+powerInput.StatusText();
        }
        void ResetPower(){
            powerTarget=null;powerKey=powerLabel="";powerSeen=0;powerInput.Clear();
        }
        void ChoosePower(Map map){
            if(powerTarget!=null){
                ResetPower();
                Messages.Message("电力端已解绑，已派发的拨动任务仍由殖民地管理",MessageTypeDefOf.NeutralEvent,false);
                return;
            }
            if(!linked||Now-last>3000)return;
            string token=fightPeer;
            var args=new TargetingParameters{canTargetLocations=false,canTargetPawns=false,canTargetBuildings=true,canTargetItems=false};
            args.validator=t=>IsPowerTarget(t.Thing as Building,map);
            Messages.Message("选择己方用电建筑或电力开关，再在 MC 瞄准拉杆或红石灯进行绑定",MessageTypeDefOf.NeutralEvent,false);
            Find.Targeter.BeginTargeting(args,delegate(LocalTargetInfo t){
                Building target=t.Thing as Building;
                if(token!=fightPeer||Find.CurrentMap!=map||!linked||Now-last>3000||!IsPowerTarget(target,map))return;
                ResetPower();powerTarget=target;
                powerKey=Guid.NewGuid().ToString("N");powerSeen=Now;
                Messages.Message("已选择 "+Limit(target.LabelShort,20)+(PowerInputAllowed(target)?"，可绑定拉杆或红石灯":"，可绑定拉杆读取状态"),
                    MessageTypeDefOf.NeutralEvent,false);
            });
        }
        // The game processes its own switch command and assigns its own worker.
        // Never set SwitchIsOn or PowerOn directly, or countermand an existing designation.
        static int RequestSwitch(CompFlickable flick,bool wanted){
            if(flick.WantsFlick())return 3;
            if(flick.SwitchIsOn==wanted)return 1;
            foreach(Gizmo g in flick.CompGetGizmosExtra()){
                Command_Toggle cmd=g as Command_Toggle;
                if(cmd==null||cmd.Disabled||cmd.toggleAction==null||cmd.isActive==null)continue;
                if(cmd.isActive()!=flick.SwitchIsOn)return 3;
                cmd.toggleAction();
                return flick.WantsFlick()?2:flick.SwitchIsOn==wanted?1:4;
            }
            return 4;
        }
        void ReadPower(Map map,string[] rows){
            if(powerTarget==null)return;
            try{
                long stamp,now=Now;
                if(!linked||!IsPowerTarget(powerTarget,map)){ResetPower();return;}
                if(now-powerSeen>4500)powerInput.Clear();
                powerSeen=now;
                string[] header=rows[0].Split('\t');
                if(header.Length<2||!Int64.TryParse(header[1],out stamp)||stamp<now-2200||stamp>now+500){powerInput.Clear();return;}
                if(!powerInput.Read(rows,fightPeer,powerKey,PowerInputAllowed(powerTarget),now))return;
                var flick=powerTarget.GetComp<CompFlickable>();
                powerInput.status=RequestSwitch(flick,powerInput.last);
            }catch(Exception e){ResetPower();WarnActor("power input",e);}
        }
        void AppendPower(StringBuilder b,Map map){
            if(powerTarget==null)return;
            try{
                if(!linked||!IsPowerTarget(powerTarget,map)){ResetPower();return;}
                bool on=Powered(powerTarget);
                var flick=powerTarget.GetComp<CompFlickable>();
                bool pending=flick!=null&&flick.WantsFlick();
                if(!pending&&powerInput.status==2)powerInput.status=flick!=null&&flick.SwitchIsOn==powerInput.last?1:4;
                string label=Limit(powerTarget.LabelShort,14);
                powerLabel=label+(on?" 开":" 关");
                b.Append(powerInput.Row(fightPeer,powerKey,PowerInputAllowed(powerTarget),on,pending,label));
            }catch(Exception e){ResetPower();WarnActor("power output",e);}
        }
        sealed class PowerInput {
            internal string lease="-",mode="";
            internal int status;
            internal bool last;
            bool candidate;
            long since;
            internal void Clear(){lease="-";mode="";status=0;last=candidate=false;since=0;}
            internal string StatusText(){
                if(lease=="-")return "待 MC 绑定";
                if(mode=="O")return "拉杆输出";
                return status==2?"等待拨动":status==3?"保留原任务":status==4?"未受理":"红石灯输入";
            }
            internal string Row(string peer,string key,bool writable,bool on,bool pending,string label){
                return "PWR\t1\t"+peer+"\t"+key+"\t"+lease+"\t"+(writable?"1":"0")+"\t"+(on?"1":"0")+
                    "\t"+(pending?"1":"0")+"\t"+status+"\t"+Enc(label)+"\n";
            }
            internal bool Read(string[] rows,string peer,string key,bool writable,long now){
                string row=null;
                foreach(string line in rows){
                    if(!line.StartsWith("PWR\t",StringComparison.Ordinal))continue;
                    if(row!=null||line.Length>135){Clear();return false;}
                    row=line;
                }
                if(row==null){Clear();return false;}
                string[] t=row.Split('\t');Guid id;
                if(t.Length!=7||t[1]!="1"||peer.Length!=32||t[2]!=peer||key.Length!=32||t[3]!=key||
                   !Guid.TryParseExact(t[4],"N",out id)||id.ToString("N")!=t[4]||
                   !(t[5]=="O"||t[5]=="I"&&writable)||!(t[6]=="0"||t[6]=="1")){
                    Clear();return false;
                }
                bool value=t[6]=="1";
                if(lease!=t[4]||mode!=t[5]){
                    lease=t[4];mode=t[5];last=candidate=value;since=now;status=1;return false;
                }
                if(mode=="O")return false;
                if(candidate!=value||now<since){candidate=value;since=now;return false;}
                if(value==last||now-since<500)return false;
                last=value;return true;
            }
        }
    }
}
