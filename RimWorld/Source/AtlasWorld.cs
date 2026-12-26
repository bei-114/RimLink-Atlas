using System;
using System.Collections.Generic;
using System.Text;
using Verse;
using RimWorld;
namespace MinecraftRimLink
{
    internal sealed partial class Atlas
    {
        // Indexed by fixed colony coordinates, not the player's current position or scan order.
        internal static bool Outer(int x,int z,int cx,int cz,int width,int height) {
            return (Math.Abs(x)>R||Math.Abs(z)>R)&&cx+x>=0&&cx+x<width&&cz-z>=0&&cz-z<height;
        }
        sealed class WorldCell {
            internal int owned;
            internal char ground,item,remoteGround,remoteItem,pendingGround='.',pendingItem='.';
            internal string Code(){return new string(new[]{ground,item,remoteGround,remoteItem,pendingGround,pendingItem});}
        }
        readonly Dictionary<int,WorldCell> outer=new Dictionary<int,WorldCell>();
        readonly StringBuilder regions=new StringBuilder();
        bool world;
        int worldWrites;
        void ExposeWorld(){
            string text="";
            if(Scribe.mode==LoadSaveMode.Saving){
                var b=new StringBuilder();
                foreach(var kv in outer)b.Append(kv.Key).Append(',').Append(kv.Value.owned).Append(',').Append(kv.Value.Code()).Append(';');
                text=b.ToString();
            }
            Scribe_Values.Look(ref text,"rimLinkAtlasSurfaceV1","",false);
            if(Scribe.mode!=LoadSaveMode.LoadingVars||String.IsNullOrEmpty(text))return;
            outer.Clear();
            foreach(string part in text.Split(';')){
                var a=part.Split(',');int k,id;
                if(a.Length!=3||!Int32.TryParse(a[0],out k)||k<0||k>=1048576||!Int32.TryParse(a[1],out id)||id<0||a[2].Length!=6)continue;
                string s=a[2];
                outer[k]=new WorldCell{owned=id,ground=s[0],item=s[1],remoteGround=s[2],remoteItem=s[3],pendingGround=s[4],pendingItem=s[5]};
            }
        }
        char SurfaceFloor(TerrainDef d){
            if(d.IsWater)return d.passability==Traversability.Impassable?'v':'~';
            char code=Floor(d);
            if(code!='?')return code;
            return d.fertility>.25f?'g':'r';
        }
        char SurfaceItem(Thing t){
            if(t==null)return '-';
            char code=ObjectCode(t);
            if(code!='?')return code;
            if(t is Building && t.def.building!=null && t.def.building.isNaturalRock)return 'N';
            return '-';
        }
        // On first sight only seed an empty sky column. For established mirrors send the
        // local change only if the opposite layer has not been edited since the last scan.
        internal static char ResolveLayer(char local,char oldLocal,char remote,char oldRemote,char pending,bool seed){
            if(remote==local)return '.';
            if(seed)return local;
            // An echo of our previous write is not a competing player edit. If
            // the colony changed again in flight, send that newer value now.
            if(remote!=oldRemote&&remote!=pending)return '.';
            if(local!=oldLocal)return local;
            return pending;
        }
        internal static bool WritesFloor(char observed,char previous,char local){
            if(observed==previous||observed==local||observed=='~'||previous=='_'||!terrain.ContainsKey(observed))return false;
            // A Minecraft farm block can dry or turn back to turf without player action.
            return !((observed=='d'||observed=='g')&&(local=='f'||previous=='f'||previous=='g'||previous=='d'));
        }
        string coreScan;
        static bool ValidSurface(char ground,char item){
            return "gsbrpwdf~v_?".IndexOf(ground)>=0&&"-WDTCLNX?~".IndexOf(item)>=0;
        }

        // A local replacement should never delete a different MC building, even if both
        // are made from recognised materials. Retry only until that layer is acknowledged.
        internal static char SendItem(char item,char oldItem,char remote,char oldRemote,char pending,bool seed){
            if(remote!='-'&&remote!=oldItem&&pending=='.')return '.';
            return ResolveLayer(item,oldItem,remote,oldRemote,pending,seed);
        }
        // A pawn may temporarily be standing on the destination. Preserve the observation
        // for the next pass, but do not queue a destructive edit behind a real structure.
        static bool TransientBlocker(Map map,IntVec3 c){
            if(c.Roofed(map)||!c.Standable(map))return false;
            bool pawn=false;
            foreach(Thing thing in c.GetThingList(map)){
                if(!(thing is Pawn))return false;
                pawn=true;
            }
            return pawn;
        }
        // True means the MC observation must be offered again. Do not advance
        // the stored baseline while a pawn or this tick's write limit blocks it.
        bool Mirror(Map map,IntVec3 c,char g,char o,int core,StringBuilder data){
            if(!ValidSurface(g,o)||!c.InBounds(map)){data.Append("..");return false;}
            int key=c.z*1024+c.x;
            WorldCell cell;
            bool fresh=!outer.TryGetValue(key,out cell);
            Thing t=At(c,map);
            char floor=SurfaceFloor(c.GetTerrain(map)),item=SurfaceItem(t);
            if(fresh){
                cell=new WorldCell();
                if(core>=0&&prior[core]!=null){
                    // Migrate the old 33x33 save in place. Previously unrepresentable
                    // local rock/terrain must not be mistaken for a new colony edit.
                    cell.ground=floors[core]=='?'?floor:floors[core];
                    cell.item=objects[core]=='?'?item:objects[core];
                    cell.remoteGround=prior[core][0];
                    cell.remoteItem=prior[core][1];
                    cell.owned=owned[core];
                    fresh=false;
                }
            }
            bool seed=fresh&&g=='_'&&o=='-';
            bool import=core>=0&&fresh&&!seed;
            bool canEdit=!fresh||import;
            if(canEdit&&!c.Fogged(map)){
                bool paint=import?terrain.ContainsKey(g)&&g!='~'&&g!=floor:
                    g!=cell.pendingGround&&WritesFloor(g,cell.remoteGround,floor);
                bool change=(import||o!=cell.remoteItem)&&o!=cell.pendingItem&&o!=item&&"WDTCL-".IndexOf(o)>=0;
                if((paint||change)&&(worldWrites>=(core>=0?120:48)||TransientBlocker(map,c))){
                    data.Append("..");return true;
                }
                if(change){
                    if(o=='-'&&cell.remoteItem==item&&cell.owned==0&&t!=null&&!c.Roofed(map)){
                        if(t is Plant&&item=='T'&&map.designationManager.DesignationOn(t,DesignationDefOf.CutPlant)==null)
                            map.designationManager.AddDesignation(new Designation(t,DesignationDefOf.CutPlant));
                        if(item=='N'&&t.def.mineable&&map.designationManager.DesignationAt(c,DesignationDefOf.Mine)==null)
                            map.designationManager.AddDesignation(new Designation(c,DesignationDefOf.Mine));
                    }
                    if(t!=null&&cell.owned>0&&cell.owned==t.thingIDNumber&&!c.Roofed(map)&&(t is Plant||t is Building)){
                        t.Destroy(DestroyMode.Vanish);cell.owned=0;worldWrites++;t=At(c,map);
                    }
                }
                // A dismantled mirrored wall should not block a simultaneous floor
                // replacement. Existing colony structures still protect their tile.
                if(paint&&Empty(map,c)){
                    var def=DefDatabase<TerrainDef>.GetNamedSilentFail(terrain[g]);
                    if(def!=null){
                        if(map.terrainGrid.CanRemoveTopLayerAt(c))map.terrainGrid.RemoveTopLayer(c,false);
                        map.terrainGrid.SetTerrain(c,def);worldWrites++;painted++;
                        floor=SurfaceFloor(c.GetTerrain(map));
                    }
                }
                if(change){
                    if(t==null&&o!='-'){
                        Thing made=Make(map,c,o);
                        if(made!=null){cell.owned=made.thingIDNumber;worldWrites++;}
                    }
                    item=SurfaceItem(At(c,map));
                }
            }
            if(t!=null&&t.thingIDNumber!=cell.owned)cell.owned=0;
            cell.pendingGround=ResolveLayer(floor,cell.ground,g,cell.remoteGround,cell.pendingGround,seed);
            cell.pendingItem=SendItem(item,cell.item,o,cell.remoteItem,cell.pendingItem,seed&&item!='-');
            if(fresh&&!seed)cell.pendingGround=cell.pendingItem='.';
            cell.ground=floor;cell.remoteGround=g;cell.item=item;cell.remoteItem=o;
            outer[key]=cell;
            if(core>=0){
                // Keep the original fields current for readers that only speak MC1/E.
                prior[core]=cells.Substring(3*core,3);
                floors[core]=Floor(c.GetTerrain(map));
                objects[core]=ObjectCode(At(c,map));
                owned[core]=cell.owned;
            }
            data.Append(cell.pendingGround).Append(cell.pendingItem);
            return false;
        }
        void SyncCenter(Map map){
            var data=new StringBuilder(Count*2);
            for(int i=0;i<Count;i++)
                Mirror(map,Pos(map,i),coreScan[2*i],coreScan[2*i+1],i,data);
            ReviewCenter(map);
            regions.Append("U\t2\t").Append(seen).Append('\t').Append(data).Append('\n');
        }
        internal static string TileReply(int tx,int tz,int request,string layers,int deferred,bool extended){
            if(layers.Length!=512||deferred<0||deferred>256)throw new ArgumentOutOfRangeException();
            var row=new StringBuilder(560);
            row.Append("Z\t").Append(tx).Append('\t').Append(tz).Append('\t').Append(request).Append('\t').Append(layers);
            if(extended&&deferred>0)row.Append('\t').Append(deferred);
            return row.Append('\n').ToString();
        }
        void WorldTile(Map map,string[] r,bool extended){
            int tx,tz,request;
            if(r.Length!=5||r[4].Length!=512||!Int32.TryParse(r[1],out tx)||!Int32.TryParse(r[2],out tz)
                ||tx< -65||tx>65||tz< -65||tz>65||!Int32.TryParse(r[3],out request)||request<1)return;
            var data=new StringBuilder(512);
            int deferred=0;
            for(int i=0;i<256;i++){
                int x=tx*16+(i&15)-17,z=tz*16+(i>>4)+8;
                if(!Outer(x,z,map.Center.x,map.Center.z,map.Size.x,map.Size.z)){data.Append("..");continue;}
                if(Mirror(map,new IntVec3(map.Center.x+x,0,map.Center.z-z),r[4][2*i],r[4][2*i+1],-1,data))deferred++;
            }
            ReviewTile(map,tx,tz,request,r[4]);
            regions.Append(TileReply(tx,tz,request,data.ToString(),deferred,extended));
        }
        string doorSession="";
        readonly Dictionary<int,int> doorOrders=new Dictionary<int,int>();
        internal static bool DoorOrder(int id,int previous,int frame,bool current,bool wanted,bool held,int near){
            return id>previous&&id>0&&id<=frame&&frame-id<=16&&current!=wanted&&(wanted||!held)&&near<=36;
        }
        void ReadDoors(Map map,string[] rows){
            if(session!=doorSession){doorOrders.Clear();doorSession=session;}
            var origin=PlayerCell(map);
            if(playerHP<=0||Math.Abs(y-150)>5||!origin.InBounds(map))return;
            int count=0;
            foreach(string row in rows){
                if(!row.StartsWith("D\t",StringComparison.Ordinal))continue;
                if(++count>48)break;
                string[] r=row.Split('\t');
                int x,z,order;
                if(r.Length!=6||r[1]!="1"||!Int32.TryParse(r[2],out x)||!Int32.TryParse(r[3],out z)
                    ||(r[4]!="0"&&r[4]!="1")||!Int32.TryParse(r[5],out order)
                    ||x< -1024||x>1024||z< -1024||z>1024)continue;
                var c=new IntVec3(map.Center.x+x,0,map.Center.z-z);
                if(!c.InBounds(map)||!c.InHorDistOf(origin,18)||c.Fogged(map))continue;
                var door=c.GetEdifice(map) as Building_Door;
                if(door==null||door.Faction!=Faction.OfPlayer||door.Position!=c)continue;
                try{
                    int key=c.z*1024+c.x,priorOrder;
                    doorOrders.TryGetValue(key,out priorOrder);
                    bool desired=r[4]=="1";
                    int a=c.x-origin.x,b=c.z-origin.z;
                    bool apply=DoorOrder(order,priorOrder,seen,door.Open,desired,door.HoldOpen,a*a+b*b);
                    if(order>priorOrder&&order<=seen)doorOrders[key]=order;
                    // Only the stock door accepts commands. Other doors retain their own
                    // lock/automation logic. 1.7 stock manual methods do not use a pawn.
                    if(apply&&door.GetType()==typeof(Building_Door)&&door.def.defName=="Door"
                        &&!door.IsForbidden(Faction.OfPlayer)&&GenSight.LineOfSight(c,origin,map,true)){
                        if(desired)door.StartManualOpenBy(null);
                        else if(!door.BlockedOpenMomentary)door.StartManualCloseBy(null);
                    }
                    regions.Append("D\t1\t").Append(seen).Append('\t').Append(x).Append('\t').Append(z)
                        .Append('\t').Append(door.Open?'1':'0').Append('\n');
                }catch(Exception ex){WarnActor("gate",ex);}
            }
        }
        void ReadWorld(Map map,string[] rows){
            regions.Clear();worldWrites=0;coreScan=null;
            reviewKey=ReviewRequest(rows,fightPeer,"SOIL");
            centerKey=ReviewRequest(rows,fightPeer,"BASE");
            world=Array.IndexOf(rows,"W\t1")>=0 && map.Size.x<=1024&&map.Size.z<=1024;
            if(!world)return;
            regions.Append("W\t").Append(map.Size.x).Append('\t').Append(map.Size.z).Append('\t').Append(map.Center.x).Append('\t').Append(map.Center.z).Append('\n');
            foreach(string row in rows){
                if(row.Length==Count*2+4&&row.StartsWith("U\t2\t",StringComparison.Ordinal)){
                    coreScan=row.Substring(4);
                    ReadDoors(map,rows);
                    break;
                }
            }
            bool extended=Array.IndexOf(rows,"ZR\t1")>=0;
            int count=0;
            for(int i=N+1;i<rows.Length&&count<6;i++){
                if(!rows[i].StartsWith("Q\t",StringComparison.Ordinal))continue;
                count++;
                try{WorldTile(map,rows[i].Split('\t'),extended);}catch(Exception ex){WarnActor("terrain tile",ex);}
            }
            if(worldWrites>0)Log.Message("[Atlas] Outer map applied "+worldWrites+" terrain or object changes");
        }
    }
}
