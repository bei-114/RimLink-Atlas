using System;
using System.Collections.Generic;
using Verse;
using Verse.AI;
using RimWorld;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        readonly Dictionary<int,long> lastConversation=new Dictionary<int,long>();
        static bool CanEat(Pawn p,string def){
            ThingDef food=DefDatabase<ThingDef>.GetNamedSilentFail(def);
            return food!=null&&p.RaceProps.CanEverEat(food);
        }
        static float FoodShare(string op){
            switch(op){
                case "APPLE":return .22f;
                case "BERRY":case "WHEAT":return .16f;
                case "CARROT":return .20f;
                case "BREAD":return .32f;
                case "MEAT":return .38f;
                default:return 0;
            }
        }
        static List<Hediff_Injury> Injuries(Pawn p){
            var result=new List<Hediff_Injury>();
            if(p.health==null||p.health.hediffSet==null)return result;
            foreach(var h in p.health.hediffSet.hediffs){
                var wound=h as Hediff_Injury;
                if(wound!=null&&wound.Visible&&wound.Severity>0&&!HediffUtility.IsPermanent(wound))result.Add(wound);
            }
            result.Sort((a,b)=>{
                int first=b.BleedRate.CompareTo(a.BleedRate);
                return first!=0?first:b.Severity.CompareTo(a.Severity);
            });
            return result;
        }
        static Fire AttachedFire(Thing t){
            return t.GetAttachment(ThingDefOf.Fire) as Fire;
        }
        static int CareOptions(bool mech,bool organic,bool approachable,bool wounded,bool tendable,bool bloodLoss,
            bool social,bool gifts,bool burning,int foods){
            int flags=burning?512:0;
            if(!approachable)return flags;
            if(mech)return flags|(wounded?1024:0);
            if(organic){
                if(wounded||bloodLoss)flags|=1;
                if(tendable)flags|=2;
                flags|=foods&28;
            }
            if(social)flags|=32;
            if(gifts)flags|=64;
            return flags;
        }
        void DescribePawn(Pawn p,CareView v){
            var race=p.RaceProps;
            bool mech=race.IsMechanoid,organic=race.IsFlesh&&!mech;
            v.kind=mech?"mech":race.Animal?"animal":race.Humanlike?"human":"other";
            v.name=p.LabelShort;
            if(p.health==null){v.note="无法读取该角色的健康状态";return;}
            var set=p.health.hediffSet;
            v.hp=Percent(p.health.summaryHealth.SummaryHealthPercent,-1);
            v.bleed=(int)Math.Max(0,Math.Min(9999,Math.Ceiling(set.BleedRateTotal*100f)));
            var wounds=Injuries(p);
            v.wounds=Math.Min(999,wounds.Count);
            bool tendable=false;
            if(organic)foreach(var wound in wounds)if(wound.TendableNow(false)){tendable=true;break;}
            var food=p.needs==null?null:p.needs.food;
            var joy=p.needs==null?null:p.needs.joy;
            if(food!=null)v.food=Percent(food.CurLevelPercentage,-1);
            if(joy!=null)v.joy=Percent(joy.CurLevelPercentage,-1);
            int foods=0;
            if(organic&&food!=null&&v.food>=0&&v.food<96){
                if(CanEat(p,"RawBerries"))foods|=4;
                if(CanEat(p,"RawCorn"))foods|=8;
                if(CanEat(p,"Meat_Cow"))foods|=16;
            }
            char side=PawnSide(p);
            bool approachable=side!='X'&&(p.Downed||side!='H'&&!p.InAggroMentalState);
            bool chat=approachable&&race.Humanlike&&!p.Downed&&!p.InMentalState&&p.Awake();
            long when;
            bool recent=lastConversation.TryGetValue(p.thingIDNumber,out when)&&Now-when<60000;
            var loss=set.GetFirstHediffOfDef(HediffDefOf.BloodLoss);
            bool hungry=(foods&4)!=0&&v.food<40;
            v.flags=CareOptions(mech,organic,approachable,wounds.Count>0,tendable,loss!=null&&loss.Severity>0,
                chat&&joy!=null&&v.joy>=0&&v.joy<98&&!recent,chat&&p.inventory!=null&&p.inventory.innerContainer!=null,
                AttachedFire(p)!=null,foods);
            if(approachable&&hungry)v.flags|=1;
            if(p.Downed)v.flags|=4096;
            v.note=!approachable?"对方处于敌对或异常状态":mech?"机械体只能用铁锭修理或扑火":
                hungry&&v.wounds==0&&(loss==null||loss.Severity<=0)?"目前金苹果只补充饱腹，普通食物也可用":
                p.Downed?"倒地中，急救不能恢复断肢或清除疾病":
                recent?"刚聊过天，稍后再来":v.flags==0?"当前没有合适的互动":"喂食按种族食性判断，赠礼进入对方背包";
        }
        static void DescribePlace(Thing target,CareView v){
            v.name=target.LabelNoCount;
            if(target is Fire){v.kind="fire";v.flags=512;v.note="地块上有明火";return;}
            if(AttachedFire(target)!=null)v.flags|=512;
            Plant plant=target as Plant;
            if(plant!=null){
                v.kind="plant";
                v.hp=Percent(plant.Growth,-1);
                if(!plant.Blighted&&!plant.Dying&&plant.Growth<.999f&&!plant.IsForbidden(Faction.OfPlayer))v.flags|=256;
                v.note=plant.Blighted||plant.Dying?"植物病害或枯萎中":v.hp>=99?"植物接近或已经成熟":"骨粉推进生长，不会直接收获";
            }else if(target is Building){
                v.kind="building";
                if(target.def.useHitPoints&&target.MaxHitPoints>0){
                    v.hp=Percent((float)target.HitPoints/target.MaxHitPoints,-1);
                    if(target.Faction==Faction.OfPlayer&&target.HitPoints>0&&target.HitPoints<target.MaxHitPoints&&
                        !target.IsForbidden(Faction.OfPlayer))v.flags|=128;
                }
                v.note=(v.flags&128)!=0?"可以修复这座建筑":"仅维修未禁用且受损的己方建筑";
            }else{v.kind="none";v.flags=0;v.note="此目标暂不支持互动";}
        }
        static bool Treat(Pawn p,string op,out string result){
            bool mech=op=="MECH",wrap=op=="WRAP",royal=op=="ROYAL";
            int count=0,tended=0,limit=wrap?1:royal?6:3;
            float budget=wrap?0:mech?10:royal?30:12;
            if(p==null||p.Dead){result="目标已死亡";return false;}
            bool changed=false;
            foreach(var wound in Injuries(p)){
                if(count>=limit||p.Dead)break;
                if(!p.health.hediffSet.hediffs.Contains(wound))continue;
                bool used=false;
                if(!mech&&wound.TendableNow(false)){
                    float quality=wrap?.60f:royal?1f:.85f;
                    wound.Tended(quality,quality,1);
                    if(HediffUtility.IsTended(wound)||!wound.TendableNow(false)){tended++;used=true;}
                    if(wrap){
                        result=used?"已包扎一处伤口":"这处伤口未接受包扎";
                        return used;
                    }
                }
                if(budget>0&&p.health.hediffSet.hediffs.Contains(wound)){
                    float before=wound.Severity;
                    wound.Heal(Math.Min(budget,before));
                    float actual=Math.Max(0,before-wound.Severity);
                    if(actual>0){budget-=actual;used=true;}
                }
                if(used){count++;changed=true;}
            }
            bool lossReduced=false,fed=false;
            if(!mech&&!wrap&&!p.Dead){
                var loss=p.health.hediffSet.GetFirstHediffOfDef(HediffDefOf.BloodLoss);
                if(loss!=null&&loss.Severity>0){
                    float before=loss.Severity;
                    loss.Severity=Math.Max(0,before-(royal?.35f:.15f));
                    lossReduced=loss.Severity<before;
                }
                var food=p.needs==null?null:p.needs.food;
                if(food!=null&&food.CurLevelPercentage<.96f&&(changed||lossReduced||food.CurLevelPercentage<.4f)&&CanEat(p,"RawBerries"))
                    fed=Feed(food,royal?.50f:.25f);
            }
            if(!changed&&!lossReduced&&!fed){result="没有可处理的新伤";return false;}
            result=mech?"已修复 "+count+" 处损伤":
                "处理 "+count+" 处伤，包扎 "+tended+" 处"+(lossReduced?"，已缓解失血":"")+(fed?"，已喂食":"");
            if(p.Downed)result+=" · 仍需救援";
            return true;
        }
        static bool Feed(Need_Food food,float share){
            if(food==null||share<=0)return false;
            float prior=food.CurLevel;
            food.CurLevel=Math.Min(food.MaxLevel,prior+share*food.MaxLevel);
            return food.CurLevel>prior;
        }
        static bool OfferGift(Pawn p,string op,out string result){
            var item=ThingMaker.MakeThing(op=="GOLDGIFT"?ThingDefOf.Gold:ThingDefOf.Steel);
            item.stackCount=1;
            var bag=p.inventory.innerContainer;
            if(!bag.CanAcceptAnyOf(item)||MassUtility.WillBeOverEncumberedAfterPickingUp(p,item,1)||!bag.TryAdd(item,true)){
                if(!item.Destroyed&&item.holdingOwner==null)item.Destroy(DestroyMode.Vanish);
                result="对方无法再携带礼物";return false;
            }
            result="对方已收下"+(op=="GOLDGIFT"?"黄金":"钢材")+" × 1";return true;
        }
        bool ApplyContact(Thing t,string op,out string result){
            result="目标状态已变化";
            if(op=="DOUSE"){
                var fire=t as Fire??AttachedFire(t);
                if(fire==null||fire.Destroyed)return false;
                fire.Destroy(DestroyMode.Vanish);
                result="已扑灭一处火焰";return true;
            }
            if(op=="PATCH"){
                int before=t.HitPoints;
                t.HitPoints=before+Math.Min(40,t.MaxHitPoints-before);
                if(t.HitPoints<=before)return false;
                result="修复建筑 · 耐久 +"+(t.HitPoints-before);return true;
            }
            if(op=="GROW"){
                var plant=(Plant)t;
                float old=plant.Growth;
                plant.Growth=Math.Min(1f,old+.20f);
                if(plant.Growth<=old)return false;
                result="已经施肥 · 生长 "+Percent(plant.Growth,0)+"%";return true;
            }
            Pawn p=t as Pawn;
            if(p==null)return false;
            if(op=="GOLD"||op=="ROYAL"||op=="WRAP"||op=="MECH")return Treat(p,op,out result);
            if(op=="TALK"){
                Need_Joy joy=p.needs.joy;
                float before=joy.CurLevel;
                joy.GainJoy(.16f,JoyKindDefOf.Social);
                if(joy.CurLevel<=before){result="对方暂时不想聊天";return false;}
                if(lastConversation.Count>=512)lastConversation.Clear();
                lastConversation[p.thingIDNumber]=Now;
                result="聊了一会儿 · 娱乐 "+Percent(joy.CurLevelPercentage,0)+"%";return true;
            }
            if(op=="GOLDGIFT"||op=="STEEL")return OfferGift(p,op,out result);
            float share=FoodShare(op);
            if(share<=0)return false;
            Need_Food food=p.needs.food;
            if(!Feed(food,share))return false;
            result="已喂食 · 饱腹 "+Percent(food.CurLevelPercentage,0)+"%";return true;
        }
    }
}
