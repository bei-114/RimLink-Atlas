using System;
using System.Collections.Generic;
using System.Text;
using RimWorld;
using Verse;

namespace MinecraftRimLink {
    // The original Thing and its comps stay in this colony. No item is built from data sent by MC.
    public sealed class AtlasParcel : IExposable, IThingHolder {
        internal string ticket="";
        internal ThingOwner<Thing> items;
        public AtlasParcel(){items=new ThingOwner<Thing>(this,true,LookMode.Deep);}
        public IThingHolder ParentHolder {get{return null;}}
        public void GetChildHolders(List<IThingHolder> result){ThingOwnerUtility.AppendThingHoldersFromThings(result,items);}
        public ThingOwner GetDirectlyHeldThings(){return items;}
        public void ExposeData(){
            Scribe_Values.Look(ref ticket,"ticket","",false);
            Scribe_Deep.Look(ref items,"contents",this);
            if(items==null)items=new ThingOwner<Thing>(this,true,LookMode.Deep);
        }
        internal Thing Original(){
            return items!=null&&items.Count==1&&items[0]!=null&&!items[0].Destroyed?items[0]:null;
        }
        internal bool Store(Thing t){
            if(t==null||t.Destroyed||t.Spawned||items.Count!=0)return false;
            return items.TryAddOrTransfer(t,false)&&Original()==t;
        }
    }

    internal sealed partial class Atlas {
        const int LootCapacity=36;
        List<AtlasParcel> parcels=new List<AtlasParcel>();
        string vaultId="";
        void ExposeLoot(){
            Scribe_Values.Look(ref vaultId,"rimLinkParcelVault","",false);
            Scribe_Collections.Look(ref parcels,"rimLinkParcels",LookMode.Deep);
            if(parcels==null)parcels=new List<AtlasParcel>();
            if(Scribe.mode==LoadSaveMode.PostLoadInit)parcels.RemoveAll(p=>p==null||p.Original()==null);
        }
        static bool ItemAvailable(Thing t){
            if(t==null||t.Destroyed||t.thingIDNumber<=0||t.stackCount<1||t.def==null||t.def.category!=ThingCategory.Item||
               t is Corpse||t is MinifiedThing||t is Pawn||t is IThingHolder||!t.def.EverHaulable||
               (t.questTags!=null&&t.questTags.Count>0)||AttachedFire(t)!=null)return false;
            var explosive=t.TryGetComp<CompExplosive>();
            if(explosive!=null&&explosive.wickStarted)return false;
            var withComps=t as ThingWithComps;
            if(withComps!=null&&withComps.AllComps!=null)
                foreach(var comp in withComps.AllComps)if(comp is IThingHolder)return false;
            return true;
        }
        static bool FreeToLoot(Thing t,Map m){
            return t.Spawned&&t.Map==m&&!m.reservationManager.IsReservedByAnyoneOf(t,Faction.OfPlayer);
        }
        static int LootIcon(ThingDef def){
            if(def.IsWeapon)return def.IsRangedWeapon?2:1;
            if(def.IsApparel)return 3;
            if(def.IsMedicine||def.IsDrug)return 4;
            if(def.IsMeat)return 5;
            if(def.IsIngestible)return 6;
            if(def.defName=="Gold")return 7;
            if(def.defName=="Silver")return 8;
            if(def.defName=="WoodLog")return 9;
            if(def.defName=="ComponentIndustrial"||def.defName=="ComponentSpacer")return 10;
            if(def.IsLeather)return 11;
            if(def.IsMetal)return 12;
            if(def.IsStuff)return 13;
            if(def.IsShell)return 14;
            return 0;
        }
        static string ItemRow(Thing t,string source,int corpseId,int x,int z,string ticket,bool forbidden){
            QualityCategory quality;
            int q=t.TryGetQuality(out quality)?(int)quality:-1;
            int hp=t.def.useHitPoints&&t.MaxHitPoints>0?Percent((float)t.HitPoints/t.MaxHitPoints,-1):-1;
            int flags=forbidden?1:0;
            if(t is Apparel&&((Apparel)t).WornByCorpse)flags|=2;
            if(CompBiocodable.IsBiocoded(t))flags|=4;
            string def=t.def.defName,stuff=t.Stuff==null?"-":t.Stuff.defName;
            if(String.IsNullOrEmpty(def)||def.Length>192||String.IsNullOrEmpty(stuff)||stuff.Length>192)
                throw new InvalidOperationException("Invalid item identity");
            return source+"\t"+corpseId+"\t"+t.thingIDNumber+"\t"+x+"\t"+z+"\t"+t.stackCount+
                "\t"+Enc(def)+"\t"+Enc(stuff)+"\t"+Enc(Limit(t.LabelNoCount,72))+"\t"+LootIcon(t.def)+
                "\t"+hp+"\t"+q+"\t"+flags+"\t"+ticket;
        }
        sealed class FindItem {
            public Thing item;
            public Corpse corpse;
            public string row;
            public AtlasParcel parcel;
        }
        sealed class NearbyLoot {
            public readonly List<FindItem> finds=new List<FindItem>();
            public readonly List<string> bodies=new List<string>();
            public int nearby;
            public bool clipped;
            public FindItem Exact(string row){
                FindItem result=null;
                foreach(var it in finds)if(it.row==row){if(result!=null)return null;result=it;}
                return result;
            }
        }
        void OfferItem(NearbyLoot view,Map m,Thing t,Corpse corpse,string src){
            if(view.nearby>=48){view.clipped=true;return;}
            try{
                if(!ItemAvailable(t)||t.stackCount>t.def.stackLimit)return;
                Thing parent=corpse==null?t:corpse;
                if(corpse==null){if(!FreeToLoot(t,m))return;}
                else if(t.Spawned||t.holdingOwner==null||!t.holdingOwner.Contains(t))return;
                var c=parent.Position;
                var row=ItemRow(t,src,corpse==null?0:corpse.thingIDNumber,c.x-m.Center.x,m.Center.z-c.z,"-",parent.IsForbidden(Faction.OfPlayer));
                view.finds.Add(new FindItem{item=t,corpse=corpse,row=row});view.nearby++;
            }catch(Exception e){WarnActor("loot item",e);}
        }
        static bool LootableCorpse(Pawn p){return p!=null&&p.Dead;}
        void OfferCorpse(NearbyLoot view,Map m,Corpse corpse){
            var pawn=corpse.InnerPawn;
            if(!LootableCorpse(pawn)||corpse.thingIDNumber<=0)return;
            if(view.bodies.Count>=16){view.clipped=true;return;}
            var cell=corpse.Position;
            bool person=pawn.RaceProps!=null&&pawn.RaceProps.Humanlike;
            int skin=0xb38d71,hair=0x473b36,coat=person?0x586977:0x9d825e;
            try{
                if(person&&pawn.story!=null){skin=RGB(pawn.story.SkinColor);hair=RGB(pawn.story.HairColor);}
                if(pawn.apparel!=null&&pawn.apparel.WornApparel.Count!=0){
                    var worn=pawn.apparel.WornApparel;
                    coat=RGB(worn[worn.Count-1].DrawColor);
                }
            }catch(Exception e){WarnActor("fallen appearance",e);}
            view.bodies.Add("LB\t"+corpse.thingIDNumber+"\t"+(cell.x-m.Center.x)+"\t"+(m.Center.z-cell.z)+"\t"+
                pawn.thingIDNumber+"\t"+(person?1:0)+"\t"+Enc(Limit(pawn.LabelShort,40))+"\t"+Enc(RaceId(pawn))+
                "\t"+skin+"\t"+hair+"\t"+coat+"\n");
            if(!FreeToLoot(corpse,m)||corpse.questTags!=null&&corpse.questTags.Count>0||
                pawn.questTags!=null&&pawn.questTags.Count>0)return;
            if(pawn.equipment!=null)foreach(var weapon in pawn.equipment.AllEquipmentListForReading)OfferItem(view,m,weapon,corpse,"E");
            if(pawn.apparel!=null)foreach(var apparel in pawn.apparel.WornApparel)
                if(!pawn.apparel.IsLocked(apparel))OfferItem(view,m,apparel,corpse,"A");
            if(pawn.inventory!=null&&pawn.inventory.innerContainer!=null)
                foreach(Thing t in pawn.inventory.innerContainer)OfferItem(view,m,t,corpse,"I");
            OfferGame(view,corpse,m);
        }
        NearbyLoot LootPreview(Map map){
            var view=new NearbyLoot();
            foreach(var box in parcels){
                Thing t=box.Original();
                if(t==null||!Protocol.ValidId(box.ticket))continue;
                try{view.finds.Add(new FindItem{item=t,parcel=box,row=ItemRow(t,"V",0,0,0,box.ticket,false)});}
                catch(Exception e){WarnActor("carried item",e);}
            }
            var origin=PlayerCell(map);
            if(playerHP<=0||Math.Abs((long)y-150)>4||!origin.InBounds(map)||origin.Fogged(map))return view;
            foreach(IntVec3 c in GenRadial.RadialCellsAround(origin,6f,true)){
                if(!c.InBounds(map))continue;
                var list=c.GetThingList(map);
                if(list.Count==0||!ContactInReach(map,origin,c))continue;
                foreach(var t in list){
                    try{
                        if(t==null||!t.Spawned||t.Position!=c||t.def==null)continue;
                        if(t is Corpse)OfferCorpse(view,map,(Corpse)t);
                        else if(t.def.category==ThingCategory.Item)OfferItem(view,map,t,null,"G");
                    }catch(Exception e){WarnActor("loot cell",e);}
                }
            }
            return view;
        }
    }
}
