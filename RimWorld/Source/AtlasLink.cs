using System;
using System.Text;
using RimWorld;
using Verse;
using Verse.AI;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        const int PinTTL=180000;
        static readonly string[] CallNames={"无","集合","危险","支援","补给"};
        static readonly string[] ResponseNames={"等待回应","已接收","已到达","已拒绝"};
        sealed class Signal {
            internal long id,ack;
            internal int kind,x,z,state,stop;
            internal bool Live(long now){return kind>0&&id>=now-PinTTL&&id<=now+2500;}
            internal IntVec3 Cell(Map m){return new IntVec3(m.Center.x+x,0,m.Center.z-z);}
            internal string Label(){return CallNames[kind]+"  "+(x+17)+", "+(z-8);}
            internal string Row(string peer) {
                return "Y\t1\t"+peer+"\t"+id+"\t"+kind+"\t"+x+"\t"+z+"\t"+ack+"\t"+state+"\t"+stop+"\n";
            }
        }
        Signal toPlayer=new Signal(),fromPlayer=new Signal();
        int playerResponse,dispatchPawn,scanOffset,stopId,stopSeen;
        bool linked;
        string[] hotbar;
        string vitals="";
        int activeSlot;
        static Signal ParseSignal(string[] rows,string token,int w,int h,int cx,int cz,long now) {
            Signal s=null;
            foreach(string text in rows){
                if(!text.StartsWith("Y\t",StringComparison.Ordinal))continue;
                string[] a=text.Split('\t');
                if(s!=null||a.Length!=10||a[1]!="1"||a[2]!=token||token.Length!=32)return null;
                s=new Signal();
                if(!Int64.TryParse(a[3],out s.id)||!Int32.TryParse(a[4],out s.kind)||!Int32.TryParse(a[5],out s.x)||
                   !Int32.TryParse(a[6],out s.z)||!Int64.TryParse(a[7],out s.ack)||!Int32.TryParse(a[8],out s.state)||
                   !Int32.TryParse(a[9],out s.stop)||s.kind<0||s.kind>=CallNames.Length||s.x< -cx||s.x>=w-cx||
                   s.z>cz||s.z<=cz-h||s.state<0||s.state>=ResponseNames.Length||s.ack<0||
                   ((s.ack==0)!=(s.state==0))||s.stop<0||s.kind==0&&(s.id!=0||s.x!=0||s.z!=0))return null;
                if(!s.Live(now)){s.id=0;s.x=s.z=s.kind=0;}
            }
            return s;
        }
        void ResetLink() {
            toPlayer=new Signal();fromPlayer=new Signal();hotbar=null;vitals="";linked=false;
            playerResponse=dispatchPawn=scanOffset=stopSeen=stopId=0;
        }
        static string SlotText(string value) {
            if(value=="-")return "—";
            var bits=value.Split('*');int count;
            if(bits.Length!=2||bits[0].Length>160||!Int32.TryParse(bits[1],out count)||count<1||count>99999)return "?";
            try{
                string name=Dec(bits[0]).Replace("minecraft:","");
                foreach(char c in name)if(!(c>='a'&&c<='z'||c>='0'&&c<='9'||":._-/".IndexOf(c)>=0))return "?";
                return Limit(name,19)+(count>1?" ×"+count:"");
            }catch(FormatException){return "?";}
        }
        void ReadLink(Map map,string[] rows) {
            long now=Now;
            var incoming=ParseSignal(rows,fightPeer,map.Size.x,map.Size.z,map.Center.x,map.Center.z,now);
            linked=incoming!=null;hotbar=null;
            if(!linked){fromPlayer=new Signal();dispatchPawn=0;toPlayer.state=0;toPlayer.ack=0;return;}
            if(incoming.id!=fromPlayer.id){
                toPlayer.state=0;toPlayer.ack=0;dispatchPawn=0;
                if(incoming.id>0)Messages.Message("MC 请求 · "+incoming.Label(),new TargetInfo(incoming.Cell(map),map),MessageTypeDefOf.NeutralEvent,false);
            }
            fromPlayer=incoming;
            if(incoming.stop==stopId)stopSeen=stopId;
            if(toPlayer.Live(now)&&incoming.ack==toPlayer.id&&playerResponse!=incoming.state){
                playerResponse=incoming.state;
                Messages.Message("MC 玩家"+ResponseNames[playerResponse]+" · "+toPlayer.Label(),MessageTypeDefOf.NeutralEvent,false);
            }
            if(dispatchPawn>0&&fromPlayer.Live(now)&&toPlayer.state==1){
                Pawn p=FindPawn(map,dispatchPawn);
                if(p==null||!p.Spawned||p.DeadOrDowned){toPlayer.state=3;dispatchPawn=0;}
                else if(p.Position.InHorDistOf(fromPlayer.Cell(map),3)){toPlayer.state=2;dispatchPawn=0;}
            }
            foreach(string text in rows){
                if(!text.StartsWith("L\t1\t",StringComparison.Ordinal))continue;
                string[] a=text.Split('\t');int food,armor,xp;
                if(a.Length!=16||!Int32.TryParse(a[2],out food)||!Int32.TryParse(a[3],out armor)||
                   !Int32.TryParse(a[4],out xp)||!Int32.TryParse(a[5],out activeSlot)||activeSlot<0||activeSlot>=9)break;
                vitals="饱食 "+food+"/20   护甲 "+armor+"   等级 "+xp+"   副手 "+SlotText(a[6]);
                hotbar=new string[9];
                for(int i=0;i<9;i++)hotbar[i]=SlotText(a[7+i]);
                break;
            }
        }
        bool SendPin(Map m,IntVec3 c,int kind){
            if(!linked||Now-last>4800||!c.InBounds(m)||c.Fogged(m)||kind<1||kind>=CallNames.Length)return false;
            toPlayer.id=Math.Max(Now,toPlayer.id+1);toPlayer.kind=kind;
            toPlayer.x=c.x-m.Center.x;toPlayer.z=m.Center.z-c.z;playerResponse=0;return true;
        }
        void CancelPin(){toPlayer.kind=toPlayer.x=toPlayer.z=playerResponse=0;toPlayer.id=0;}
        void Respond(int answer){
            toPlayer.ack=fromPlayer.id;toPlayer.state=answer;dispatchPawn=0;
        }
        void CeaseFire(){
            if(stopSeen==stopId)stopId++;
            combat=false;exposed=0;attacks.Clear();fighter=0;selectedTarget=null;
        }
        static IntVec3 Sample(int index,int step,int width,int height){
            int cols=(width+step-1)/step;
            return new IntVec3(index%cols*step,0,height-1-index/cols*step);
        }
        void AppendLink(StringBuilder b,Map map){
            if(!toPlayer.Live(Now))CancelPin();
            toPlayer.stop=stopId;
            b.Append(toPlayer.Row(fightPeer));
            if(!linked)return;
            int w=map.Size.x,h=map.Size.z;
            int step=(Math.Max(w,h)+255)/256,count=((w+step-1)/step)*((h+step-1)/step);
            if(scanOffset>=count)scanOffset=0;
            int end=Math.Min(count,scanOffset+2048);
            var strip=new StringBuilder();
            for(int i=scanOffset;i<end;i++){
                var c=Sample(i,step,w,h);char ch='#';
                try{
                    if(!c.Fogged(map)){
                        var t=At(c,map);
                        ch=SurfaceItem(t);
                        if(ch=='-'||ch=='?')ch=t is Building?'X':SurfaceFloor(c.GetTerrain(map));
                        if("gdfbspwr~vWDTCLNX".IndexOf(ch)<0)ch='.';
                    }
                }catch(Exception e){WarnActor("chart",e);}
                strip.Append(ch);
            }
            b.Append("G\t1\t").Append(step).Append('\t').Append(scanOffset).Append('\t').Append(strip).Append('\n');
            scanOffset=end;
        }
        static string NeedsRow(Pawn p){
            int food=-1,rest=-1,pain=-1;
            if(p.needs!=null){
                if(p.needs.food!=null)food=Percent(p.needs.food.CurLevelPercentage,-1);
                if(p.needs.rest!=null)rest=Percent(p.needs.rest.CurLevelPercentage,-1);
            }
            if(p.health!=null)pain=Percent(p.health.hediffSet.PainTotal,-1);
            return "T\t"+p.thingIDNumber+"\t"+food+"\t"+rest+"\t"+pain+"\n";
        }
        string WorkOrder(Map map,string action){
            var a=action.Split(',');long time;int x,z;
            if(!linked||a.Length!=6||a[4]!=fightPeer||!Int64.TryParse(a[5],out time)||time<Now-6000||time>Now+1000||
                !Int32.TryParse(a[1],out x)||!Int32.TryParse(a[2],out z)||Math.Abs((long)x)>1024||Math.Abs((long)z)>1024||
                a[3].Length!=1||Math.Abs(y-150)>5)return "作业请求已过期";
            var c=new IntVec3(map.Center.x+x,0,map.Center.z-z);
            if(!c.InBounds(map)||c.Fogged(map))return "无法在未探索区作业";
            Thing t=At(c,map);
            if(t==null||SurfaceItem(t)!=a[3][0]||t.IsForbidden(Faction.OfPlayer))return "该处目标已改变或被禁用";
            DesignationDef def;
            if(a[3]=="N"&&t.def.mineable&&t is Building&&t.def.building!=null&&t.def.building.isNaturalRock){
                if(c.Roofed(map))return "该处有屋顶，请在殖民地评估坍塌风险";
                def=DesignationDefOf.Mine;
            }else if(a[3]=="C"&&t is Plant&&((Plant)t).HarvestableNow)def=DesignationDefOf.HarvestPlant;
            else if(a[3]=="T"&&t is Plant&&t.def.plant.IsTree&&!c.Roofed(map))def=DesignationDefOf.CutPlant;
            else return "无法作业，请检查成熟度和屋顶";
            var mgr=map.designationManager;
            if(def==DesignationDefOf.Mine){
                if(mgr.DesignationAt(c,def)!=null)return "已有采矿任务";
                mgr.AddDesignation(new Designation(c,def));
                return mgr.DesignationAt(c,def)!=null?"已标记采矿":"未能指派采矿";
            }
            if(mgr.DesignationOn(t,DesignationDefOf.CutPlant)!=null||mgr.DesignationOn(t,DesignationDefOf.HarvestPlant)!=null)return "已有植物任务";
            mgr.AddDesignation(new Designation(t,def));
            return mgr.DesignationOn(t,def)!=null?def==DesignationDefOf.CutPlant?"已标记砍伐":"已标记采收":"未能指派植物作业";
        }
    }
}
