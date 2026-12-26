using System;
using System.Collections.Generic;
using System.Text;
using Verse;
using RimWorld;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        // These references deliberately do not survive reloads, reconnections or re-designation.
        readonly Dictionary<int,Designation> animalMarks=new Dictionary<int,Designation>();
        static readonly string[] animalSkills={"Tameness","Obedience","Rescue","Haul"};
        static readonly string[] animalActions={"maintain","guard","rescue","haul"};
        static readonly string[] animalLabels={"维持驯服","护卫","救援","搬运"};
        static readonly FoodTypeFlags[] animalFoods={
            FoodTypeFlags.VegetableOrFruit,FoodTypeFlags.Plant,FoodTypeFlags.Tree,
            FoodTypeFlags.Meat,FoodTypeFlags.AnimalProduct,FoodTypeFlags.Corpse,
            FoodTypeFlags.Seed,FoodTypeFlags.Meal,FoodTypeFlags.Kibble,
            FoodTypeFlags.Fungus,FoodTypeFlags.Fluid
        };
        const int CanTameFlag=1,TameFlag=2,OurTameFlag=4,BusyFlag=8,PenFlag=16,NearFlag=32,
            OtherMarkFlag=64,CooldownFlag=128,RestrictedFlag=256;
        void ResetAnimals(){animalMarks.Clear();}
        static bool SameTameMark(Designation stored,Designation current,bool reserved){
            return !reserved&&current!=null&&Object.ReferenceEquals(stored,current);
        }
        void PruneTameMarks(Map map){
            if(animalMarks.Count<32)return;
            var outdated=new List<int>();
            foreach(var entry in animalMarks){
                var p=entry.Value.target.Thing as Pawn;
                if(!AnimalRace(p)||p.Map!=map||!SameTameMark(entry.Value,map.designationManager.DesignationOn(p,DesignationDefOf.Tame),false))
                    outdated.Add(entry.Key);
            }
            foreach(int id in outdated)animalMarks.Remove(id);
        }
        static bool AnimalAction(string action,string peer,long now,out string op){
            op="";
            if(action==null||action.Length>82||peer.Length!=32)return false;
            var parts=action.Split(',');long when;
            if(parts.Length!=4||parts[0]!="animal"||parts[2]!=peer||!Int64.TryParse(parts[3],out when)||
               when<now-5000||when>now+500)return false;
            if(parts[1]!="tame"&&parts[1]!="cancel"&&Array.IndexOf(animalActions,parts[1])<0)return false;
            op=parts[1];return true;
        }
        static bool AnimalAllowed(char relation,int flags,int allowed,int wanted,string op){
            if((flags&NearFlag)==0||(flags&RestrictedFlag)!=0)return false;
            if(relation=='W'){
                if((flags&(BusyFlag|OtherMarkFlag))!=0)return false;
                if(op=="cancel")return (flags&(TameFlag|OurTameFlag))==(TameFlag|OurTameFlag);
                return op=="tame"&&(flags&(CanTameFlag|TameFlag))==CanTameFlag;
            }
            int index=Array.IndexOf(animalActions,op);
            return relation=='C'&&index>=0&&(allowed&~wanted&(1<<index))!=0;
        }
        static bool AnimalRace(Pawn p){
            return p!=null&&p.Spawned&&!p.Dead&&p.RaceProps!=null&&p.RaceProps.Animal&&!p.RaceProps.Humanlike;
        }
        char AnimalRelation(Pawn p){
            char side=PawnSide(p);
            if(side=='X'||side=='H'||DownSide(side)||p.InMentalState)return 'X';
            if(side=='F'&&p.Faction==Faction.OfPlayer&&p.IsColonyAnimal)return 'C';
            return side=='N'&&p.Faction==null?'W':'V';
        }
        bool NearAnimal(Pawn p){
            Map map=p.Map;var from=PlayerCell(map);
            return map==Find.CurrentMap&&playerHP>0&&Math.Abs((long)y-150)<=4&&from.InBounds(map)&&
                !p.Position.Fogged(map)&&!from.Fogged(map)&&p.Position.InHorDistOf(from,13)&&
                GenSight.LineOfSight(from,p.Position,map,true);
        }
        static bool HandlerBusy(Pawn p){
            if(p.Map.reservationManager.IsReserved(p))return true;
            foreach(var worker in p.Map.mapPawns.FreeColonistsSpawned){
                var job=worker.CurJob;
                if(job!=null&&job.def==JobDefOf.Tame&&(job.targetA.Thing==p||job.targetB.Thing==p||job.targetC.Thing==p))return true;
            }
            return false;
        }
        static bool KnownTraining(TrainableDef skill,int chain){
            // SetWantedRecursive would include all prerequisites. Do not accept a modded
            // prerequisite which adds release/attack or an unrecognized training objective.
            if(skill==null||skill.specialTrainable)return false;
            int i=Array.IndexOf(animalSkills,skill.defName);
            if(i<0||(chain&(1<<i))!=0)return false;
            if(skill.prerequisites!=null)foreach(var pre in skill.prerequisites)
                if(!KnownTraining(pre,chain|(1<<i)))return false;
            return true;
        }
        static void Training(Pawn p,char relation,out int can,out int wanted,out int learned){
            can=wanted=learned=0;
            if(relation!='C'||p.training==null||p.RaceProps.hideTrainingTab)return;
            for(int i=0;i<animalSkills.Length;i++){
                var d=DefDatabase<TrainableDef>.GetNamedSilentFail(animalSkills[i]);
                if(d==null)continue;
                int bit=1<<i;
                if(p.training.GetWanted(d))wanted|=bit;
                if(p.training.HasLearned(d))learned|=bit;
                if(i==0&&!TrainableUtility.TamenessCanDecay(p))continue;
                if(KnownTraining(d,0)&&p.training.CanAssignToTrain(d).Accepted)can|=bit;
            }
        }
        int AnimalFlags(Pawn p,char relation){
            int flags=AnimalPenUtility.IsRopeManagedAnimalDef(p.def)?PenFlag:0;
            if(NearAnimal(p))flags|=NearFlag;
            if(relation=='V'||relation=='X'||p.IsForbidden(Faction.OfPlayer))flags|=RestrictedFlag;
            var mgr=p.Map.designationManager;
            if(relation=='W'){
                var existing=mgr.DesignationOn(p,DesignationDefOf.Tame);
                Designation ours;
                if(existing!=null){
                    flags|=TameFlag;
                    if(animalMarks.TryGetValue(p.thingIDNumber,out ours)&&SameTameMark(ours,existing,false))flags|=OurTameFlag;
                }
                if(existing==null||((flags&OurTameFlag)==0))animalMarks.Remove(p.thingIDNumber);
                var marks=mgr.AllDesignationsOn(p);
                if(marks!=null)foreach(var mark in marks)if(!Object.ReferenceEquals(mark,existing)){flags|=OtherMarkFlag;break;}
                if((flags&NearFlag)!=0){
                    if(HandlerBusy(p))flags|=BusyFlag;
                    if((flags&(RestrictedFlag|OtherMarkFlag|BusyFlag|TameFlag))==0&&TameUtility.CanTame(p))flags|=CanTameFlag;
                    if(p.mindState!=null&&TameUtility.TriedToTameTooRecently(p))flags|=CooldownFlag;
                }
            }else if(relation=='C'){
                if(mgr.DesignationOn(p,DesignationDefOf.ReleaseAnimalToWild)!=null||
                   mgr.DesignationOn(p,DesignationDefOf.Slaughter)!=null)flags|=RestrictedFlag;
                if(p.mindState!=null&&TrainableUtility.TrainedTooRecently(p))flags|=CooldownFlag;
            }
            return flags;
        }
        static string AnimalRow(string peer,int id,char relation,int foods,int nutrition,int wildness,int skill,int risk,int flags,int can,int wanted,int learned){
            return "AN\t1\t"+peer+"\t"+id+"\t"+relation+"\t"+foods+"\t"+nutrition+"\t"+wildness+"\t"+
                skill+"\t"+risk+"\t"+flags+"\t"+can+"\t"+wanted+"\t"+learned+"\n";
        }
        void AppendAnimal(StringBuilder output,Pawn p){
            if(!AnimalRace(p))return;
            int foods=0,can,wanted,learned;
            for(int i=0;i<animalFoods.Length;i++)if(p.RaceProps.Eats(animalFoods[i]))foods|=1<<i;
            char relation=AnimalRelation(p);
            int flags=AnimalFlags(p,relation);
            Training(p,relation,out can,out wanted,out learned);
            int nutrition=p.needs==null||p.needs.food==null?-1:Percent(p.needs.food.CurLevelPercentage,-1);
            int wildness=Percent(p.GetStatValue(StatDefOf.Wildness),-1);
            int skill=Math.Min(999,Math.Max(0,TrainableUtility.MinimumHandlingSkill(p)));
            float chance=p.RaceProps.manhunterOnTameFailChance;
            int risk=Single.IsNaN(chance)||Single.IsInfinity(chance)?-1:(int)Math.Ceiling(Math.Max(0f,Math.Min(1f,chance))*100f);
            output.Append(AnimalRow(fightPeer,p.thingIDNumber,relation,foods,nutrition,wildness,skill,risk,flags,can,wanted,learned));
        }
        string AnimalOrder(Map m,string action,int id){
            string op;
            if(!linked||id<=0||!AnimalAction(action,fightPeer,Now,out op))return "动物请求过期，请重新选择";
            var p=FindPawn(m,id);
            if(!AnimalRace(p)||p.Map!=m||!NearAnimal(p))return "请靠近动物并确保双方视线畅通";
            char relation=AnimalRelation(p);int flags=AnimalFlags(p,relation);
            int can,wanted,learned;
            Training(p,relation,out can,out wanted,out learned);
            if(!AnimalAllowed(relation,flags,can,wanted,op))return "动物状态已改变，无法操作";
            var mgr=m.designationManager;
            if(op=="cancel"){
                var mark=mgr.DesignationOn(p,DesignationDefOf.Tame);
                Designation ours;
                if(!animalMarks.TryGetValue(id,out ours)||!SameTameMark(ours,mark,HandlerBusy(p)))
                    return "仅可撤销本次联动尚未开工的标记";
                mark.Delete();animalMarks.Remove(id);
                return mgr.DesignationOn(p,DesignationDefOf.Tame)==null?"已撤销驯服标记":"未能撤销，请检查殖民地";
            }
            if(op=="tame"){
                // The stock designator removes ALL other marks. Refuse occupied targets.
                PruneTameMarks(m);
                if(mgr.DesignationOn(p)!=null||HandlerBusy(p))return "目标已有其他任务";
                var designator=new Designator_Tame();
                var report=designator.CanDesignateThing(p);
                if(!report.Accepted)return String.IsNullOrEmpty(report.Reason)?"殖民地不允许驯服":Limit(report.Reason,38);
                if(mgr.DesignationOn(p)!=null)return "目标已有标记";
                designator.DesignateThing(p);
                var mark=mgr.DesignationOn(p,DesignationDefOf.Tame);
                if(mark==null)return "未能标记驯服";
                animalMarks[id]=mark;
                return "已标记驯服，等待有食物和技能的驯兽师";
            }
            int idx=Array.IndexOf(animalActions,op);
            var d=DefDatabase<TrainableDef>.GetNamedSilentFail(animalSkills[idx]);
            if(d==null||!KnownTraining(d,0)||!p.training.CanAssignToTrain(d).Accepted)return "当前无法训练该能力";
            p.training.SetWantedRecursive(d,true);
            return p.training.GetWanted(d)?"已申请"+animalLabels[idx]+"及前置训练，等待驯兽师":"训练申请未被受理";
        }
    }
}
