package rimlink;

import java.util.*;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Camera;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.renderer.*;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.world.item.*;
import net.minecraft.world.phys.*;
import org.joml.Matrix4f;
import static rimlink.LootWire.*;

/** Display-only remains and dropped objects. They never spawn another item or attackable body. */
final class LootView {
    private static final Map<Integer,ItemStack> icons=new HashMap<>();
    record Aim(int body,int ground){}
    private static double floor(Minecraft mc,int x,int z){
        var at=Atlas.O.offset(x,0,z);
        return mc.level.getBlockState(at).isCollisionShapeFullBlock(mc.level,at)?151.02:150.02;
    }
    static Aim aimed(Minecraft mc){
        var v=AtlasLoot.current();
        if(v==null||mc.player==null||mc.level==null)return null;
        Vec3 start=mc.player.getEyePosition(),end=start.add(mc.player.getViewVector(1).scale(5));
        double best=mc.hitResult==null||mc.hitResult.getType()==HitResult.Type.MISS?25:start.distanceToSqr(mc.hitResult.getLocation())+.01;
        Aim result=null;
        for(var b:v.bodies().values()){
            double x=b.x()+17.5,z=b.z()-7.5,y=floor(mc,b.x(),b.z());
            var hit=new AABB(x-.70,y,z-.70,x+.70,y+.78,z+.70).clip(start,end);
            if(hit.isPresent()&&start.distanceToSqr(hit.get())<best){
                best=start.distanceToSqr(hit.get());result=new Aim(b.id(),0);
            }
        }
        for(var e:v.items())if(e.src().equals("G")){
            double x=e.x()+17.5,z=e.z()-7.5,y=floor(mc,e.x(),e.z());
            var hit=new AABB(x-.35,y,z-.35,x+.35,y+.62,z+.35).clip(start,end);
            if(hit.isPresent()&&start.distanceToSqr(hit.get())<best){
                best=start.distanceToSqr(hit.get());result=new Aim(0,e.id());
            }
        }
        return result;
    }
    static void draw(Minecraft mc,Camera camera,MultiBufferSource.BufferSource batch,long now){
        var v=AtlasLoot.current();
        if(v==null||mc.player==null)return;
        Vec3 eye=camera.getPosition();
        Aim aim=mc.options.hideGui?null:aimed(mc);
        String label=null;int targetX=0,targetZ=0;
        for(var b:v.bodies().values()){
            double x=b.x()+17.5,z=b.z()-7.5;
            if(!WorldSurface.bounds.contains(b.x(),b.z())||!mc.level.hasChunkAt(Atlas.O.offset(b.x(),0,b.z())))continue;
            var look=Atlas.profiles.resolve(b.race(),b.person()?"visitor":"animal",null);
            float scale=look.scale()*.072f;
            var mat=new Matrix4f().translate((float)(x-eye.x),(float)(floor(mc,b.x(),b.z())-eye.y),(float)(z-eye.z))
                .rotateY((float)Math.atan2(eye.x-x,eye.z-z)).scale(scale).translate(b.person()?10:6,6,0).rotateZ(1.5708f);
            var vertex=batch.getBuffer(RenderType.debugQuads());
            RaceGeometry.figure((px,py,w,h,d,c)->AtlasView.rect(vertex,mat,px,py,w,h,d,(c&0xfefefe)>>>1),
                look,b.pawn(),b.hair(),b.skin(),b.coat(),false,0,1);
            if(aim!=null&&aim.body==b.id()){
                label=b.name()+" · 遗体";targetX=b.x();targetZ=b.z();
            }
        }
        var drawn=new HashSet<Long>();
        for(var e:v.items()){
            if(!e.src().equals("G")||!WorldSurface.bounds.contains(e.x(),e.z())||!mc.level.hasChunkAt(Atlas.O.offset(e.x(),0,e.z())))continue;
            if(!drawn.add(((long)e.x()<<32)^(e.z()&0xffffffffL)))continue;
            PoseStack stack=new PoseStack();
            stack.translate(e.x()+17.5-eye.x,floor(mc,e.x(),e.z())-eye.y+.25+.035*Math.sin(now*.004+e.id()),e.z()-7.5-eye.z);
            stack.mulPose(camera.rotation());
            stack.scale(.92f,.92f,.92f);
            var icon=icons.computeIfAbsent(e.icon(),k->LootItem.icon(e));
            mc.getItemRenderer().renderStatic(icon,ItemDisplayContext.GROUND,15728880,OverlayTexture.NO_OVERLAY,stack,batch,mc.level,e.id());
            if(aim!=null&&aim.ground==e.id()){label=e.name();targetX=e.x();targetZ=e.z();}
        }
        if(label!=null){
            String text=mc.font.plainSubstrByWidth(label,136)+"   潜行右键搜刮";
            var plate=new Matrix4f().translate((float)(targetX+17.5-eye.x),
                (float)(floor(mc,targetX,targetZ)-eye.y+1.06),(float)(targetZ-7.5-eye.z)).rotate(camera.rotation());
            float w=mc.font.width(text)*.008f+.075f;
            AtlasView.rect(batch.getBuffer(RenderType.debugQuads()),plate,-w,-.114f,2*w,.221f,-.02f,0x122332);
            plate.scale(.016f,-.016f,.016f);
            mc.font.drawInBatch(text,-mc.font.width(text)/2f,-4,0xffffd094,true,plate,batch,Font.DisplayMode.NORMAL,0,15728880);
        }
    }
}
