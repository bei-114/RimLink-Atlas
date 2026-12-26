using System;
using System.Collections.Generic;
using System.Text;
using RimWorld;
using Verse;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        // No defName or recipe supplied by the remote client is instantiated.
        static readonly string[] PlanDefs={"Wall","Door","TorchLamp","PowerSwitch","Bed","StandingLamp","FueledStove","ElectricStove"};
        static readonly string[] PlanNames={"木墙","木门","火把","电力开关","木床","立灯","燃料炉","电炉"};
        sealed class PlanQuery {
            internal string peer,key;
            internal int x,z,kind,turn;
        }
        sealed class PlanReport {
            internal string state="blocked",info="当前不能建造",cost="-";
            internal int id,progress,minX,maxX,minZ,maxZ;
            internal ThingDef def,stuff;
            internal Blueprint_Build blueprint;
            internal IntVec3 cell;
            internal Rot4 rot;
            internal PlanReport Status(string code,string message){state=code;info=message;return this;}
            internal string Row(PlanQuery q){
                return "BP\t1\t"+q.peer+"\t"+q.key+"\t"+state+"\t"+id+"\t"+progress+"\t"+
                    minX+"\t"+maxX+"\t"+minZ+"\t"+maxZ+"\t"+Enc(Limit(cost,40))+"\t"+Enc(Limit(info,40))+"\n";
            }
        }
        PlanQuery planning;
        readonly Dictionary<int,Blueprint_Build> planOwned=new Dictionary<int,Blueprint_Build>();
        readonly Queue<Guid> recentPlans=new Queue<Guid>();
        void ResetPlans(){
            planning=null;
            planOwned.Clear();
            recentPlans.Clear();
        }
        static PlanQuery ParsePlan(string[] rows,string peer){
            if(String.IsNullOrEmpty(peer)||peer.Length!=32)return null;
            PlanQuery request=null;
            foreach(string row in rows){
                if(!row.StartsWith("BP\t",StringComparison.Ordinal))continue;
                if(request!=null||row.Length>112)return null;
                var a=row.Split('\t');Guid key;
                if(a.Length!=8||a[1]!="1"||a[2]!=peer||!Guid.TryParseExact(a[3],"N",out key)||key==Guid.Empty)return null;
                var q=new PlanQuery{peer=peer,key=a[3]};
                if(!Int32.TryParse(a[4],out q.x)||q.x< -1024||q.x>1024||!Int32.TryParse(a[5],out q.z)||q.z< -1024||q.z>1024||
                   !Int32.TryParse(a[6],out q.kind)||q.kind<0||q.kind>=PlanDefs.Length||
                   !Int32.TryParse(a[7],out q.turn)||q.turn<0||q.turn>3||q.kind!=4&&q.kind<6&&q.turn!=0)return null;
                request=q;
            }
            return request;
        }
        void ReadPlans(string[] rows){
            planning=linked?ParsePlan(rows,fightPeer):null;
        }
        static bool ValidPlanOperation(string action,PlanQuery q,long now,out int id){
            id=-1;
            var a=action.Split(',');long time;
            return q!=null&&a.Length==9&&a[0]=="plan"&&a[1]==q.key&&a[2]==q.peer&&Int32.TryParse(a[3],out id)&&id>=0&&
                a[5]==q.x.ToString(Inv)&&a[6]==q.z.ToString(Inv)&&a[7]==q.kind.ToString(Inv)&&a[8]==q.turn.ToString(Inv)&&
                Int64.TryParse(a[4],out time)&&time>=now-6000&&time<=now+1000;
        }
        static bool PlanInRange(int x,int z){
            return x>=-20&&x<=20&&z>=-20&&z<=20&&x*x+z*z<=400;
        }
        static bool PlanDimensions(int kind,int sx,int sz){
            if(kind<0||kind>=PlanDefs.Length)return false;
            return kind==4?sx==1&&sz==2:kind>=6?sx==3&&sz==1:sx==1&&sz==1;
        }
        static bool SamePlan(int expected,string state,int id){
            return expected==0?state=="ready"&&id==0:expected>0&&state=="mine"&&id==expected;
        }
        static string PlanCost(ThingDef def,ThingDef stuff){
            var parts=new List<string>();
            foreach(var r in def.CostListAdjusted(stuff)){
                string label=r.thingDef==ThingDefOf.WoodLog?"木材":r.thingDef==ThingDefOf.Steel?"钢铁":
                    r.thingDef==ThingDefOf.ComponentIndustrial?"零部件":Limit(r.thingDef.label,10);
                parts.Add(label+" ×"+r.count);
            }
            return parts.Count==0?"按殖民地规则":String.Join("   ",parts);
        }
        static bool PlanBusy(Map map,Blueprint_Build bp){
            if(map.reservationManager.IsReserved(bp))return true;
            foreach(var p in map.mapPawns.AllPawnsSpawned)
                if(p.CurJob!=null&&p.CurJob.AnyTargetIs(bp))return true;
            return false;
        }
        // A query is a read-only preview. The order performs this check again on the game thread.
        PlanReport InspectPlan(Map m,PlanQuery q){
            var r=new PlanReport();
            if(!linked||q==null||q.peer!=fightPeer||m!=Find.CurrentMap||!m.IsPlayerHome||Faction.OfPlayer==null||
               playerHP<=0||Math.Abs((long)y-150)>5)return r.Status("blocked","请回到共享地表并打开配对基地");
            var from=PlayerCell(m);
            if(!from.InBounds(m))return r.Status("blocked","玩家不在殖民地范围内");
            var c=new IntVec3(m.Center.x+q.x,0,m.Center.z-q.z);
            var def=DefDatabase<ThingDef>.GetNamedSilentFail(PlanDefs[q.kind]);
            if(def==null||def.blueprintDef==null||def.frameDef==null||def.category!=ThingCategory.Building||
               !PlanDimensions(q.kind,def.Size.x,def.Size.z)||!def.BuildableByPlayer)
                return r.Status("blocked","本存档没有可用的对应建筑");
            var stuff=def.MadeFromStuff?ThingDefOf.WoodLog:null;
            if(stuff!=null&&(stuff.stuffProps==null||!stuff.stuffProps.CanMake(def)))return r.Status("blocked","当前建筑材质不兼容");
            r.cell=c;r.def=def;r.stuff=stuff;r.rot=new Rot4(q.turn);
            r.cost=PlanCost(def,stuff);
            CellRect rect=GenAdj.OccupiedRect(c,r.rot,def.Size);
            r.minX=rect.minX-c.x;r.maxX=rect.maxX-c.x;r.minZ=c.z-rect.maxZ;r.maxZ=c.z-rect.minZ;
            foreach(IntVec3 part in rect){
                if(!part.InBounds(m)||part.Fogged(m))return r.Status("blocked","占地超出已探索范围");
                if(!PlanInRange(part.x-from.x,part.z-from.z))return r.Status("blocked","请靠近目标，整块占地须在 20 格内");
                if(!GenSight.LineOfSight(from,part,m,true))return r.Status("blocked","殖民地视线受阻");
            }
            // Inspect the actual object at the chosen anchor before deciding what is editable.
            foreach(Thing item in c.GetThingList(m)){
                var bp=item as Blueprint_Build;
                if(bp!=null){
                    Blueprint_Build own;
                    bool mine=bp.Faction==Faction.OfPlayer&&bp.Position==c&&bp.BuildDef==def&&bp.Rotation==r.rot&&
                        bp.stuffToUse==stuff&&planOwned.TryGetValue(bp.thingIDNumber,out own)&&Object.ReferenceEquals(own,bp);
                    string name=Limit(bp.LabelShort,20);
                    if(!mine)return r.Status("queued","已有蓝图 · "+name);
                    if(PlanBusy(m,bp))return r.Status("queued","已分配施工或搬运 · "+name);
                    var cancel=new Designator_Cancel();
                    if(!cancel.CanDesignateThing(bp).Accepted)return r.Status("queued","无法撤销 · "+name);
                    r.blueprint=bp;r.id=bp.thingIDNumber;
                    return r.Status("mine","本次连接的蓝图 · "+name);
                }
                var frame=item as Frame;
                if(frame!=null){
                    r.progress=Percent(frame.PercentComplete,0);
                    return r.Status("frame","施工中 · "+Limit(frame.LabelShort,22));
                }
                if(item is Building){
                    r.progress=100;
                    return r.Status("built","已有建筑 · "+Limit(item.LabelShort,22));
                }
                if(item is Blueprint)return r.Status("queued","此处已有其他蓝图");
            }
            if(!def.IsResearchFinished)return r.Status("blocked","请先在殖民地完成所需研究");
            var tool=BuildCopyCommandUtility.FindAllowedDesignator(def,true);
            if(tool==null||!tool.Visible||tool.Disabled)return r.Status("blocked","殖民地当前不允许建造该建筑");
            if(!def.rotatable&&q.turn!=0)return r.Status("blocked","该建筑不允许旋转");
            foreach(IntVec3 part in rect){
                if(part==from)return r.Status("blocked","请离开施工占地");
                if(part.GetThingList(m).Count!=0)return r.Status("blocked","占地内有物体或角色，请先清空");
            }
            if(!GenConstruct.CanPlaceBlueprintAt(def,c,r.rot,m,false,null,null,stuff).Accepted)
                return r.Status("blocked","地形、承重、交互位置或其他条件不满足");
            return r.Status("ready","可标记 · "+PlanNames[q.kind]);
        }
        void AppendPlans(StringBuilder b,Map map){
            if(planning==null)return;
            try{
                b.Append(InspectPlan(map,planning).Row(planning));
            }catch(Exception e){
                WarnActor("blueprint preview",e);
                b.Append(new PlanReport().Status("blocked","建筑检查失败，未修改地图").Row(planning));
            }
        }
        string PlanOrder(Map m,string action){
            int expected;Guid command;
            if(planning==null||planning.peer!=fightPeer||!linked||!Guid.TryParseExact(lastOrder,"D",out command)||
                !ValidPlanOperation(action,planning,Now,out expected))return "建造请求已过期，请重新预览";
            if(recentPlans.Contains(command))return "该蓝图请求已处理";
            recentPlans.Enqueue(command);
            if(recentPlans.Count>256)recentPlans.Dequeue();
            var report=InspectPlan(m,planning);
            if(!SamePlan(expected,report.state,report.id))return "状态已变化 · "+report.info;
            if(expected>0){
                var bp=report.blueprint;
                if(bp==null||!bp.Spawned||bp.Map!=m||PlanBusy(m,bp))return "已有施工或搬运任务，无法撤销";
                var cancel=new Designator_Cancel();
                if(!cancel.CanDesignateThing(bp).Accepted)return "当前不能撤销蓝图";
                cancel.DesignateThing(bp);
                if(bp.Spawned)return "撤销未生效，请检查殖民地";
                planOwned.Remove(expected);
                return "已撤销该未施工的蓝图";
            }
            if(planOwned.Count>=128){
                var stale=new List<int>();
                foreach(var p in planOwned)if(!p.Value.Spawned||p.Value.Map!=m||p.Value.Destroyed)stale.Add(p.Key);
                foreach(int id in stale)planOwned.Remove(id);
                if(planOwned.Count>=128)return "待施工蓝图较多，请等待施工";
            }
            var result=GenConstruct.PlaceBlueprintForBuild(report.def,report.cell,m,report.rot,Faction.OfPlayer,report.stuff);
            if(result==null||!result.Spawned||result.Map!=m||result.Position!=report.cell||result.BuildDef!=report.def||
                result.Faction!=Faction.OfPlayer)return "未能验证标记结果，请检查殖民地";
            planOwned[result.thingIDNumber]=result;
            return "已放置"+PlanNames[planning.kind]+"蓝图，等候殖民者备料施工";
        }
    }
}
