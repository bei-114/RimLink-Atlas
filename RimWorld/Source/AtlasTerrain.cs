using System;
using System.Collections.Generic;
using RimWorld;
using Verse;
namespace MinecraftRimLink
{
    internal sealed partial class Atlas
    {
        static readonly Dictionary<char,string> terrain=new Dictionary<char,string>{
            {'g',"Soil"},{'d',"Soil"},{'f',"SoilRich"},{'b',"Gravel"},{'s',"Sand"},{'~',"WaterShallow"},
            {'p',"PavedTile"},{'r',"Concrete"},{'w',"WoodPlankFloor"}};
        char Floor(TerrainDef def) {
            char c;if(aliases.TryGetValue(def.defName,out c))return c;
            foreach(var pair in terrain)if(pair.Value==def.defName)return pair.Key;
            if(def.defName.StartsWith("Flagstone")||def.defName.StartsWith("Tile"))return 'p';
            return '?';
        }
        char ObjectCode(Thing t) {
            if(t==null)return '-';
            char code;
            if(aliases.TryGetValue(t.def.defName,out code))return code;
            if(t is Building_Door)return 'D';
            if(t is Plant)return t.def.plant.IsTree?'T':t.def.plant.Sowable?'C':'?';
            if(t.def.defName=="Wall")return 'W';
            if(t.def.defName=="TorchLamp")return 'L';
            return '?';
        }
        void Queue(int index,int layer,char before,char after) {
            if(before==after || edits.Count>=512 || (layer==0?"gsbrpwdf":"WDTCL-").IndexOf(after)<0)return;
            edits.Add("E\t"+index+"\t"+layer+"\t"+before+"\t"+after+"\n");
            Log.Message("[Atlas] Colony edit i="+index+" layer="+layer+" "+before+" -> "+after);
        }
        Thing At(IntVec3 c,Map m) {
            Thing t=c.GetEdifice(m);
            if(t==null)t=c.GetPlant(m);
            if(t==null)foreach(Thing thing in c.GetThingList(m))if(thing is Building)return thing;
            return t;
        }
        bool Empty(Map m,IntVec3 c) {
            return c.GetThingList(m).Count==0 && c.Standable(m) && !c.Fogged(m) && !c.Roofed(m);
        }
        Thing Make(Map m,IntVec3 c,char type) {
            if(!Empty(m,c))return null;
            Thing t;
            if(type=='T'||type=='C'){
                if(c.GetTerrain(m).fertility<.7f)return null;
                var def=DefDatabase<ThingDef>.GetNamedSilentFail(type=='T'?"Plant_TreeOak":"Plant_Corn");
                if(def==null)return null;
                t=ThingMaker.MakeThing(def);((Plant)t).Growth=type=='T'?.7f:.25f;
            }else{
                string building=type=='W'?"Wall":type=='D'?"Door":type=='L'?"TorchLamp":null;
                if(building==null)return null;
                var def=DefDatabase<ThingDef>.GetNamedSilentFail(building);
                if(def==null||c.GetTerrain(m).IsWater)return null;
                t=ThingMaker.MakeThing(def,def.MadeFromStuff?ThingDefOf.WoodLog:null);
                t.SetFaction(Faction.OfPlayer);
            }
            Thing result=GenSpawn.Spawn(t,c,m,WipeMode.Vanish);
            if(result!=t||!t.Spawned)return null;
            spawned++;
            return t;
        }
        void SyncCells(Map map) {
            if(coreScan!=null){SyncCenter(map);return;}
            int changed=0,initial=0;
            // Bound terrain invalidation per pass. Never clear native things or a roof to make room.
            for(int k=0;k<Count && changed<72;k++){
                int i=cursor++; if(cursor>=Count)cursor=0;
                IntVec3 c=Pos(map,i);
                if(!c.InBounds(map))continue;
                char g=cells[i*3],o=cells[i*3+1],roof=cells[i*3+2];
                if(g=='.'||o=='.')continue;
                outer.Remove(c.z*1024+c.x);
                string prev=prior[i];bool fresh=prev==null;
                Thing t=At(c,map);
                char local=ObjectCode(t), floor=Floor(c.GetTerrain(map));
                if(fresh)initial++;
                // A simultaneous change on the same layer is resolved in favour of the MC frame.
                if(fresh || prev[0]!=g) {
                    TerrainDef wanted=terrain.ContainsKey(g)?DefDatabase<TerrainDef>.GetNamedSilentFail(terrain[g]):null;
                    if(wanted!=null&&c.GetTerrain(map)!=wanted) {
                        if(Empty(map,c)){
                            if(map.terrainGrid.CanRemoveTopLayerAt(c))map.terrainGrid.RemoveTopLayer(c,false);
                            map.terrainGrid.SetTerrain(c,wanted);
                            painted++;changed++;
                        }else blocked++;
                    }
                } else if(floor!=floors[i] && floor!='?')Queue(i,0,g,floor);
                if(fresh||prev[1]!=o){
                    if(t!=null && owned[i]!=0 && owned[i]==t.thingIDNumber && !c.Roofed(map) && (t is Plant || t is Building)) {
                        t.Destroy(DestroyMode.Vanish);owned[i]=0;changed++;t=At(c,map);
                    }
                    if(t==null && "WTDLC".IndexOf(o)>=0){
                        Thing generated=Make(map,c,o);
                        if(generated!=null){owned[i]=generated.thingIDNumber;changed++;}
                        else blocked++;
                    }
                } else if(local!=objects[i]){
                    if(local=='-' && objects[i]!='?' && objects[i]==o)Queue(i,1,o,'-');
                    else if(local!='?'&&local!='-' && o=='-')Queue(i,1,o,local);
                    if(t==null||owned[i]!=t.thingIDNumber)owned[i]=0;
                }
                prior[i]=cells.Substring(3*i,3);
                floors[i]=Floor(c.GetTerrain(map));
                objects[i]=ObjectCode(At(c,map));
            }
            if(changed>0||initial>0)Log.Message("[Atlas] Grid new="+initial+" changed="+changed+" painted="+painted+" spawned="+spawned+" protected="+blocked);
        }

    }
}
