package rimlink;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.*;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import rimlink.WorldGrid.Tile;
import rimlink.SoilPolicy.Action;

/** One preview per connection, restricted to the paired outer surface. The client
 * chooses a batch, never block positions or replacement block IDs. */
final class AtlasGround {
    enum Phase { IDLE, SURVEY, REVIEW, APPLY }
    record View(Phase phase,String key,int tiles,int total,int soil,int water,int projected,
                int applied,int remaining,int rejected,String first,String shores,String note){}
    record Sample(BlockPos at,BlockState ground,BlockState top,char goal,char object,Action action){}
    static volatile View view=new View(Phase.IDLE,"",0,0,0,0,0,0,0,0,"","","先选扫描范围，检查结果后再决定是否写入");
    static final int MAX=4096;
    static final long TIMEOUT=180000;
    private static final Map<BlockPos,Sample> samples=new LinkedHashMap<>();
    private static final Set<Tile> visited=new HashSet<>();
    private static Map<Tile,SoilPolicy.Reply> rows=Map.of();
    private static final Map<BlockPos,Sample> queue=new LinkedHashMap<>();
    private static Phase phase=Phase.IDLE;
    private static String key="",peer="",note="";
    private static long expires;
    private static UUID player;
    private static WorldGrid.Bounds bounds;
    private static int applied,rejected;
    private static boolean ownSweep,full,truncated;
    private static boolean active(){return phase==Phase.SURVEY||phase==Phase.APPLY;}
    private static void startPass(ServerLevel level){
        key=UUID.randomUUID().toString().replace("-","");
        expires=System.currentTimeMillis()+TIMEOUT;
        rows=Map.of();
        if(full&&!AtlasSweep.enabled){AtlasSweep.start(level);ownSweep=true;}
    }
    private static void endPass(){
        if(ownSweep)AtlasSweep.stop();
        ownSweep=false;
        rows=Map.of();
    }
    static void reset(){
        endPass();
        samples.clear();queue.clear();visited.clear();player=null;
        bounds=null;applied=rejected=0;full=truncated=false;peer=key="";
        phase=Phase.IDLE;note="先选扫描范围，检查结果后再决定是否写入";
        display();
    }
    static void update(ServerPlayer p){
        if(phase==Phase.IDLE)return;
        if(!valid(p)||System.currentTimeMillis()>expires||(active()&&full&&!AtlasSweep.enabled)){
            int done=applied;
            reset();note="连接或预览已过期 · 已完成 "+done+" 格，未完成的需重扫";display();
        }
    }
    private static boolean valid(ServerPlayer p){
        return p.isAlive()&&!p.isSpectator()&&p.mayBuild()&&p.getUUID().equals(player)
            &&bounds!=null&&bounds.equals(WorldSurface.bounds)&&p.serverLevel()==p.getServer().overworld()
            &&bounds.contains(p.getX()-17.5,p.getZ()+7.5)&&Math.abs(p.getY()-150)<=16
            &&AtlasLink.live()&&peer.equals(AtlasLink.peer);
    }
    static void request(StringBuilder out){
        if(active())out.append("SOIL\t1\t").append(peer).append('\t').append(key).append('\n');
    }
    static void receive(String[] lines,ServerPlayer p,long stamp){
        update(p);
        rows=active()&&Math.abs(System.currentTimeMillis()-stamp)<=2200?SoilPolicy.read(lines,key):Map.of();
    }
    private static String loc(BlockPos at){return "X "+at.getX()+"  Z "+at.getZ();}
    private static void display(){
        int soil=0,water=0,projected=0;
        String first="";
        var shores=new StringJoiner("   /   ");
        for(var sample:samples.values()){
            switch(sample.action){
                case SOIL -> {if(soil++==0)first=loc(sample.at);}
                case SHORE -> {if(++water<=2)shores.add(loc(sample.at)+(sample.goal=='~'?" 浅":" 深"));}
                case REVERT -> projected++;
                default -> {}
            }
        }
        view=new View(phase,key,visited.size(),WorldSurface.total,soil,water,projected,applied,queue.size(),rejected,first,shores.toString(),note);
    }
    private static void review(){
        endPass();phase=Phase.REVIEW;expires=System.currentTimeMillis()+TIMEOUT;
        note=truncated?"达到单批上限，处理后可再扫":"预览保留 3 分钟 · 确认后逐格复查";
        display();
    }
    static void button(ServerPlayer p,String task){
        String[] s=task.split(" ");
        if(s.length<2)return;
        update(p);
        if(s[1].equals("stop")){
            int done=applied;
            reset();note="已停止 · 已完成 "+done+" 格，未执行的操作已取消";display();
            return;
        }
        if(s[1].equals("local")||s[1].equals("full")){
            if(active())return;
            reset();
            peer=AtlasLink.peer;player=p.getUUID();bounds=WorldSurface.bounds;
            if(!valid(p)||WorldSurface.total==0){reset();note="请回到联动地图地表，等待两端连接";display();return;}
            full=s[1].equals("full");phase=Phase.SURVEY;
            startPass(p.serverLevel());note=full?"正在巡回 · 可提前结束采样":"仅检查已加载区块，随时可结束采样";
            display();return;
        }
        if(s.length!=3||!key.equals(s[2])||!valid(p))return;
        if(s[1].equals("finish")&&phase==Phase.SURVEY&&!visited.isEmpty()){review();return;}
        if(phase!=Phase.REVIEW)return;
        var action=switch(s[1]){case "soil"->Action.SOIL;case "shore"->Action.SHORE;case "revert"->Action.REVERT;default->Action.SKIP;};
        if(action==Action.SKIP)return;
        queue.clear();
        for(Sample sample:samples.values()){
            if(sample.action!=action)continue;
            queue.put(sample.at,sample);
            if(action==Action.SHORE&&queue.size()>=2)break;
        }
        if(queue.isEmpty())return;
        applied=rejected=0;
        phase=Phase.APPLY;startPass(p.serverLevel());
        note="只复查已选格，跳过内容或权限有变化的格子";
        display();
    }
    // Verify the precise original block states, not just their terrain category.
    private static Sample inspect(ServerPlayer p,BlockPos at,char target,char obj){
        ServerLevel level=p.serverLevel();
        if(!level.hasChunkAt(at)||!level.mayInteract(p,at))return null;
        var g=level.getBlockState(at);
        var top=level.getBlockState(at.above());
        boolean projected=AtlasSoil.projected(g);
        if(!projected&&!g.is(Blocks.GRASS_BLOCK)&&!g.is(Blocks.DIRT)&&!g.is(Blocks.FARMLAND))return null;
        if(top.hasBlockEntity()||g.hasBlockEntity())return null;
        boolean same=switch(obj){
            case '-' -> top.isAir()||top.is(Blocks.SNOW);
            case 'C' -> top.is(Blocks.SHORT_GRASS);
            case 'W' -> top.is(Blocks.COBBLESTONE)&&level.getBlockState(at.above(2)).is(Blocks.COBBLESTONE);
            case 'T' -> top.is(Blocks.OAK_LOG)&&level.getBlockState(at.above(2)).is(Blocks.OAK_LOG);
            default -> false;
        };
        var below=level.getBlockState(at.below());
        var action=SoilPolicy.action(Atlas.base(g),target,obj,same,below.is(Blocks.STONE),below.isAir(),projected);
        if(action==Action.SKIP)return null;
        if(action==Action.SHORE&&(!top.isAir()||!level.getBlockState(at.above(2)).isAir()||!level.canSeeSky(at.above())))return null;
        return new Sample(at,g,top,target,obj,action);
    }
    private static boolean place(ServerPlayer p,Sample s){
        var level=p.serverLevel();
        if(!level.getEntities(null,new AABB(s.at).expandTowards(0,1,0)).isEmpty())return false;
        Block target=switch(s.action){
            case SOIL -> AtlasSoil.target(s.goal);
            case REVERT -> s.goal=='f'?Blocks.FARMLAND:Blocks.GRASS_BLOCK;
            case SHORE -> s.goal=='v'?Blocks.BLUE_STAINED_GLASS:Blocks.LIGHT_BLUE_STAINED_GLASS;
            default -> null;
        };
        if(target==null)return false;
        ItemStack payment=ItemStack.EMPTY;
        if(s.action==Action.SHORE&&!p.isCreative()){
            for(int i=0;i<36;i++){
                var item=p.getInventory().getItem(i);
                if(item.is(target.asItem())&&item.getComponentsPatch().isEmpty()){payment=item;break;}
            }
            if(payment.isEmpty())return false;
        }
        if(!level.setBlock(s.at,target.defaultBlockState(),Block.UPDATE_CLIENTS))return false;
        if(!payment.isEmpty()){payment.shrink(1);p.getInventory().setChanged();}
        return true;
    }
    static void tile(ServerPlayer p,Tile tile,int seq,String changes){
        var reply=rows.get(tile);
        if(reply==null||reply.seq()!=seq||!active()||!valid(p))return;
        visited.add(tile);
        for(int i=0;i<256;i++){
            int x=tile.blockX(i),z=tile.blockZ(i);
            if(!bounds.outer(x,z))continue;
            var at=new BlockPos(x,149,z);
            if(phase==Phase.APPLY&&!queue.containsKey(at))continue;
            char goal=reply.cells().charAt(2*i),obj=reply.cells().charAt(2*i+1);
            Sample current=goal=='.'||changes.charAt(2*i)!='.'||changes.charAt(2*i+1)!='.'?null:inspect(p,at,goal,obj);
            if(phase==Phase.SURVEY){
                if(current==null)samples.remove(at);
                else if(samples.size()<MAX||samples.containsKey(at))samples.put(at,current);
                else truncated=true;
            }else{
                var before=queue.remove(at);
                if(before.equals(current)&&place(p,before)){samples.remove(at);applied++;}
                else rejected++;
            }
        }
        if(phase==Phase.APPLY&&queue.isEmpty()){
            review();note="已改 "+applied+" 格 · 跳过 "+rejected+" 格 · 可选择其他组或重新扫描";
            AtlasLink.notify(p,note);
        }else if(phase==Phase.SURVEY&&WorldSurface.total>0&&visited.size()==WorldSurface.total)review();
        display();
    }
}
