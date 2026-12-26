package rimlink;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.UUID;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import rimlink.CareWire.*;

/** The integrated server validates the same entity and plain inventory stack shown in the panel. */
final class AtlasCare {
    static volatile Focus focus;
    static volatile View view;
    static volatile String message="",reason="";
    static volatile long messageAt;
    private record Pending(Request request,boolean paid,boolean recovered){}
    private static volatile Pending pending;
    private static boolean loaded;
    static void reset(){
        focus=null;view=null;pending=null;loaded=false;message=reason="";messageAt=0;
    }
    static boolean busy(){return pending!=null;}
    static void note(ServerPlayer p,String text){
        message=text;messageAt=System.currentTimeMillis();
        AtlasLink.notify(p,text);
    }
    static boolean matches(ItemStack stack,Action a){
        return !stack.isEmpty()&&!a.item.isEmpty()&&stack.getComponentsPatch().isEmpty()
            &&BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals("minecraft:"+a.item);
    }
    static ItemStack stack(Player p,Action a){
        if(a.item.isEmpty())return ItemStack.EMPTY;
        if(matches(p.getMainHandItem(),a))return p.getMainHandItem();
        if(matches(p.getOffhandItem(),a))return p.getOffhandItem();
        for(ItemStack s:p.getInventory().items)if(matches(s,a))return s;
        return ItemStack.EMPTY;
    }
    static Focus tile(Player p,String peer){
        var hit=p.pick(5,1,false);
        if(!(hit instanceof BlockHitResult b)||hit.getType()!=HitResult.Type.BLOCK)return null;
        var at=b.getBlockPos();
        int x=at.getX()-17,z=at.getZ()+8;
        return at.getY()>=149&&at.getY()<=153&&WorldSurface.bounds.contains(x,z)?new Focus(peer,true,0,x,z):null;
    }
    private static String check(ServerPlayer p,Focus target){
        if(!AtlasLink.live()||!Encounters.live()||!AtlasLink.peer.equals(target.peer()))return "请等待殖民地连接并显示角色";
        if(!p.isAlive()||p.isSpectator()||p.serverLevel()!=p.getServer().overworld()||Math.abs(p.getY()-150)>4||
            !WorldSurface.bounds.contains(p.getX()-17.5,p.getZ()+7.5))return "请回到共享地面附近";
        if(target.tile()){
            var aimed=tile(p,target.peer());
            if(aimed==null||!aimed.matches(target))return "请重新对准 5 格内的地面或建筑";
        }else{
            var body=Encounters.bodies.get(target.id());
            if(body==null||body.isRemoved()||body.level()!=p.level()||body.pawn==null||!body.isAlive()||
                body.pawn.id()!=target.id()||p.distanceToSqr(body)>25)return "请靠近目标至 5 格内";
            if(!p.hasLineOfSight(body))return "请移到能直接看见目标的位置";
        }
        return "";
    }
    static void receive(String[] lines,long stamp){
        var f=focus;
        view=f!=null&&f.peer().equals(AtlasLink.peer)?CareWire.read(lines,f,stamp):null;
    }
    static void publish(StringBuilder out){
        var f=focus;
        if(f!=null&&reason.isEmpty()&&f.peer().equals(AtlasLink.peer))out.append(f.row());
        var hold=pending;
        if(hold!=null&&!hold.recovered&&!hold.request.expired(System.currentTimeMillis())&&
           hold.request.target().peer().equals(AtlasLink.peer))out.append(hold.request.row()).append('\n');
    }
    private static Path folder(){return Atlas.dir.resolve("care");}
    static void use(ServerPlayer p,String task,int id){
        try{
            var f=focus;var v=view;
            String[] fields=task.split(" ",-1);
            long now=System.currentTimeMillis();
            if(fields.length!=4||f==null||v==null||!f.matches(v.target())||!v.fresh(now)||
               !fields[1].equals(f.peer())||v.target().id()!=id||!fields[2].equals(f.tile()?"T":"P"))
                throw new IllegalStateException("目标已变化，请重新选取");
            var action=Action.valueOf(fields[3]);
            var t=v.target();
            if(!v.has(action))throw new IllegalStateException("目标已不需要这项互动");
            String blocked=check(p,t);
            if(!blocked.isEmpty())throw new IllegalStateException(blocked);
            var data=TransferData.get(p.getServer());
            if(!loaded||pending!=null||!data.care.isEmpty())throw new IllegalStateException("上一项互动还在处理");
            ItemStack item=stack(p,action);
            if(!action.item.isEmpty()&&item.isEmpty())throw new IllegalStateException("没有对应的普通物品，请检查背包");
            boolean paid=!action.item.isEmpty()&&!p.isCreative();
            var request=new Request(t,action,UUID.randomUUID().toString().replace("-",""),now);
            // No CA frame can reference this unique offer until the server finishes reserving the item.
            var path=request.file(folder(),".offer");
            Protocol.atomicNew(path,request.row().getBytes(StandardCharsets.UTF_8));
            if(paid){
                int before=item.getCount();
                item.shrink(1);
                p.getInventory().setChanged();
                data.care=p.getUUID()+" "+data.channel+" "+request.row();
                try{data.durableSave(p.getServer());}
                catch(Exception failed){
                    item.setCount(before);p.getInventory().setChanged();data.care="";data.setDirty();
                    Files.deleteIfExists(path);
                    throw new IllegalStateException("无法保存预留记录，已取消互动");
                }
            }
            pending=new Pending(request,paid,false);
            message="正在等待殖民地确认";messageAt=now;
        }catch(IllegalArgumentException|IllegalStateException ex){note(p,ex.getMessage());}
         catch(Exception ex){note(p,"无法提交互动，请检查本机配对目录");}
    }
    static void update(ServerPlayer p){
        var f=focus;
        reason=f==null?"":check(p,f);
        if(f==null||!reason.isEmpty())view=null;
        try{
            if(!loaded){
                String saved=TransferData.get(p.getServer()).care;
                if(!saved.isEmpty()){
                    var fields=saved.split(" ",3);
                    if(fields.length!=3||!fields[0].equals(p.getUUID().toString())||!fields[1].equals(Atlas.channel(p.getServer())))return;
                    Request r=Request.parse(fields[2]);
                    if(r.action().item.isEmpty())return;
                    pending=new Pending(r,true,true);
                }
                loaded=true;
            }
            var hold=pending;
            if(hold==null)return;
            var r=hold.request;
            var result=CareWire.poll(folder(),r,System.currentTimeMillis(),hold.recovered||
                (!AtlasLink.peer.isEmpty()&&!AtlasLink.peer.equals(r.target().peer())));
            if(result==null)return;
            String text=result.note();
            if(hold.paid){
                var data=TransferData.get(p.getServer());
                if(result.status().equals("no")){
                    // Only a declined receipt or a won cancellation can restore the original plain stack.
                    var item=BuiltInRegistries.ITEM.get(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("minecraft",r.action().item));
                    ItemStack refund=new ItemStack(item);
                    if(!p.getInventory().add(refund)&&!refund.isEmpty())p.drop(refund,false);
                    text+=" · 已退回物品";
                }else if(result.status().equals("unknown"))text+=" · 未自动退款";
                data.care="";data.setDirty();
                pending=null;
                if(result.status().equals("no"))data.durableSave(p.getServer());
            }
            pending=null;
            note(p,text);
        }catch(Exception e){
            if(System.currentTimeMillis()-messageAt>8000)note(p,"互动记录读写失败，请检查本机配对目录");
        }
    }
}
