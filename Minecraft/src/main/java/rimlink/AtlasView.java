package rimlink;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.RenderLevelStageEvent;
import net.minecraftforge.client.event.ClientPlayerNetworkEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import org.joml.Matrix4f;

/** Transient colony figures. Nothing is spawned in the Minecraft save. */
@Mod.EventBusSubscriber(modid="rimlink",value=Dist.CLIENT)
public final class AtlasView {
    private static final Map<Integer,double[]> motion=new HashMap<>();
    private static long last;
    static void rect(VertexConsumer v,Matrix4f m,float x,float y,float w,float h,float z,int c) {
        int col=c|0xff000000;
        v.addVertex(m,x,y,z).setColor(col);
        v.addVertex(m,x+w,y,z).setColor(col);
        v.addVertex(m,x+w,y+h,z).setColor(col);
        v.addVertex(m,x,y+h,z).setColor(col);
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut event) {
        motion.clear();PortraitFeed.stop();ClientPortraits.prune(Set.of(),System.currentTimeMillis());
    }
    @SubscribeEvent public static void draw(RenderLevelStageEvent event) {
        if(event.getStage()!=RenderLevelStageEvent.Stage.AFTER_ENTITIES)return;
        var mc=Minecraft.getInstance();
        var f=Atlas.frame;
        long now=System.currentTimeMillis();
        if(!Atlas.visible || f==null || mc.level==null || mc.level.dimension()!=Level.OVERWORLD || now-f.stamp()>6000){ motion.clear();ClientPortraits.prune(Set.of(),now);return; }
        var camera=event.getCamera();var eye=camera.getPosition();
        PortraitFeed.eye=new PortraitFeed.Eye(eye.x,eye.z,now);
        var batch=mc.renderBuffers().bufferSource();
        double smooth=1-Math.exp(-Math.max(1,now-last)/110.0);last=now;
        var seen=new HashSet<Integer>();
        for(var a:f.actors()) {
            if(!WorldSurface.bounds.contains(a.x(),a.z())||Math.hypot(a.x()+17.5-eye.x,a.z()-7.5-eye.z)>40)continue;
            seen.add(a.id());
            double[] pos=motion.computeIfAbsent(a.id(),i->new double[]{a.x(),a.z()});
            pos[0]+=(a.x()-pos[0])*smooth;pos[1]+=(a.z()-pos[1])*smooth;
            double x=17.5+pos[0],z=-7.5+pos[1],y=150.02;
            var feet=BlockPos.containing(x,y,z);
            if(mc.level.getBlockState(feet).isCollisionShapeFullBlock(mc.level,feet))y+=1;
            double dist=eye.distanceToSqr(x,y+1,z);
            if(dist<.45 || dist>38*38)continue;
            Matrix4f matrix=new Matrix4f().translate((float)(x-eye.x),(float)(y-eye.y),(float)(z-eye.z));
            double yaw=Math.atan2(eye.x-x,eye.z-z);
            int side=Math.floorMod(a.direction()-2+(int)Math.round(yaw*2/Math.PI),4);
            float walk=a.moving()?(float)Math.sin(now*.016+a.id()):0;
            Matrix4f body=new Matrix4f(matrix).rotateY((float)yaw).scale(.083f*a.look().scale()).translate(0,Math.abs(walk),0);
            boolean down=a.kind().equals("down");
            if(down)body.translate(10,6,0).rotateZ(1.57f);
            if(!ClientPortraits.draw(batch,body,a.id(),a.look().person(),now)){
                var shape=batch.getBuffer(RenderType.debugQuads());
                RaceGeometry.figure((px,py,w,h,depth,color)->rect(shape,body,px,py,w,h,depth,color),a.look(),a.id(),a.hair(),a.skin(),a.coat(),a.armed(),walk,side);
            }
            if(dist<20*20 && !mc.options.hideGui) {
                var v=batch.getBuffer(RenderType.debugQuads());
                float height=down?1.22f:!a.look().person()?1.48f:2.12f+a.look().extra();
                Matrix4f label=new Matrix4f(matrix).translate(0,height*a.look().scale(),0).rotate(camera.rotation());
                boolean exposed=a.side().bit!=0&&Encounters.live()&&Encounters.rules.allows(a.side());
                int accent=exposed?0xff965e:a.kind().equals("enemy")?0xff746c:a.kind().equals("draft")?0xf6c667:0x6de6d0;
                rect(v,label,-.4f,-.135f,.8f,.055f,0,0x0e1922);
                rect(v,label,-.39f,-.125f,.78f*Math.min(100,Math.max(a.hp(),0))/100,.035f,.001f,a.hp()>50?accent:0xff6262);
                String text=(exposed?"! "+a.side().label+"可伤  ":"")+"#"+a.id()+" "+a.name();
                boolean detail=dist<100 && a.look().person();
                String line=detail?a.job()+"  "+a.hp()+"%":"";
                float width=Math.max(mc.font.width(text),mc.font.width(line))*.018f+.09f;
                // Keep the plate and glyphs on separate planes to avoid z-fighting.
                rect(v,label,-width/2,-.078f,width,detail?.428f:.23f,-.025f,0x152433);
                label.translate(0,0,.015f).scale(.018f,-.018f,.018f);
                mc.font.drawInBatch(text,-mc.font.width(text)/2f,-6,accent|0xff000000,true,label,batch,Font.DisplayMode.NORMAL,0,15728880);
                if(detail)mc.font.drawInBatch(line,-mc.font.width(line)/2f,-17,0xfff4f0df,true,label,batch,Font.DisplayMode.NORMAL,0,15728880);
            }
        }
        LootView.draw(mc,camera,batch,now);
        motion.keySet().retainAll(seen);
        batch.endBatch();
        ClientPortraits.prune(seen,now);
    }
}
