using System;
using System.Collections.Generic;
using Verse;
using Verse.AI;
using RimWorld;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        // Only idle or routine, interruptible work can yield. Unknown mod jobs stay untouched.
        static bool RescueCanInterrupt(Pawn p){
            if(p.jobs==null||p.jobs.startingNewJob||p.jobs.DeterminingNextJob||p.jobs.jobQueue.Count!=0||
                p.carryTracker==null||p.carryTracker.CarriedThing!=null||
                p.mindState==null||p.mindState.anyCloseHostilesRecently||p.mindState.MeleeThreatStillThreat)return false;
            Job current=p.CurJob;
            if(current==null)return true;
            if(current.playerForced||!p.jobs.IsCurrentJobPlayerInterruptible())return false;
            JobDef def=current.def;
            return def==JobDefOf.GotoWander||def==JobDefOf.Wait_Wander||def==JobDefOf.Clean||
                def==JobDefOf.HaulToCell||def==JobDefOf.Mine||def==JobDefOf.Research||
                def==JobDefOf.PlantSeed||def==JobDefOf.CutPlant||def==JobDefOf.CutPlantDesignated;
        }
        static bool RescueEligible(Map map,Pawn p,WorkGiver_RescueDowned giver){
            WorkTypeDef work=giver.def.workType;
            return p.Spawned&&p.Map==map&&p.IsColonistPlayerControlled&&!p.DeadOrDowned&&!p.Drafted&&
                !p.InMentalState&&p.Awake()&&!p.InBed()&&RescueCanInterrupt(p)&&
                p.workSettings!=null&&work!=null&&!p.WorkTypeIsDisabled(work)&&p.workSettings.WorkIsActive(work)&&
                !p.WorkTagIsDisabled(WorkTags.Hauling)&&p.health.capacities.CapableOf(PawnCapacityDefOf.Moving)&&
                giver.MissingRequiredCapacity(p)==null&&!giver.ShouldSkip(p,false);
        }
        string RescueOrder(Map m,int id){
            Pawn patient=FindPawn(m,id);
            if(patient==null||!patient.Spawned||patient.Dead||patient.Position.Fogged(m))return "找不到可见的受伤角色";
            if(!patient.IsColonist||patient.Faction!=Faction.OfPlayer)return "只能呼叫救援己方殖民者";
            if(!patient.Downed)return "该殖民者没有倒地";
            if(patient.InBed())return "伤员已在床上，请安排医护";
            var def=DefDatabase<WorkGiverDef>.GetNamedSilentFail("DoctorRescue");
            var giver=def==null?null:def.Worker as WorkGiver_RescueDowned;
            if(giver==null)return "当前模组配置缺少原生救援工作";
            var helpers=new List<Pawn>(m.mapPawns.FreeColonistsSpawned);
            helpers.Sort((a,b)=>a.Position.DistanceToSquared(patient.Position).CompareTo(b.Position.DistanceToSquared(patient.Position)));
            foreach(Pawn p in helpers){
                Job current=p.CurJob;
                if(current!=null&&current.def==JobDefOf.Rescue&&current.targetA.Thing==patient)
                    return Limit(p.LabelShort,16)+" 已在救援该伤员";
            }
            string reason="没有可用医护，请检查医生分工、征召和当前任务";
            int stage=0;
            foreach(Pawn p in helpers){
                if(p==patient)continue;
                Job job;
                string helper;
                try{
                    if(!RescueEligible(m,p,giver))continue;
                    if(stage<1){stage=1;reason="伤员无法预订或没有安全路线";}
                    if(patient.IsForbidden(p)||patient.Position.GetDangerFor(p,m)!=Danger.None||
                       !p.CanReserveAndReach(patient,giver.PathEndMode,Danger.None))continue;
                    if(stage<2){stage=2;reason="无法救援，请检查可用床位和附近威胁";}
                    if(!giver.HasJobOnThing(p,patient,false))continue;
                    job=giver.JobOnThing(p,patient,false);
                    if(job==null||job.def!=JobDefOf.Rescue||job.targetA.Thing!=patient)continue;
                    var bed=job.targetB.Thing as Building_Bed;
                    if(stage<3){stage=3;reason="没有能安全抵达并预订的合适床位";}
                    if(bed==null||!bed.Spawned||bed.Map!=m||bed.IsForbidden(p)||
                       bed.Position.GetDangerFor(p,m)!=Danger.None||!bed.AnyUnoccupiedSleepingSlot||
                       !p.CanReserveAndReach(bed,PathEndMode.OnCell,Danger.None,bed.SleepingSlotsCount)||
                       !m.reachability.CanReach(patient.Position,bed,PathEndMode.OnCell,TraverseParms.For(p,Danger.None)))continue;
                    helper=Limit(p.LabelShort,16);
                    job.workGiverDef=def;
                }catch(Exception ex){WarnActor("rescue candidate",ex);continue;}
                // Dispatch only the game's own validated job. Never move, heal or reserve by hand.
                try{
                    if(p.jobs.TryTakeOrderedJob(job))return helper+" 已接到送伤员上床的任务";
                    stage=4;reason="殖民地未接受救援任务，请检查当前分工";
                }catch(Exception ex){
                    WarnActor("rescue dispatch",ex);
                    return "提交救援任务时出错，请检查殖民地";
                }
            }
            return reason;
        }
    }
}
