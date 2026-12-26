package rimlink;

import java.util.UUID;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.*;
import static rimlink.LootWire.*;

final class AtlasLoot {
    static volatile Snapshot view;
    private static volatile Request pending;
    static volatile String message="";
    static volatile long messageAt;
    static void reset(){view=null;pending=null;message="";messageAt=0;}
    static boolean busy(){return pending!=null;}
    static Snapshot current(){
        var v=view;
        return v!=null&&v.fresh(AtlasLink.peer,System.currentTimeMillis())&&Encounters.live()?v:null;
    }
    static void receive(String[] lines,long stamp){view=LootWire.read(lines,AtlasLink.peer,stamp);}
    static void publish(StringBuilder out){
        String peer=AtlasLink.peer;
        if(!valid(peer))return;
        out.append("LV\t1\t").append(peer).append('\n');
        var command=pending;
        if(command!=null&&command.peer().equals(peer)&&command.fresh(System.currentTimeMillis()))
            out.append(command.row()).append('\n');
    }
    static void note(ServerPlayer p,String value){
        message=value;messageAt=System.currentTimeMillis();
        AtlasLink.notify(p,value);
    }
    static boolean present(Player p,String vault,Entry e){
        for(int i=0;i<p.getInventory().getContainerSize();i++)
            if(LootItem.matches(p.getInventory().getItem(i),vault,e))return true;
        return false;
    }
    static boolean near(Player p,int x,int z){
        if(!WorldSurface.bounds.contains(x,z))return false;
        var base=Atlas.O.offset(x,0,z);
        if(!p.level().hasChunkAt(base))return false;
        double y=base.getY()+(p.level().getBlockState(base).isCollisionShapeFullBlock(p.level(),base)?1:0);
        Vec3 at=new Vec3(base.getX()+.5,y+.36,base.getZ()+.5);
        return p.distanceToSqr(at)<=25&&p.level().clip(new ClipContext(p.getEyePosition(),at,
            ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p)).getType()==HitResult.Type.MISS;
    }
    static void use(ServerPlayer p,String task,int id){
        Snapshot v=current();
        String[] a=task.split(" ",5);
        if(v==null||a.length!=5||!v.peer().equals(a[1])||!v.vault().equals(a[2])||!p.isAlive()||p.isSpectator()||
            p.serverLevel()!=p.getServer().overworld()||Math.abs(p.getY()-150)>4||
            !WorldSurface.bounds.contains(p.getX()-17.5,p.getZ()+7.5)){
            note(p,"请回到共享地图，等待连接并重新选择");return;
        }
        if(pending!=null){note(p,"上一项搜刮还在确认中");return;}
        Entry found=null;
        for(var e:v.items())if(e.id()==id&&e.row().equals(a[4])){found=e;break;}
        if(found==null){note(p,"物品已变化，请重新选择");return;}
        if(found.carried()){
            boolean have=present(p,v.vault(),found);
            if(!a[3].equals(have?"PUT":"RECOVER")){note(p,"背包已变化，请重新确认");return;}
        }else{
            if(!(found.game()?"DRESS":"TAKE").equals(a[3])||!near(p,found.x(),found.z())){note(p,"请走到 5 格以内，保持视线畅通");return;}
            if(v.held()>=CAP){note(p,"已携出列表已满，先放回一组");return;}
            if(!found.game()&&p.getInventory().getFreeSlot()<0){note(p,"需要一个空背包格，原物品未移动");return;}
        }
        pending=new Request(v.peer(),v.vault(),UUID.randomUUID().toString().replace("-",""),System.currentTimeMillis(),a[3],found);
    }
    // No item exists in two games. The single real object lives either on the map or in the colony vault.
    // A missed reply never mints a second token. The vault offers explicit release even after an MC save rollback.
    static void update(ServerPlayer p){
        var r=pending;
        if(r==null)return;
        var v=view;
        if(v!=null&&v.fresh(AtlasLink.peer,System.currentTimeMillis())&&r.acknowledged(v)){
            pending=null;
            if(!r.settled(v)){
                note(p,v.reply().status().equals("no")?v.reply().note():"处理结果需核对，请查看已携出列表");return;
            }
            var inv=p.getInventory();
            var e=r.entry();
            if(e.game()){note(p,v.reply().note());return;}
            if(e.carried()){
                for(int i=0;i<inv.getContainerSize();i++)
                    if(LootItem.matches(inv.getItem(i),r.vault(),e))inv.removeItemNoUpdate(i);
                inv.setChanged();p.inventoryMenu.broadcastChanges();
                note(p,v.reply().note());return;
            }
            var held=v.parcel(r.nonce());
            int slot=inv.getFreeSlot();
            if(slot<0||!p.isAlive()||p.isSpectator()){
                note(p,"原件已保存，可用 V → 搜刮 → 已携出 放回");return;
            }
            if(!present(p,r.vault(),held)){
                inv.setItem(slot,LootItem.carried(v,held,Atlas.channel(p.getServer())));
                inv.setChanged();p.inventoryMenu.broadcastChanges();
            }
            note(p,"拾取了 "+held.name());return;
        }
        if(System.currentTimeMillis()-r.sent()>TTL+2000||r.sent()>System.currentTimeMillis()+1000||v!=null&&!r.binds(v)){
            pending=null;
            note(p,"未收到搜刮确认，请查看地面和已携出列表");
        }
    }
}
