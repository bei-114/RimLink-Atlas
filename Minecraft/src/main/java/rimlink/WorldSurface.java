package rimlink;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.AABB;
import rimlink.WorldGrid.*;

/** By default only loaded chunks are scanned. All writes are constrained to a requested cell of the paired surface. */
final class WorldSurface {
    static volatile Bounds bounds=WorldGrid.CORE;
    static volatile int visited,total,loadedCount,waiting;
    private static List<Tile> tiles=List.of();
    private static final Map<Tile,Integer> checked=new HashMap<>();
    private static final Map<Tile,Request> pending=new HashMap<>();
    private record Request(int seq,String cells){}
    private static Tile focus;
    private static String focusPeer="";
    private static final Map<Tile,Integer> blocked=new HashMap<>();
    // A zero count means a local conflict or an exhausted MC edit budget.
    static volatile Map<Tile,Integer> backlog=Map.of();
    static void prioritize(ServerPlayer p,int dx,int dz){
        if(!bounds.contains(dx,dz)||p.serverLevel()!=p.getServer().overworld())
            throw new IllegalArgumentException("超出殖民地范围");
        Tile t=WorldGrid.tileAt(dx,dz);
        if(!loaded(p.serverLevel(),t)){
            AtlasLink.notify(p,"区块未加载 · 请靠近或开启全图巡回");
            return;
        }
        if(WorldGrid.core(dx,dz)){
            AtlasLink.notify(p,"中心区域每轮都会同步");
            return;
        }
        focus=t;focusPeer=AtlasLink.peer;
        AtlasLink.notify(p,"已优先排队 · 区块 "+t.x()+", "+t.z());
    }
    static void reset(){
        bounds=WorldGrid.CORE;tiles=List.of();checked.clear();pending.clear();visited=total=loadedCount=waiting=coreOffset=0;
        centers.clear();doors.clear();edits.clear();
        focus=null;focusPeer="";blocked.clear();backlog=Map.of();
    }
    static void bounds(String[] h){
        if(h.length!=5)return;
        var next=new Bounds(Integer.parseInt(h[1]),Integer.parseInt(h[2]),Integer.parseInt(h[3]),Integer.parseInt(h[4]));
        if(bounds.equals(next)&&!tiles.isEmpty())return;
        reset();
        tiles=next.tiles();total=tiles.size();bounds=next;
        System.out.println("[Atlas] World grid "+next+" tiles="+total);
    }
    static char floor(ServerLevel level,BlockPos p){
        var s=level.getBlockState(p.below());
        if(s.is(Blocks.LIGHT_BLUE_STAINED_GLASS))return '~';
        if(s.is(Blocks.BLUE_STAINED_GLASS))return 'v';
        if(s.isAir())return level.getBlockState(p.below(2)).isAir()&&level.getBlockState(p).isAir()?'_':'?';
        // Classify real water the same way as the save inspector. apply() still
        // refuses to write over a liquid source or flowing water.
        if(s.hasBlockEntity())return '?';
        if(s.is(Blocks.WATER))return '~';
        return Atlas.base(s);
    }
    static char thing(ServerLevel level,BlockPos p){
        var s=level.getBlockState(p);
        if(s.is(Blocks.ANDESITE))return 'N';
        if(s.is(Blocks.HAY_BLOCK)||s.is(Blocks.SHORT_GRASS)||s.is(Blocks.DEAD_BUSH))return 'C';
        return Atlas.object(s);
    }
    static boolean loaded(ServerLevel l,Tile t){
        return t.valid()&&l.getChunkSource().getChunkNow(t.x(),t.z())!=null;
    }
    private static final int CORE_CELLS=33*33;
    private static final Map<Integer,String> centers=new LinkedHashMap<>();
    private static final Set<Tile> retry=blocked.keySet();
    private static int coreOffset;
    private static BlockPos center(int index){return Atlas.O.offset(index%33-16,0,index/33-16);}
    private static void coreRequest(StringBuilder out,ServerLevel level,WorldDetails details){
        var scan=new StringBuilder(CORE_CELLS*2);
        for(int i=0;i<CORE_CELLS;i++){
            var p=center(i);
            if(!level.hasChunkAt(p)){scan.append("..");continue;}
            char top=thing(level,p);
            details.reconcile(level,p,top);
            scan.append(floor(level,p)).append(top);
        }
        if(centers.size()>=24)centers.remove(centers.keySet().iterator().next());
        centers.put(Atlas.seq,scan.toString());
        out.append("U\t2\t").append(scan).append('\n');
    }
    static void coreReply(ServerLevel level,ServerPlayer player,String[] row){
        if(row.length!=4||!row[1].equals("2")||row[3].length()!=CORE_CELLS*2)return;
        String before=centers.remove(Integer.parseInt(row[2]));
        if(before==null)return;
        CenterReview.snapshot(player,row[2],before,row[3]);
        int remaining=96;
        for(int k=0;k<CORE_CELLS;k++){
            int index=(coreOffset+k)%CORE_CELLS;
            var p=center(index);
            if(!level.hasChunkAt(p))continue;
            for(int n=index*2;n<index*2+2;n++){
                char want=row[3].charAt(n);
                if(want=='.'||before.charAt(n)=='.')continue;
                if(remaining--<=0){coreOffset=index;return;}
                if(apply(level,p,n%2==0,before.charAt(n),want))Atlas.applied++;
                else Atlas.conflicts++;
            }
        }
        coreOffset=0;
    }
    static void request(StringBuilder out,ServerLevel l,ServerPlayer player){
        out.append("W\t1\nZR\t1\n");
        var loaded=new ArrayList<Tile>();
        var details=WorldDetails.get(l);
        coreRequest(out,l,details);
        doorRequest(out,l,player);
        for(var t:tiles)if(loaded(l,t))loaded.add(t);
        AtlasSweep.tick(l,tiles,loaded);
        loadedCount=loaded.size();
        waiting=(int)loaded.stream().filter(retry::contains).count();
        var scheduled=WorldGrid.schedule(loaded,checked,player.getX(),player.getZ(),retry);
        var preferred=focus!=null&&AtlasLink.live()&&focusPeer.equals(AtlasLink.peer)?focus:null;
        focus=null;
        for(var t:WorldGrid.withSurvey(scheduled,loaded,AtlasSweep.priority(),preferred)){
            StringBuilder c=new StringBuilder(512);
            for(int i=0;i<256;i++){
                int x=t.blockX(i),z=t.blockZ(i);
                if(!bounds.outer(x,z)){c.append("..");continue;}
                var p=new BlockPos(x,150,z);
                char top=thing(l,p);
                details.reconcile(l,p,top);
                c.append(floor(l,p)).append(top);
            }
            String cells=c.toString();
            // Keep the original sequence while retransmitting the same request.
            var old=pending.get(t);
            if(old==null||!old.cells.equals(cells))pending.put(t,new Request(Atlas.seq,cells));
            out.append("Q\t").append(t.x()).append('\t').append(t.z()).append('\t').append(pending.get(t).seq).append('\t').append(cells).append('\n');
        }
    }
    private static Block material(char code,boolean floor){
        if(floor)return switch(code){
            case '~'->Blocks.LIGHT_BLUE_STAINED_GLASS;
            case 'v'->Blocks.BLUE_STAINED_GLASS;
            default->Atlas.ground.get(code);
        };
        return switch(code){
            case 'C'->Blocks.HAY_BLOCK;
            case 'N'->Blocks.ANDESITE;
            default->Atlas.things.get(code);
        };
    }
    private static boolean apply(ServerLevel l,BlockPos p,boolean ground,char before,char want){
        if(want=='.'||before==want)return true;
        if(before=='?'||before=='.'||before=='X')return false;
        Block target=material(want,ground);
        if(target==null)return false;
        var at=ground?p.below():p;
        var old=l.getBlockState(at);
        if(old.hasBlockEntity()||old.is(Blocks.WATER)||(ground?floor(l,p):thing(l,p))!=before)return false;
        if(!old.isAir()&&!(ground&&AtlasSoil.projected(old))&&old.getBlock()!=material(before,ground)&&!(before=='C'&&(old.is(Blocks.SHORT_GRASS)||old.is(Blocks.DEAD_BUSH))))return false;
        if(!ground&&want=='C'){
            if(Blocks.SHORT_GRASS.defaultBlockState().canSurvive(l,p))target=Blocks.SHORT_GRASS;
            else if(Blocks.DEAD_BUSH.defaultBlockState().canSurvive(l,p))target=Blocks.DEAD_BUSH;
        }
        if(ground){
            var cover=l.getBlockState(p);
            if(!cover.isAir()&&!(before!='_'&&!cover.hasBlockEntity()
                    &&(cover.is(Blocks.COBBLESTONE)||cover.is(Blocks.ANDESITE)||cover.is(Blocks.OAK_LOG)||cover.is(Blocks.OAK_FENCE_GATE))))return false;
            if(before=='_'){
                if(!l.getBlockState(at.below()).isAir()||!l.canSeeSky(p)||!l.getBlockState(p.above()).isAir())return false;
                if(!l.setBlock(at.below(),Blocks.STONE.defaultBlockState(),2))return false;
            }
        }else if(want!='-'&&(!l.getEntities(null,new AABB(at)).isEmpty()||l.getBlockState(p.below()).isAir()
                ||!target.defaultBlockState().canSurvive(l,p)))return false;
        if(!l.setBlock(at,target.defaultBlockState(),2))return false;
        if(!ground){
            var details=WorldDetails.get(l);
            details.reconcile(l,at,want);
            details.decorate(l,at,want);
        }
        return true;
    }
    // The MC baseline is advanced on both reads and writes. A gate opened by a
    // colonist must not be sent back as a new player command on the next frame.
    private static final Map<BlockPos,Boolean> doors=new HashMap<>();
    private static final Map<BlockPos,Integer> edits=new HashMap<>();
    private static boolean gate(ServerLevel level,BlockPos p){
        if(!level.hasChunkAt(p))return false;
        var state=level.getBlockState(p);
        return state.is(Blocks.OAK_FENCE_GATE)&&!state.getValue(FenceGateBlock.POWERED)
            &&!state.hasBlockEntity();
    }
    private static void doorRequest(StringBuilder out,ServerLevel level,ServerPlayer player){
        var latest=new HashMap<BlockPos,Boolean>();
        if(player.isAlive()&&Math.abs(player.getY()-150)<=5){
            // Walk outwards so dense compounds include gates within interaction range.
            for(int r=0;r<=12&&latest.size()<48;r++)
                for(int dz=-r;dz<=r&&latest.size()<48;dz++)for(int dx=-r;dx<=r&&latest.size()<48;dx++){
                    if(Math.max(Math.abs(dx),Math.abs(dz))!=r)continue;
                    int x=player.getBlockX()+dx-17,z=player.getBlockZ()+dz+8;
                    var pos=Atlas.O.offset(x,0,z);
                    if(!bounds.contains(x,z)||!gate(level,pos))continue;
                    boolean open=level.getBlockState(pos).getValue(FenceGateBlock.OPEN);
                    Boolean previous=doors.get(pos);
                    latest.put(pos,open);
                    if(previous!=null&&previous!=open&&player.distanceToSqr(pos.getX()+.5,150.5,pos.getZ()+.5)<=36)
                        edits.put(pos,Atlas.seq);
                    int seq=edits.getOrDefault(pos,0);
                    if(Atlas.seq-seq>16){edits.remove(pos);seq=0;}
                    out.append("D\t1\t").append(x).append('\t').append(z).append('\t')
                        .append(open?1:0).append('\t').append(seq).append('\n');
                }
        }
        doors.clear();doors.putAll(latest);
        edits.keySet().retainAll(latest.keySet());
    }
    static void doorReply(ServerLevel level,String[] row){
        if(row.length!=6||!row[1].equals("1")||!(row[5].equals("0")||row[5].equals("1")))return;
        int seq=Integer.parseInt(row[2]),x=Integer.parseInt(row[3]),z=Integer.parseInt(row[4]);
        if(!bounds.contains(x,z))return;
        var pos=Atlas.O.offset(x,0,z);
        var sent=doors.get(pos);
        if(sent==null||!gate(level,pos))return;
        var state=level.getBlockState(pos);
        boolean current=state.getValue(FenceGateBlock.OPEN),open=row[5].equals("1");
        if(!WorldGrid.acceptDoorReply(seq,Atlas.seq,edits.getOrDefault(pos,0),sent,current))return;
        edits.remove(pos);
        if(open==current||!open&&!level.getEntities(null,new AABB(pos).expandTowards(0,.5,0)).isEmpty())return;
        if(level.setBlock(pos,state.setValue(FenceGateBlock.OPEN,open),2)){
            doors.put(pos,open);Atlas.applied++;
        }
    }
    private static int budget;
    static void begin(){budget=620;}
    static void reply(ServerLevel l,ServerPlayer player,String[] row){
        int deferred=WorldGrid.deferred(row);
        if(deferred<0)return;
        Tile t=new Tile(Integer.parseInt(row[1]),Integer.parseInt(row[2]));
        var req=pending.get(t);
        if(req==null||req.seq!=Integer.parseInt(row[3])||!loaded(l,t))return;
        pending.remove(t);
        String next=row[4];
        // An exchanged chunk can have pending work. Keep only one priority retry per
        // scan, leaving capacity for distant loaded chunks even on a permanent conflict.
        checked.put(t,Atlas.seq);visited=checked.size();
        if(deferred==0)AtlasGround.tile(player,t,req.seq(),next);
        AtlasSweep.reply(t,next,deferred);
        boolean again=deferred>0;
        layers: for(int i=0;i<256;i++){
            int x=t.blockX(i),z=t.blockZ(i);
            if(!bounds.outer(x,z))continue;
            var p=new BlockPos(x,150,z);
            for(int n=2*i;n<2*i+2;n++){
                char want=next.charAt(n);
                if(want=='.')continue;
                if(budget<=0){again=true;break layers;}
                if(apply(l,p,n%2==0,req.cells.charAt(n),want)){Atlas.applied++;budget--;}
                else {Atlas.conflicts++;again=true;}
            }
        }
        boolean changed=again?!Objects.equals(blocked.put(t,deferred),deferred):blocked.remove(t)!=null;
        if(changed)backlog=Map.copyOf(blocked);
    }
}
