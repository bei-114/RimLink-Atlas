package rimlink;

import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraftforge.client.ForgeRenderTypes;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.resources.ResourceLocation;
import org.joml.Matrix4f;

/** Render-thread only. Reuse a fixed number of texture names even across world changes. */
final class ClientPortraits {
    private static final Map<Integer,Slot> textures=new HashMap<>();
    private static final BitSet used=new BitSet();
    private static boolean warned=false;
    private static final int E=PortraitFeed.EDGE;
    static final class Slot {
        final int index;
        final DynamicTexture texture;
        final ResourceLocation key;
        PortraitFeed.Picture uploaded;
        Slot(){
            index=used.nextClearBit(0);
            key=ResourceLocation.fromNamespaceAndPath("rimlink","live/pawn_"+index);
            texture=new DynamicTexture(E,E,true);
            Minecraft.getInstance().getTextureManager().register(key,texture);
            used.set(index);
        }
        void update(PortraitFeed.Picture p){
            if(uploaded==p)return;
            if(uploaded==null||!Arrays.equals(uploaded.rgba(),p.rgba())){
                var image=texture.getPixels();
                for(int i=0;i<E*E;i++)image.setPixelRGBA(i%E,i/E,p.color(i));
                texture.upload();
                texture.setFilter(true,false);
            }
            uploaded=p;
        }
        void release(){
            used.clear(index);
            Minecraft.getInstance().getTextureManager().release(key);
        }
    }
    static void prune(Set<Integer> seen,long now){
        var it=textures.entrySet().iterator();
        while(it.hasNext()){
            var e=it.next();
            if(!seen.contains(e.getKey())||PortraitFeed.picture(e.getKey(),now)==null){
                e.getValue().release();it.remove();
            }
        }
    }
    private static void vertex(VertexConsumer v,Matrix4f m,float x,float y,float u,float t) {
        v.addVertex(m,x,y,0).setColor(255,255,255,255).setUv(u,t)
                .setOverlay(OverlayTexture.NO_OVERLAY).setLight(15728880).setNormal(0,1,0);
    }
    static boolean draw(MultiBufferSource batch,Matrix4f body,int id,boolean person,long now) {
        var p=PortraitFeed.picture(id,now);
        if(p==null)return false;
        if(textures.size()>=PortraitFeed.LIMIT&&!textures.containsKey(id))return false;
        Slot slot;
        try {
            slot=textures.computeIfAbsent(id,k->new Slot());
            slot.update(p);
        }catch(RuntimeException ex){
            if(!warned){warned=true;System.err.println("[Atlas] Portrait upload unavailable: "+ex);}
            return false;
        }
        // Keep feet at y=0 and preserve the aspect of headgear, ears, wings and tails.
        float h=person?21:13;
        float w=h*(p.right()-p.left())/(p.bottom()-p.top());
        if(w>32){h*=32/w;w=32;}
        // Keep depth writes enabled. Chests and other block entities draw later.
        var v=batch.getBuffer(ForgeRenderTypes.getUnlitTranslucent(slot.key));
        float u0=p.left()/(float)E, u1=p.right()/(float)E;
        float t0=p.top()/(float)E,t1=p.bottom()/(float)E;
        vertex(v,body,-w/2,0,u0,t1);vertex(v,body,w/2,0,u1,t1);
        vertex(v,body,w/2,h,u1,t0);vertex(v,body,-w/2,h,u0,t0);
        return true;
    }
}
