package rimlink;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import rimlink.CenterReview.*;

final class CenterScreen extends Screen {
    private static final int MINT=0xff72e7c6, WHITE=0xffe6f0e8, MUTED=0xffa9bdc6, GOLD=0xffffbe73;
    private int x,y,page;
    private Group chosen;
    private View state;
    private boolean live;
    static void open(){Minecraft.getInstance().setScreen(new CenterScreen());AtlasControls.submit("platform scan",0);}
    private CenterScreen(){super(Component.literal("中心地面"));}
    @Override public boolean isPauseScreen(){return false;}
    private void add(int left,int top,int w,String label,boolean on,Runnable action){
        var b=Button.builder(Component.literal(label),v->action.run()).bounds(x+left,y+top,w,18).build();
        b.active=on;addRenderableWidget(b);
    }
    private void select(Group group,int p){chosen=group;page=p;rebuildWidgets();}
    @Override public void tick(){
        if(CenterReview.view!=state||live!=AtlasLink.live())select(null,0);
    }
    private int count(Group group){return (int)state.rows().stream().filter(v->v.group()==group).count();}
    @Override protected void init(){
        x=(width-316)/2;y=(height-222)/2;state=CenterReview.view;live=AtlasLink.live();
        boolean ready=state.phase()==Phase.READY&&live;
        add(245,7,60,"返回",true,()->minecraft.setScreen(new GroundScreen()));
        if(chosen!=null){
            String key=state.key();
            Group group=chosen;
            add(11,187,76,"取消",true,()->select(null,0));
            add(92,187,33,"<",page>0,()->select(group,page-1));
            add(129,187,33,">",(page+1)*8<count(group),()->select(group,page+1));
            add(167,187,139,group==Group.CHEST?"仅换箱下地面":"确认修改本组",ready,()->{
                AtlasControls.submit("platform "+group.name()+" "+key,0);select(null,0);
            });
            return;
        }
        int i=0;
        for(Group group:Group.values()){
            int qty=count(group);
            add(11+149*(i%2),60+21*(i/2),145,group.title+"    "+qty,ready&&qty>0,()->select(group,0));i++;
        }
        add(11,187,295,"重新扫描",live&&state.phase()!=Phase.APPLY&&state.phase()!=Phase.SCAN,()->AtlasControls.submit("platform scan",0));
    }
    private void line(GuiGraphics g,int x1,int y1,String text,int color){
        g.drawString(font,font.plainSubstrByWidth(text,x1>140?140:293),x+x1,y+y1,color,false);
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float partial){
        g.fill(0,0,width,height,0x7f081219);g.fill(x,y,x+316,y+222,0xf4111d26);
        g.fill(x,y,x+316,y+2,MINT);g.fill(x+9,y+32,x+307,y+56,0xff203541);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        super.render(g,mx,my,partial);
        line(g,12,12,"ATLAS   /   中心地面    33 × 33",MINT);
        if(chosen==null){
            line(g,12,39,"已核对  "+state.seen()+" / 1089     扫描时地面差异  "+state.diff(),WHITE);
            line(g,12,148,"先选一组查看坐标与材料，再确认是否修改。",MUTED);
            line(g,12,166,state.status(),GOLD);
        }else{
            var rows=state.rows().stream().filter(r->r.group()==chosen).toList();
            line(g,12,39,chosen.title+"    共 "+rows.size()+" 格    第 "+(page+1)+" / "+((rows.size()+7)/8)+" 页",WHITE);
            for(int i=0;i<8&&page*8+i<rows.size();i++){
                var row=rows.get(page*8+i);
                line(g,12+149*(i%2),65+(i/2)*17,"("+row.x()+", "+row.z()+")   "+row.material(),MUTED);
            }
            line(g,12,137,chosen.warning,GOLD);
            String tip=switch(chosen){
                case COVER->"依赖 RC8，卸载联动模组前请先还原。";
                case REVERT->"仅还原联动草土，不撤回其他组的修改。";
                case CHEST->"仅限已绑定的关闭单箱。生存模式扣对应玻璃。";
                default->"生存模式逐格扣普通材料。确认将处理所有页。";
            };
            line(g,12,158,tip,WHITE);
        }
    }
}
