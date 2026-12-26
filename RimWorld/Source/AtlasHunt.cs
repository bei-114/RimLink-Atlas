using System;
using System.Collections.Generic;
using RimWorld;
using Verse;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        static bool WildGame(bool animal,bool human,bool dead,bool owned,bool fresh,bool empty,bool protectedTarget){
            return animal&&!human&&dead&&!owned&&fresh&&empty&&!protectedTarget;
        }
        static bool CanDress(Corpse body){
            if(body==null||!body.Spawned||body.Destroyed||body.InnerPawn==null||body.InnerPawn.RaceProps==null)return false;
            Pawn p=body.InnerPawn;
            var race=p.RaceProps;
            var rot=body.TryGetComp<CompRottable>();
            // Some species remove a special body part during yield enumeration. Leave these to the native butcher table.
            if(!race.Animal||p.ageTracker==null||p.ageTracker.CurKindLifeStage==null||
                p.ageTracker.CurKindLifeStage.butcherBodyPart!=null)return false;
            bool unladen=(p.inventory==null||p.inventory.innerContainer.Count==0)&&
                (p.equipment==null||p.equipment.AllEquipmentListForReading.Count==0)&&
                (p.apparel==null||p.apparel.WornApparel.Count==0);
            return WildGame(race.Animal,race.Humanlike,p.Dead,p.Faction!=null||p.HostFaction!=null,
                rot!=null&&rot.Stage==RotStage.Fresh,unladen,
                (body.questTags!=null&&body.questTags.Count!=0)||(p.questTags!=null&&p.questTags.Count!=0)||
                AttachedFire(body)!=null||race.IsMechanoid||!race.IsFlesh||race.meatDef==null&&race.leatherDef==null);
        }
        void OfferGame(NearbyLoot view,Corpse body,Map map){
            if(view.nearby>=48||!CanDress(body))return;
            Pawn pawn=body.InnerPawn;
            string row="B\t"+body.thingIDNumber+"\t"+pawn.thingIDNumber+"\t"+(body.Position.x-map.Center.x)+"\t"+
                (map.Center.z-body.Position.z)+"\t1\t"+Enc(RaceId(pawn))+"\t"+Enc("-")+"\t"+Enc("分解猎物")+
                "\t5\t-1\t-1\t"+(body.IsForbidden(Faction.OfPlayer)?1:0)+"\t-";
            view.finds.Add(new FindItem{item=pawn,corpse=body,row=row});view.nearby++;
        }
        static bool ClearLanding(Map m,IntVec3 from,IntVec3 pos){
            if(!ContactInReach(m,from,pos)||!pos.Standable(m)||pos.GetEdifice(m)!=null)return false;
            foreach(Thing other in pos.GetThingList(m))
                if(other.def.category==ThingCategory.Item||other is Fire)return false;
            return true;
        }
        static bool StageYield(Thing part,int room,List<AtlasParcel> batches){
            if(!ItemAvailable(part)||part.Spawned||part.holdingOwner!=null||part.def.stackLimit<1)return false;
            if((long)part.stackCount>(long)(room-batches.Count)*part.def.stackLimit)return false;
            while(part.stackCount>0){
                int count=Math.Min(part.def.stackLimit,part.stackCount);
                var group=count==part.stackCount?part:part.SplitOff(count);
                var parcel=new AtlasParcel{ticket=Guid.NewGuid().ToString("N")};
                if(group==null||group.stackCount!=count||!parcel.Store(group))return false;
                batches.Add(parcel);
                if(group==part)break;
            }
            return true;
        }
        bool DressGame(Map m,FindItem found,out string note){
            note="猎物已变化，无法分解";
            var body=found.corpse;
            if(!CanDress(body)||body.InnerPawn!=found.item||!FreeToLoot(body,m)||
                !ContactInReach(m,PlayerCell(m),body.Position))return false;
            var landing=new List<IntVec3>();
            foreach(var pos in GenRadial.RadialCellsAround(body.Position,4f,true))
                if(ClearLanding(m,body.Position,pos)&&ContactInReach(m,PlayerCell(m),pos))landing.Add(pos);
            int room=Math.Min(landing.Count,LootCapacity-parcels.Count);
            if(room<1){note="请先腾出携出位置和猎物周围的空地";return false;}
            // Stage the game's real products. A failed placement stays retrievable in the colony vault.
            var batches=new List<AtlasParcel>();
            bool consumed=false;
            try{
                foreach(var part in body.InnerPawn.ButcherProducts(null,1f)){
                    if(!StageYield(part,room,batches)){
                        note="产物不适合携带或空间不足，已保留遗体";return false;
                    }
                }
                if(batches.Count==0){note="没有可收取的产物，已保留遗体";return false;}
                body.Destroy(DestroyMode.Vanish);
                if(!body.Destroyed)return false;
                consumed=true;
                parcels.AddRange(batches);
                int dropped=0;
                for(int i=0;i<batches.Count;i++){
                    Thing placed;
                    var box=batches[i];
                    if(box.items.TryDrop(box.Original(),landing[i],m,ThingPlaceMode.Direct,out placed)&&box.Original()==null){
                        parcels.Remove(box);dropped++;
                    }
                }
                note="已分解猎物，地上有 "+dropped+" 组产物"+(dropped==batches.Count?"":"，其余见已携出");
                return true;
            }finally{
                if(!consumed)foreach(var box in batches){
                    var t=box.Original();if(t!=null)t.Destroy(DestroyMode.Vanish);
                }
            }
        }
    }
}
