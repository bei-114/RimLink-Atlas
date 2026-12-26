package rimlink;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeverBlock;
import net.minecraft.world.level.block.RedstoneLampBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraftforge.event.level.BlockEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** One selected device each side, linked only while both maps remain online. */
@Mod.EventBusSubscriber(modid="rimlink")
public final class AtlasPower {
    private static Wire target;
    private static ServerLevel level;
    private static BlockPos pos;
    private static BlockState expected;
    private static String lease="";
    private static boolean input;
    private static long boundAt,lastFrame;
    private static volatile String message="";
    private static volatile long messageAt;

    static String status(){
        return System.currentTimeMillis()-messageAt<3500&&!message.isEmpty()?message:"先在殖民地选择电力端";
    }
    private static void info(String value){
        message=value;messageAt=System.currentTimeMillis();
    }
    static void reset(){
        target=null;level=null;pos=null;expected=null;lease="";input=false;boundAt=lastFrame=messageAt=0;message="";
    }
    private static void unbind(String reason){
        pos=null;level=null;expected=null;lease="";input=false;boundAt=0;
        info(reason);
    }
    private static void invalidate(BlockEvent event){
        if(event.getLevel()==level&&event.getPos().equals(pos))unbind("方块已更换，绑定解除");
    }
    @SubscribeEvent public static void broken(BlockEvent.BreakEvent event){invalidate(event);}
    @SubscribeEvent public static void placed(BlockEvent.EntityPlaceEvent event){invalidate(event);}

    static void button(ServerPlayer p,String task){
        if(task.equals("power off")){
            unbind("电力端已解绑");
            AtlasLink.notify(p,message+"，保留拉杆当前状态");
            return;
        }
        if(!task.equals("power bind"))throw new IllegalArgumentException("未知电力操作");
        if(target==null||!AtlasLink.live()||System.currentTimeMillis()-lastFrame>2500||!target.peer.equals(AtlasLink.peer))
            throw new IllegalArgumentException("请先到 RimWorld 跨界协作选择己方电力端");
        if(p.isSpectator()||!p.mayBuild()||!p.isAlive()||p.serverLevel()!=p.getServer().overworld())
            throw new IllegalArgumentException("请在主世界用可建造角色绑定");
        if(!(p.pick(6,1,false) instanceof BlockHitResult hit)||hit.getType()!=HitResult.Type.BLOCK)
            throw new IllegalArgumentException("请瞄准 6 格内的拉杆或红石灯");
        var at=hit.getBlockPos();
        var world=p.serverLevel();
        if(!WorldSurface.bounds.contains(at.getX()-17,at.getZ()+8)||at.getY()<150||at.getY()>153||
            !world.hasChunkAt(at)||!world.mayInteract(p,at))
            throw new IllegalArgumentException("只支持共享区 Y=150–153 的可操作方块");
        var state=world.getBlockState(at);
        boolean lamp=state.is(Blocks.REDSTONE_LAMP);
        if(!lamp&&!state.is(Blocks.LEVER))throw new IllegalArgumentException("拉杆读取殖民地，红石灯发送开关请求");
        if(lamp&&!target.writable)throw new IllegalArgumentException("该建筑只允许用拉杆读取状态");
        level=world;pos=at.immutable();expected=state;input=lamp;
        lease=UUID.randomUUID().toString().replace("-","");boundAt=System.currentTimeMillis();
        info("等待电力端确认");
        AtlasLink.notify(p,target.label+" → "+at.toShortString()+"  "+(lamp?"红石灯亮灭变化将请求殖民者拨动开关":"拉杆将跟随殖民地开关或供电状态"));
    }
    private static boolean valid(ServerPlayer p){
        if(pos==null)return false;
        if(level!=p.serverLevel()||!p.isAlive()||p.isSpectator()||!p.mayBuild()||!level.hasChunkAt(pos)||
            !level.mayInteract(p,pos)||!WorldSurface.bounds.contains(pos.getX()-17,pos.getZ()+8))return false;
        BlockState state=level.getBlockState(pos);
        return input?state.is(Blocks.REDSTONE_LAMP):state.is(Blocks.LEVER)&&state==expected&&state.canSurvive(level,pos);
    }
    static void publish(StringBuilder b,ServerPlayer p){
        if(pos==null)return;
        if(target==null||!target.peer.equals(AtlasLink.peer)||System.currentTimeMillis()-lastFrame>3000||!valid(p)){
            unbind("电力端掉线或被接管");return;
        }
        boolean high=input?level.getBlockState(pos).getValue(RedstoneLampBlock.LIT):expected.getValue(LeverBlock.POWERED);
        b.append(Wire.send(target.peer,target.key,lease,input,high));
    }
    static void receive(String[] lines,ServerPlayer p){
        long now=System.currentTimeMillis();
        var next=Wire.read(lines,AtlasLink.peer,now);
        if(next==null){reset();return;}
        if(target==null||!target.peer.equals(next.peer)||!target.key.equals(next.key)||now-lastFrame>3000)reset();
        target=next;lastFrame=now;
        if(pos==null){info(next.label+"  "+(next.writable?"可读写":"只读"));return;}
        if(!valid(p)||input&&!next.writable){unbind("方块被更换或手动接管");return;}
        if(!next.echo.equals(lease)){
            if(now-boundAt>3500)unbind("电力端未确认");
            return;
        }
        if(!input&&expected.getValue(LeverBlock.POWERED)!=next.on){
            try{
                // Vanilla lever operation notifies the face it is attached to. No blocks are placed.
                ((LeverBlock)Blocks.LEVER).pull(expected,level,pos,p);
                expected=expected.setValue(LeverBlock.POWERED,next.on);
                if(!valid(p)){unbind("拉杆已失效");return;}
            }catch(RuntimeException unavailable){unbind("拉杆不可用");return;}
        }
        info(next.label+" "+(input?"灯→环 ":"环→杆 ")+next.description());
    }

    // Kept separate from the game API so the real wire path can be checked with a CLR fixture.
    record Wire(String peer,String key,String echo,boolean writable,boolean on,boolean pending,int status,String label){
        static String send(String peer,String key,String lease,boolean input,boolean high){
            return "PWR\t1\t"+peer+'\t'+key+'\t'+lease+'\t'+(input?"I":"O")+'\t'+(high?1:0)+'\n';
        }
        static Wire read(String[] rows,String session,long now){
            String row=null;
            if(rows.length==0||session.length()!=32)return null;
            try{
                String[] header=rows[0].split("\t",4);
                if(header.length<2||!header[0].equals("RW1"))return null;
                long stamp=Long.parseLong(header[1]);
                if(stamp<now-2200||stamp>now+500)return null;
                for(String line:rows){
                    if(!line.startsWith("PWR\t"))continue;
                    if(row!=null||line.length()>235)return null;
                    row=line;
                }
                if(row==null)return null;
                var t=row.split("\t",-1);
                if(t.length!=10||!t[1].equals("1")||!t[2].equals(session)||!t[3].matches("[0-9a-f]{32}")||
                    !t[4].matches("-|[0-9a-f]{32}")||!t[5].matches("[01]")||!t[6].matches("[01]")||
                    !t[7].matches("[01]")||!t[8].matches("[0-4]"))return null;
                String title=new String(Base64.getDecoder().decode(t[9]),StandardCharsets.UTF_8).replaceAll("[\\p{Cntrl}§]","");
                return new Wire(session,t[3],t[4],t[5].equals("1"),t[6].equals("1"),t[7].equals("1"),
                    Integer.parseInt(t[8]),title.substring(0,Math.min(9,title.length())));
            }catch(IllegalArgumentException bad){return null;}
        }
        String description(){
            if(status==3)return "保留原任务";
            if(status==4)return "未受理";
            if(pending)return "待拨动";
            return on?"开":"关";
        }
    }
}
