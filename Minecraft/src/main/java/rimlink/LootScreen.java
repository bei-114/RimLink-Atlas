package rimlink;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;
import static rimlink.LootWire.*;

/** Nearby and carried lists are rebuilt from the current authoritative snapshot only. */
final class LootScreen extends Screen {
    static final int MINT=0xff74e8c8,AMBER=0xffffc77c,WHITE=0xfff4f1e8,DIM=0xffb5cfdb;
    private static final int PAGE=5;
    private final String peer,vault,heldTicket;
    private final long opened=System.currentTimeMillis();
    private int left,top,page,body,first;
    private boolean carried;
    private Entry choice;
    private String mode="",key="";
    private long until;
    private List<Entry> rows=List.of();
    private final Map<Integer,ItemStack> icons=new HashMap<>();
    LootScreen(int body,int ground,boolean fromHand){
        super(Component.literal("搜刮与携出"));
        this.body=body;first=ground;carried=fromHand;
        var v=AtlasLoot.current();
        peer=AtlasLink.peer;vault=v==null?"":v.vault();
        heldTicket=fromHand?LootItem.ticket(Minecraft.getInstance().player.getMainHandItem(),vault):"";
        if(fromHand&&v!=null&&v.parcel(heldTicket)!=null)first=v.parcel(heldTicket).id();
    }
    @Override public boolean isPauseScreen(){return false;}
    private Snapshot current(){
        var v=AtlasLoot.current();
        return v!=null&&peer.equals(v.peer())&&(vault.isEmpty()||vault.equals(v.vault()))?v:null;
    }
    private String action(Snapshot v,Entry e){
        if(!e.carried())return e.game()?"DRESS":"TAKE";
        return AtlasLoot.present(minecraft.player,v.vault(),e)?"PUT":"RECOVER";
    }
    private String key(Snapshot v){
        return (v==null?"-":v.vault()+"/"+v.items().hashCode()+"/"+v.bodies().hashCode()+"/"+v.held())+
            "/"+AtlasLoot.busy()+"/"+(minecraft.player.getInventory().getFreeSlot()<0);
    }
    private Button button(int x,int y,int w,String label,boolean enabled,Runnable click){
        var b=Button.builder(Component.literal(label),p->click.run()).bounds(left+x,top+y,w,19).build();
        b.active=enabled;addRenderableWidget(b);return b;
    }
    private void change(boolean next){
        carried=next;page=body=first=0;choice=null;rebuildWidgets();
    }
    private void pick(Entry e){
        var v=current();
        if(v==null||!v.items().contains(e)||AtlasLoot.busy())return;
        choice=e;mode=action(v,e);until=System.currentTimeMillis()+8000;
        rebuildWidgets();
    }
    private void confirm(){
        var v=current();var e=choice;
        if(v!=null&&e!=null&&System.currentTimeMillis()<until&&v.items().contains(e)&&mode.equals(action(v,e))&&!AtlasLoot.busy()){
            AtlasControls.submit("loot "+v.peer()+" "+v.vault()+" "+mode+" "+e.row(),e.id());
        }
        choice=null;rebuildWidgets();
    }
    private String origin(Snapshot v,Entry e){
        return e.corpse()==0?e.source():v.bodies().get(e.corpse()).name()+" · "+e.source();
    }
    @Override protected void init(){
        left=(width-318)/2;top=(height-220)/2;
        if(minecraft.player==null)return;
        var v=current();key=key(v);rows=v==null?List.of():v.visible(carried,body,first);
        int pages=Math.max(1,(rows.size()+PAGE-1)/PAGE);page=Math.min(page,pages-1);
        button(104,7,64,"全部附近",carried||body!=0||first!=0,()->change(false));
        button(172,7,83,"已携出 "+(v==null?"—":v.held()+"/"+CAP),!carried,()->change(true));
        button(261,7,21,"<",page>0,()->{choice=null;page--;rebuildWidgets();});
        button(285,7,21,">",page+1<pages,()->{choice=null;page++;rebuildWidgets();});
        for(int i=0;i<PAGE&&page*PAGE+i<rows.size();i++){
            var e=rows.get(page*PAGE+i);
            var label=font.plainSubstrByWidth(origin(v,e),87)+"   "+e.name();
            var b=button(34,47+21*i,272,(e.equals(choice)?"§a▶ ":"")+font.plainSubstrByWidth(label,237),!AtlasLoot.busy(),()->pick(e));
            String coordinates=e.carried()?"编号 "+e.ticket().substring(0,8):"X "+(e.x()+17)+"  Z "+(e.z()-8);
            String tip=e.name()+"  #"+e.id()+"\n"+origin(v,e)+"   "+coordinates+"\n"+e.detail()+
                "\n"+clean(e.def())+(e.stuff().equals("-")?"":"  /  "+clean(e.stuff()));
            b.setTooltip(Tooltip.create(Component.literal(tip)));
            b.setTooltipDelay(java.time.Duration.ofMillis(300));
        }
        boolean blocked=choice==null||v==null||AtlasLoot.busy()||!choice.carried()&&
            (!choice.game()&&minecraft.player.getInventory().getFreeSlot()<0||v.held()>=CAP);
        String button=choice==null?"先选择一件物品":mode.equals("DRESS")?"确认分解并消耗遗体":mode.equals("TAKE")?"确认拾取整组":mode.equals("PUT")?"确认放回脚边":"找回原件并放回";
        button(12,190,70,"返回队伍",true,()->minecraft.setScreen(new AtlasControls.Panel()));
        button(87,190,145,button,!blocked,this::confirm);
        button(237,190,69,"关闭",true,this::onClose);
    }
    @Override public void tick(){
        if(minecraft.player==null||!Atlas.active){onClose();return;}
        var v=current();
        if(body!=0&&v!=null&&!v.bodies().containsKey(body)){change(false);return;}
        boolean reset=choice!=null&&(v==null||System.currentTimeMillis()>=until||!v.items().contains(choice)||
            !action(v,choice).equals(mode)||AtlasLoot.busy());
        if(reset)choice=null;
        if(reset||!key.equals(key(v)))rebuildWidgets();
    }
    @Override public void renderBackground(GuiGraphics g,int x,int y,float partial){
        g.fill(0,0,width,height,0x73091219);
        g.fill(left,top,left+318,top+220,0xfa13232c);
        g.fill(left,top,left+318,top+2,MINT);
        g.fill(left+11,top+31,left+307,top+44,0xff1f3642);
        g.fill(left+11,top+154,left+307,top+155,0xff365260);
    }
    private void line(GuiGraphics g,String s,int x,int y,int w,int color){
        g.drawString(font,font.plainSubstrByWidth(s,w),left+x,top+y,color,false);
    }
    @Override public void render(GuiGraphics g,int x,int y,float partial){
        super.render(g,x,y,partial);
        var v=current();long now=System.currentTimeMillis();
        line(g,carried?"殖民地原件":"搜刮战利品",12,13,88,MINT);
        if(v==null){
            line(g,"请等待双端连接并更新两端模组，重新打开面板",14,92,290,AMBER);
            return;
        }
        var fallen=v.bodies().get(body);
        String header=carried?"已从殖民地携出":body==0?"附近遗体与地面掉落":fallen==null?"遗体已移走":fallen.name()+" · 遗体和周围 2 格";
        line(g,header,14,33,205,WHITE);
        line(g,rows.size()+" 组  "+(page+1)+"/"+Math.max(1,(rows.size()+PAGE-1)/PAGE),236,33,69,DIM);
        if(rows.isEmpty()){
            line(g,carried?"暂时没有携出的物品":body==0?"周围没有可取物品，请靠近并检查视线":"暂无可取物品，试试“全部附近”",16,91,283,DIM);
        }
        for(int i=0;i<PAGE&&page*PAGE+i<rows.size();i++){
            var e=rows.get(page*PAGE+i);
            g.renderItem(icons.computeIfAbsent(e.icon(),k->LootItem.icon(e)),left+14,top+48+21*i);
        }
        String info=choice!=null?"#"+choice.id()+"  "+(choice.game()?origin(v,choice):choice.name())+"  "+choice.detail():
            carried?"放回后，原来的 MC 物品将失效。":"点选一行预览，悬停查看品质、材质和位置。";
        String hint=carried?"遗失也能找回原件，放在殖民地中你的脚边。":"每组占一个背包格，放回时会取出原件。";
        boolean warn=false;
        if(carried&&first==0&&!heldTicket.isEmpty()&&v.parcel(heldTicket)==null)hint="手中物品的原件已不在这里。";
        if(!carried&&v.clipped())hint="物品较多，先显示附近部分物品，请靠近目标。";
        if(choice!=null){
            if(mode.equals("RECOVER")){hint="背包里没有此物。找回后，旧物品全部失效。";warn=true;}
            if(mode.equals("DRESS")){
                hint=v.held()>=CAP?"请先腾出携出位置。":"将消耗这具野生动物遗体，产物落在附近。";
                warn=true;
            }
            if(mode.equals("TAKE")){
                if((choice.flags()&1)!=0){hint="殖民地已禁用此物或遗体，确认仍要拿取。";warn=true;}
                if(minecraft.player.getInventory().getFreeSlot()<0){hint="背包已满，请先腾出一个空格。";warn=true;}
                if(v.held()>=CAP){hint="携出位置已满，先放回一组。";warn=true;}
            }
        }
        if(AtlasLoot.busy()){hint="正在等待殖民地确认…";warn=false;}
        else if(choice==null&&AtlasLoot.messageAt>=opened&&now-AtlasLoot.messageAt<6000){hint=AtlasLoot.message;warn=false;}
        line(g,info,13,159,294,choice==null?DIM:WHITE);
        line(g,hint,13,174,294,warn?AMBER:MINT);
    }
}
