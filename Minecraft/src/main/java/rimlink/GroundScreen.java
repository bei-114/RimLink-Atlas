package rimlink;

import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import static rimlink.AtlasGround.Phase.*;

final class GroundScreen extends Screen {
    private static final int MINT=0xff72e7c6, WHITE=0xffe6f0e8, MUTED=0xffa9bdc6, GOLD=0xffffbe73;
    private int x,y;
    private String confirm="",state="";
    GroundScreen(){super(Component.literal("地表校准"));}
    @Override public boolean isPauseScreen(){return false;}
    private void add(int left,int top,int width,String label,boolean on,Runnable action){
        var button=Button.builder(Component.literal(label),v->action.run()).bounds(x+left,y+top,width,18).build();
        button.active=on;addRenderableWidget(button);
    }
    private String state(){
        var v=AtlasGround.view;
        return v.phase()+"/"+v.key()+"/"+(v.tiles()>0)+"/"+AtlasLink.live();
    }
    private void request(String task){confirm="";AtlasControls.submit("ground "+task+" "+AtlasGround.view.key(),0);rebuildWidgets();}
    private void choose(String task){confirm=task;rebuildWidgets();}
    @Override public void tick(){
        if(!state.equals(state())){confirm="";rebuildWidgets();}
    }
    @Override protected void init(){
        x=(width-316)/2;y=(height-214)/2;state=state();
        var v=AtlasGround.view;
        boolean active=v.phase()==APPLY||v.phase()==SURVEY,live=AtlasLink.live(),review=v.phase()==REVIEW;
        add(246,7,60,"返回",true,()->minecraft.setScreen(new AtlasControls.Panel()));
        add(175,7,67,"中心地面",AtlasLink.live(),CenterScreen::open);
        if(!confirm.isEmpty()){
            add(12,182,140,"取消",true,()->choose(""));
            add(162,182,142,confirm.equals("full")?"确认加载":"确认改动",live,()->request(confirm));
            return;
        }
        add(12,65,93,"扫描已加载",live&&!active,()->request("local"));
        add(110,65,92,"巡回全图",live&&!active,()->choose("full"));
        add(207,65,97,v.phase()==SURVEY?"结束采样":"停止并清空",
            v.phase()!=IDLE&&(v.phase()!=SURVEY||v.tiles()>0),()->request(v.phase()==SURVEY?"finish":"stop"));
        add(12,182,93,"校准土壤",review&&live&&v.soil()>0,()->choose("soil"));
        add(110,182,92,"改铺水岸",review&&live&&v.water()>0,()->choose("shore"));
        add(207,182,97,"还原原版土",review&&live&&v.projected()>0,()->choose("revert"));
        if(v.phase()==SURVEY)add(208,90,96,"取消扫描",true,()->request("stop"));
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float partial){
        g.fill(0,0,width,height,0x80081219);g.fill(x,y,x+316,y+214,0xf4111d26);
        g.fill(x,y,x+316,y+2,MINT);
        g.fill(x+9,y+32,x+307,y+59,0xff203541);
    }
    private void line(GuiGraphics g,int top,String text,int color){
        g.drawString(font,font.plainSubstrByWidth(text,292),x+12,y+top,color,false);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        super.render(g,mx,my,partial);
        var v=AtlasGround.view;
        String phase=switch(v.phase()){case IDLE->"未扫描";case SURVEY->"正在采样";case REVIEW->"核对结果";case APPLY->"正在复查";};
        line(g,12,"ATLAS   /   地表校准      "+phase,MINT);
        line(g,41,"外围区块  "+v.tiles()+" / "+v.total()+"    已改 "+v.applied()+"    待查 "+v.remaining()+"    跳过 "+v.rejected(),WHITE);
        if(!confirm.isEmpty()){
            String[] msg=switch(confirm){
                case "full" -> new String[]{"允许临时加载整张殖民地地图？","可能生成远处区块，常规双向同步同时运行。","预览阶段不会执行额外校准。","确认改动时会再次巡回，离开界面仍会继续。"};
                case "soil" -> new String[]{"把 "+v.soil()+" 格原版土改为联动草土、沃土？","含易退化的耕地和受遮挡草地。保留上方建筑。","新方块依赖 RC8，卸载前需还原或恢复备份。","首格  "+v.first()};
                case "shore" -> new String[]{"将以下悬空泥土或草方块改成水面玻璃？","可能包含手动铺设的草地，每次至多两格。","每格各扣一块淡蓝或蓝色玻璃，创造模式免费。",v.shores()};
                default -> new String[]{"将 "+v.projected()+" 格联动土改为原版草方块和耕地？","只处理本次读到的联动土，不改其他方块。","有作物、实体或地表变化时可能跳过。","原版土壤会受遮挡和水源影响，再次变成泥土。"};
            };
            for(int i=0;i<msg.length;i++)line(g,76+24*i,msg[i],i==0?GOLD:WHITE);
            return;
        }
        line(g,95,"可校准土壤  "+v.soil()+"    悬空水岸  "+v.water(),MINT);
        line(g,113,"可还原联动土  "+v.projected()+(v.shores().isBlank()?"":"    水岸 "+v.shores()),WHITE);
        line(g,134,AtlasLink.live()?v.note():"等待两端连接并解除暂停",GOLD);
        line(g,154,"仅检查符合条件的格子，中心 33 × 33 保持原样",MUTED);
    }
}
