package rimlink;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.item.ItemStack;

/** Explicit repair for missing *water covers*, with a second, independent world check. */
final class AtlasRepair {
    record Cell(BlockPos pos,Block cover){}
    record Plan(String peer,long until,List<Cell> cells){}
    private static volatile Plan pending;
    static void reset(){pending=null;}
    static boolean ready(){
        Plan plan=pending;
        return plan!=null&&System.currentTimeMillis()<plan.until&&AtlasLink.peer.equals(plan.peer);
    }
    static String description(){
        Plan plan=pending;
        if(plan==null||!ready())return "仅补石基上的水面空格，生存模式耗同色玻璃";
        var first=plan.cells.getFirst().pos();
        return plan.cells.size()+" 格  ·  首格 X "+first.getX()+"  Z "+first.getZ()+"  ·  15 秒内确认";
    }
    static Cell inspect(ServerPlayer p,BlockPos at){
        var level=p.serverLevel();var chart=AtlasLink.chart;
        if(!p.isAlive()||p.isSpectator()||!p.mayBuild()||level!=p.getServer().overworld()||!level.hasChunkAt(at)
                ||p.distanceToSqr(at.getX()+.5,150,at.getZ()+.5)>24*24||!level.mayInteract(p,at)
                ||LinkWire.stride(chart.bounds())!=1||!level.getBlockState(at).isAir()
                ||!level.getBlockState(at.below()).is(Blocks.STONE)||!level.getBlockState(at.above()).isAir()
                ||!level.canSeeSky(at.above())||!level.getEntities(null,new AABB(at)).isEmpty())return null;
        char tile=chart.tile(at.getX()-17,at.getZ()+8);
        Block block=tile=='~'?Blocks.LIGHT_BLUE_STAINED_GLASS:tile=='v'?Blocks.BLUE_STAINED_GLASS:null;
        return block==null?null:new Cell(at,block);
    }
    static void button(ServerPlayer p,String task){
        if(!AtlasLink.live())throw new IllegalStateException("等待殖民地连接");
        if(task.equals("repair scan")){
            pending=null;
            var plan=new ArrayList<Cell>();
            for(int dz=-24;dz<=24&&plan.size()<32;dz++)for(int dx=-24;dx<=24&&plan.size()<32;dx++){
                Cell cell=inspect(p,new BlockPos(p.getBlockX()+dx,149,p.getBlockZ()+dz));
                if(cell!=null)plan.add(cell);
            }
            if(plan.isEmpty()){AtlasLink.notify(p,"附近未发现可补水面，请等地图扫描完成");return;}
            pending=new Plan(AtlasLink.peer,System.currentTimeMillis()+15000,List.copyOf(plan));
            return;
        }
        Plan plan=pending;
        if(!task.equals("repair apply")||!ready()||plan==null)return;
        pending=null;int fixed=0;
        for(Cell cell:plan.cells){
            if(!cell.equals(inspect(p,cell.pos)))continue;
            ItemStack held=ItemStack.EMPTY;
            if(!p.isCreative()){
                for(int i=0;i<36;i++){
                    var stack=p.getInventory().getItem(i);
                    if(stack.is(cell.cover.asItem())&&stack.getComponentsPatch().isEmpty()){held=stack;break;}
                }
                if(held.isEmpty())continue;
            }
            if(p.serverLevel().setBlock(cell.pos,cell.cover.defaultBlockState(),2)){
                if(!held.isEmpty())held.shrink(1);
                fixed++;
            }
        }
        if(fixed>0)p.getInventory().setChanged();
        AtlasLink.notify(p,"已补 "+fixed+" / "+plan.cells.size()+" 格水面，未补请检查玻璃数量和占用");
    }
}
