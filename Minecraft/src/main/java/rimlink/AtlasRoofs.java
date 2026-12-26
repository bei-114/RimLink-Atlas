package rimlink;

import java.util.UUID;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

/** Session-local roof layer. No generated blocks, persistent block ownership or chunk loads. */
@Mod.EventBusSubscriber(modid="rimlink",value=Dist.CLIENT)
public final class AtlasRoofs {
    static final int RADIUS=24,SIDE=2*RADIUS+1,Y=154;
    static final String CODES=".-npbCRH";
    private static volatile String owner="";
    private static volatile Survey scan;
    private static long requestedAt;

    record Survey(int x,int z,String cells,long timestamp) {
        static Survey parse(String[] rows,String token,WorldGrid.Bounds bounds,long now){
            if(token.length()!=32)return null;
            Survey result=null;
            for(String row:rows){
                if(!row.startsWith("O\t"))continue;
                if(result!=null||row.length()>SIDE*SIDE+56)return null;
                String[] p=row.split("\t",-1);
                if(p.length!=6||!p[1].equals("1")||!p[2].equals(token)||p[5].length()!=SIDE*SIDE)return null;
                int x,z;
                try{x=Integer.parseInt(p[3]);z=Integer.parseInt(p[4]);}
                catch(NumberFormatException e){return null;}
                if(!bounds.contains(x,z))return null;
                for(int i=0;i<p[5].length();i++)if(CODES.indexOf(p[5].charAt(i))<0)return null;
                result=new Survey(x,z,p[5],now);
            }
            return result;
        }
        char at(int dx,int dz){
            long u=(long)dx-x+RADIUS,v=(long)dz-z+RADIUS;
            if(u<0||v<0||u>=SIDE||v>=SIDE)return '.';
            return cells.charAt((int)(v*SIDE+u));
        }
        boolean fresh(long now){return timestamp<=now+500&&timestamp>=now-3000;}
    }
    static boolean enabled(){return !owner.isEmpty();}
    static String label(){return enabled()?"屋顶 开":"屋顶 关";}
    static String actionLabel(int x,int z){
        var s=scan;
        if(s==null||!s.fresh(System.currentTimeMillis()))return "屋顶同步中";
        return switch(s.at(x,z)){
            case 'p' -> "撤销建顶";case '-' -> "标记建顶";
            case 'n' -> "禁止建顶";case 'b' -> "已有规划";
            case 'C' -> "已建屋顶";case 'R','H' -> "天然岩顶";
            default -> "范围外";
        };
    }
    static boolean canMark(int x,int z){
        var s=scan;
        return s!=null&&s.fresh(System.currentTimeMillis())&&"p-".indexOf(s.at(x,z))>=0;
    }
    static void reset(){
        owner="";scan=null;requestedAt=0;
        if(Atlas.verb.startsWith("roof,")){Atlas.order=Atlas.verb="-";Atlas.arg=0;}
    }
    static void publish(StringBuilder b){
        if(enabled()&&owner.equals(AtlasLink.peer)&&AtlasLink.live())b.append("O\t1\t").append(owner).append('\n');
    }
    static void receive(String[] lines){
        if(!enabled())return;
        if(!owner.equals(AtlasLink.peer)){reset();return;}
        scan=Survey.parse(lines,owner,WorldSurface.bounds,System.currentTimeMillis());
    }
    static void expire(ServerPlayer p){
        if(Atlas.verb.startsWith("roof,")&&System.currentTimeMillis()-requestedAt>6000){
            Atlas.order=Atlas.verb="-";Atlas.arg=0;
            AtlasLink.notify(p,"屋顶作业回执超时，请在殖民地核实");
        }
    }
    static void button(ServerPlayer p,String task){
        if(task.equals("roof toggle")){
            if(enabled()){
                reset();
                AtlasLink.notify(p,"已隐藏屋顶，已经发出的建顶任务不受影响");
            }else{
                if(!AtlasLink.live()||!Atlas.visible)throw new IllegalStateException("请先连接殖民地并开启角色显示");
                owner=AtlasLink.peer;
                AtlasLink.notify(p,"已显示附近屋顶 · 联动地图可标记建顶");
            }
            return;
        }
        String[] a=task.split(" ");
        if(a.length!=4||!a[1].equals("mark"))throw new IllegalArgumentException("无效屋顶请求");
        long now=System.currentTimeMillis();
        var s=scan;
        if(!enabled()||!owner.equals(AtlasLink.peer)||!AtlasLink.live()||s==null||!s.fresh(now))throw new IllegalStateException("请开启屋顶显示，等待同步");
        if(!Atlas.order.equals("-"))throw new IllegalStateException("请等待上一项操作完成");
        int x=Integer.parseInt(a[2]),z=Integer.parseInt(a[3]);
        if(!WorldSurface.bounds.contains(x,z)||Math.abs(p.getY()-150)>16)throw new IllegalArgumentException("请回到共享地表");
        String mode=switch(s.at(x,z)){
            case 'p' -> "cancel";
            case '-' -> "build";
            case '.' -> throw new IllegalArgumentException("只能选择附近 24 格内的已探索区域");
            case 'n' -> throw new IllegalArgumentException("该格为禁止建顶区");
            case 'b' -> throw new IllegalArgumentException("殖民地已有建顶标记");
            default -> throw new IllegalArgumentException("无法移除实际屋顶或天然岩层");
        };
        Atlas.order=UUID.randomUUID().toString();
        Atlas.arg=0;requestedAt=now;
        Atlas.verb="roof,"+x+","+z+","+mode+","+owner+","+now;
        AtlasLink.notify(p,mode.equals("build")?"已申请建顶，等待确认":"已申请撤销标记，等待确认");
    }

    private static void panel(VertexConsumer v,Matrix4f mat,float x,float y,float z,float w,float d,int rgb){
        int color=0xff000000|rgb;
        v.addVertex(mat,x,y,z).setColor(color);
        v.addVertex(mat,x,y,z+d).setColor(color);
        v.addVertex(mat,x+w,y,z+d).setColor(color);
        v.addVertex(mat,x+w,y,z).setColor(color);
    }
    private static void edge(VertexConsumer v,Matrix4f mat,float x,float z,float u,float w,float height,int rgb){
        int color=0xff000000|rgb;
        v.addVertex(mat,x,0,z).setColor(color);
        v.addVertex(mat,u,0,w).setColor(color);
        v.addVertex(mat,u,height,w).setColor(color);
        v.addVertex(mat,x,height,z).setColor(color);
    }
    private static final boolean[] drawn=new boolean[SIDE*SIDE];
    @SubscribeEvent public static void draw(RenderLevelStageEvent event){
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES||!enabled()||!Atlas.visible)return;
        var mc=Minecraft.getInstance();
        var s=scan;
        if(s==null||!s.fresh(System.currentTimeMillis())||!AtlasLink.live()||mc.level==null||mc.level.dimension()!=Level.OVERWORLD)return;
        var eye=event.getCamera().getPosition();
        if(Math.abs(eye.y-Y)>24)return;
        int ox=WorldGrid.CX+s.x()-RADIUS,oz=WorldGrid.CZ+s.z()-RADIUS;
        Matrix4f m=new Matrix4f().translate((float)(ox-eye.x),(float)(Y-eye.y),(float)(oz-eye.z));
        var batch=mc.renderBuffers().bufferSource();
        var layer=RenderType.debugQuads();
        VertexConsumer v=null;
        var p=new BlockPos.MutableBlockPos();
        for(int i=0;i<drawn.length;i++){
            char code=s.cells().charAt(i);
            drawn[i]=false;
            if("CRHbp".indexOf(code)<0)continue;
            int x=i%SIDE,z=i/SIDE;
            p.set(ox+x,Y,oz+z);
            if(!WorldSurface.bounds.contains(p.getX()-WorldGrid.CX,p.getZ()-WorldGrid.CZ)||
                !mc.level.hasChunkAt(p)||!mc.level.getBlockState(p).isAir())continue;
            if(v==null)v=batch.getBuffer(layer);
            if(code=='b'||code=='p'){
                int tint=code=='p'?0x64e4d1:0xf2ba68;
                panel(v,m,x+.04f,0,z+.04f,.92f,.05f,tint);
                panel(v,m,x+.04f,0,z+.91f,.92f,.05f,tint);
                panel(v,m,x+.04f,0,z+.09f,.05f,.82f,tint);
                panel(v,m,x+.91f,0,z+.09f,.05f,.82f,tint);
            }else drawn[i]=true;
        }
        if(v==null)return;
        for(int i=0;i<drawn.length;i++){
            if(!drawn[i])continue;
            char code=s.cells().charAt(i);
            int x=i%SIDE,z=i/SIDE;
            int pattern=Math.floorMod((x+ox)*17+(z+oz)*37,4)*0x030303;
            int top=(code=='C'?0x8c5150:code=='R'?0x7c8084:0x515761)+pattern;
            int trim=(code=='C'?0x66413a:code=='R'?0x53565b:0x383c42)+pattern;
            int underside=(code=='C'?0x99754e:code=='R'?0x676b70:0x47464a)+pattern;
            float h=code=='C'?.16f:.28f;
            panel(v,m,x,h,z,1,1,top);
            panel(v,m,x,0,z+1,1,-1,underside);
            if(code=='C'){
                if(eye.y>Y+h)panel(v,m,x,h+.002f,z+.91f,1,.09f,trim);
                if(eye.y<Y)panel(v,m,x+.04f,-.002f,z+1,.1f,-1,trim);
            }
            if(z==0||!drawn[i-SIDE]||s.cells().charAt(i-SIDE)!=code)edge(v,m,x+1,z,x,z,h,trim);
            if(z==SIDE-1||!drawn[i+SIDE]||s.cells().charAt(i+SIDE)!=code)edge(v,m,x,z+1,x+1,z+1,h,trim);
            if(x==0||!drawn[i-1]||s.cells().charAt(i-1)!=code)edge(v,m,x,z,x,z+1,h,trim);
            if(x==SIDE-1||!drawn[i+1]||s.cells().charAt(i+1)!=code)edge(v,m,x+1,z+1,x+1,z,h,trim);
        }
        batch.endBatch(layer);
    }
}
