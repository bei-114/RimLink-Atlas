package rimlink;

import java.util.List;
import java.util.Objects;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.player.Player;
import rimlink.CareWire.*;
import static rimlink.CareWire.Action.*;

final class CareScreen extends Screen {
    private static final int MINT=0xff70e8c7,AMBER=0xffffc17f,WHITE=0xfff4f1e8,DIM=0xffb5cfdb;
    private static final List<Action> FOODS=List.of(APPLE,BERRY,CARROT,BREAD,WHEAT,MEAT);
    private final int actor;
    private final String peer;
    private final long opened=System.currentTimeMillis();
    private int left,top;
    private boolean place;
    private Focus focus,confirmed;
    private Action choice;
    private long deadline;
    private String key="";
    CareScreen(int actor){
        super(Component.literal("近身互动"));
        this.actor=actor;place=actor<=0;peer=AtlasLink.peer;
    }
    @Override public boolean isPauseScreen(){return false;}
    @Override public void removed(){
        if(Objects.equals(AtlasCare.focus,focus)){AtlasCare.focus=null;AtlasCare.view=null;}
        super.removed();
    }
    private void select(boolean tile){
        place=tile;focus=null;choice=null;AtlasCare.view=null;rebuildWidgets();
    }
    private View current(){
        var info=AtlasCare.view;
        return focus!=null&&info!=null&&focus.matches(info.target())&&info.fresh(System.currentTimeMillis())&&
            peer.equals(AtlasLink.peer)&&Encounters.live()&&AtlasCare.reason.isEmpty()?info:null;
    }
    private String reason(){
        if(!peer.equals(AtlasLink.peer)||!AtlasLink.live())return "连接已变化，请在重新配对后打开互动";
        if(focus==null)return "请先对准 5 格内的共享建筑或地面";
        if(!AtlasCare.reason.isEmpty())return AtlasCare.reason;
        return System.currentTimeMillis()-opened>5000?"未收到目标状态，请检查两端版本或重新对准":"正在查看目标状态…";
    }
    private static Action food(Player p,View v){
        if(v!=null){
            for(Action action:FOODS)if(v.has(action)&&AtlasCare.matches(p.getMainHandItem(),action))return action;
            for(Action action:FOODS)if(v.has(action)&&!AtlasCare.stack(p,action).isEmpty())return action;
        }
        return null;
    }
    private String state(){
        var v=current();
        int items=0;
        for(Action a:Action.values())if(!a.item.isEmpty()&&!AtlasCare.stack(minecraft.player,a).isEmpty())items|=1<<a.ordinal();
        return (v==null?"-":v.kind()+"/"+v.flags()+"/"+v.target().id())+"/"+items+"/"+food(minecraft.player,v)+
            "/"+AtlasCare.busy()+"/"+choice+"/"+AtlasAnimals.has(actor);
    }
    private void choose(Action action,int shownId){
        View v=current();
        if(v==null||v.target().id()!=shownId||!v.has(action)||AtlasCare.busy())return;
        long now=System.currentTimeMillis();
        if(choice!=action||!v.target().equals(confirmed)||now>=deadline){
            choice=action;confirmed=v.target();deadline=now+5000;
        }else{
            choice=null;
            AtlasControls.submit("care "+peer+" "+(place?"T":"P")+" "+action.name(),shownId);
        }
        rebuildWidgets();
    }
    private Button button(int x,int y,int w,String label,boolean enabled,Runnable click){
        var b=Button.builder(Component.literal(label),e->click.run()).bounds(left+x,top+y,w,19).build();
        b.active=enabled;addRenderableWidget(b);return b;
    }
    private static String cost(Action action){
        return switch(action){
            case WRAP->"纸";case GROW->"骨粉";case PATCH,STEEL,MECH->"铁锭";case GOLDGIFT->"金锭";
            default->action.title.replace("喂","");
        };
    }
    private void option(int col,int row,Action a,View v){
        boolean paid=!a.item.isEmpty();
        boolean have=!paid||!AtlasCare.stack(minecraft.player,a).isEmpty();
        boolean allowed=v!=null&&v.has(a);
        int id=v==null?0:v.target().id();
        String label=choice==a?"确认"+a.title:a.title+(paid?" ×1":"");
        var b=button(12+col*101,91+row*23,98,label,allowed&&have&&!AtlasCare.busy(),()->choose(a,id));
        String why=!allowed?"目标当前不适用":!have?"需要背包里有普通"+cost(a):
            paid?cost(a)+(minecraft.player.isCreative()?" · 创造模式不消耗":" ×1"):"不消耗物品";
        b.setTooltip(Tooltip.create(Component.literal(a.tip+"\n"+why)));
        b.setTooltipDelay(java.time.Duration.ofMillis(450));
    }
    @Override protected void init(){
        left=(width-324)/2;top=(height-222)/2;
        if(minecraft.player==null)return;
        if(focus==null&&peer.matches("[0-9a-f]{32}")){
            focus=place?AtlasCare.tile(minecraft.player,peer):new Focus(peer,false,actor,0,0);
            AtlasCare.focus=focus;
        }
        var v=current();
        key=state();
        button(166,7,70,"选中角色",place&&actor>0,()->select(false));
        button(241,7,71,"准星地块",!place||focus==null,()->select(true));
        if(place){
            option(0,0,PATCH,v);option(1,0,GROW,v);option(2,0,DOUSE,v);
        }else{
            boolean mech=v!=null&&v.kind().equals("mech");
            if(mech)option(0,0,MECH,v);
            else{option(0,0,GOLD,v);option(1,0,ROYAL,v);option(2,0,WRAP,v);}
            var feed=food(minecraft.player,v);
            if(feed!=null)option(0,1,feed,v);
            else button(12,114,98,"喂食",false,()->{}).setTooltip(Tooltip.create(Component.literal(
                "饱腹或食性不符时无法喂食\n可用苹果、甜浆果、胡萝卜、面包、小麦或牛排\n优先使用主手中合适的食物")));
            option(1,1,TALK,v);option(2,1,DOUSE,v);
            option(0,2,STEEL,v);option(1,2,GOLDGIFT,v);
            boolean animal=AtlasAnimals.has(actor);
            if(animal)button(214,137,98,"动物照料",true,()->AtlasAnimals.open(actor));
            else button(214,137,98,"呼叫救援",v!=null&&(v.flags()&CareWire.DOWN)!=0&&!AtlasCare.busy(),
                ()->{AtlasControls.submit("rescue",actor);onClose();});
        }
        button(12,191,82,"返回队伍",true,()->minecraft.setScreen(new AtlasControls.Panel()));
        button(248,191,64,"关闭",true,this::onClose);
    }
    @Override public void tick(){
        if(minecraft.player==null||!Atlas.active){onClose();return;}
        var v=current();
        if(choice!=null&&(System.currentTimeMillis()>=deadline||v==null||!v.target().equals(confirmed)||
            !v.has(choice)||AtlasCare.busy()||!choice.item.isEmpty()&&AtlasCare.stack(minecraft.player,choice).isEmpty()))choice=null;
        if(!state().equals(key))rebuildWidgets();
    }
    @Override public void renderBackground(GuiGraphics g,int x,int y,float partial){
        g.fill(0,0,width,height,0x75091219);
        g.fill(left,top,left+324,top+222,0xfa13232c);
        g.fill(left,top,left+324,top+2,MINT);
        g.fill(left+10,top+31,left+314,top+84,0xff1f3642);
        g.fill(left+12,top+183,left+312,top+184,0xff365260);
    }
    private void text(GuiGraphics g,String text,int x,int y,int w,int color){
        g.drawString(font,font.plainSubstrByWidth(text,w),left+x,top+y,color,false);
    }
    private static String percent(int n){return n<0?"—":n+"%";}
    @Override public void render(GuiGraphics g,int x,int y,float partial){
        super.render(g,x,y,partial);
        var v=current();
        long now=System.currentTimeMillis();
        text(g,"近身互动   /   "+(place?"地块":"角色"),12,13,150,MINT);
        if(v==null)text(g,reason(),16,51,292,AMBER);
        else{
            boolean down=(v.flags()&CareWire.DOWN)!=0;
            text(g,(down?"倒地  ":"")+v.name()+"  #"+v.target().id(),16,38,211,down?AMBER:WHITE);
            String unit=place?(v.kind().equals("plant")?"生长":"耐久"):"生命";
            text(g,unit+" "+percent(v.hp()),237,38,72,MINT);
            String status=place?"位置  X "+(v.target().x()+17)+"   Z "+(v.target().z()-8):
                "新伤 "+v.wounds()+"   流血 "+v.bleeding()+"%/天   饱腹 "+percent(v.food())+"   娱乐 "+percent(v.joy());
            text(g,status,16,54,292,v.bleeding()>0?AMBER:DIM);
            text(g,v.note(),16,70,292,DIM);
        }
        if(place){
            text(g,"对准建筑、植株或火焰所在的共享地块后再打开。",14,124,296,DIM);
            text(g,"以殖民地显示的目标为准。不会替换 MC 方块。",14,142,296,DIM);
        }
        String message=choice!=null?choice.tip:AtlasCare.busy()?"正在等待殖民地确认…":
            AtlasCare.messageAt>=opened&&now-AtlasCare.messageAt<6500?AtlasCare.message:"点选查看效果，再点一次确认。灰色按钮可查看原因。";
        text(g,message,13,166,298,choice!=null?AMBER:MINT);
        String price=choice==null?"优先使用主手物品":choice.item.isEmpty()||minecraft.player.isCreative()?"不消耗物品":"消耗 "+cost(choice)+" ×1";
        text(g,price,102,197,142,choice==null?DIM:AMBER);
    }
}
