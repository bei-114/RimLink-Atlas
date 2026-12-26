package rimlink;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

final class ProductionScreen extends Screen {
    private static final int MINT=0xff73e7bf,WHITE=0xffedf4ef,MUTED=0xffb3ccd1,GOLD=0xffffbd69;
    private static final int ROWS=4;
    private int left,top,page,index,count=1;
    private boolean queue;
    private String confirmation="",grant="";
    private AtlasProduction.Board drawn;
    private boolean wasPending;
    private String hint="";
    static void open(){Minecraft.getInstance().setScreen(new ProductionScreen());}
    private ProductionScreen(){super(Component.literal("生产委托"));}
    @Override public boolean isPauseScreen(){return false;}
    private AtlasProduction.Board live(){
        var b=AtlasProduction.board;
        return b!=null&&Atlas.active&&System.currentTimeMillis()-b.readAt()<=5000?b:null;
    }
    private void submit(String lease,int slot,int amount){
        var server=minecraft.getSingleplayerServer();
        if(server==null||minecraft.player==null){hint="请在联动单人世界操作";return;}
        UUID user=minecraft.player.getUUID();
        String session=Atlas.session;
        server.execute(()->{
            var p=server.getPlayerList().getPlayer(user);
            if(p==null||!p.isAlive()||p.level()!=server.overworld()||server.getPlayerCount()!=1||!Atlas.active||
               !Objects.equals(session,Atlas.session)||!Atlas.allowed(server)){
                AtlasProduction.notice="玩家或世界已切换，请返回联动单人世界";return;
            }
            AtlasProduction.submit(lease,slot,amount);
        });
    }
    void add(int x,int y,int w,String text,Runnable run,boolean enabled){
        var button=Button.builder(Component.literal(text),v->run.run()).bounds(left+x,top+y,w,17).build();
        button.active=enabled;addRenderableWidget(button);
    }
    void update(){confirmation="";hint="";rebuildWidgets();}
    void flip(int n){page=n;index=n*ROWS;count=1;update();}
    void send(String key,int slot,int amount){
        if(!key.equals(confirmation)){confirmation=key;rebuildWidgets();return;}
        confirmation="";hint="请求已提交，等待确认";
        submit(grant,slot,amount);rebuildWidgets();
    }
    @Override public void tick(){
        var n=live();
        if(n!=drawn&&(n==null||drawn==null||!n.grant().equals(drawn.grant())||n.ack()!=drawn.ack()||
           !n.result().equals(drawn.result())||!n.recipes().equals(drawn.recipes())||
           !n.bills().equals(drawn.bills())||n.remaining()!=drawn.remaining()||n.powered()!=drawn.powered())||
           wasPending!=(AtlasProduction.pending!=null)){
            if(n!=null&&drawn!=null&&n.grant().equals(drawn.grant())&&n.ack()==drawn.ack()&&wasPending==(AtlasProduction.pending!=null)){
                rebuildWidgets();
            }else update();
        }
    }
    @Override protected void init(){
        left=(width-318)/2;top=(height-228)/2;
        drawn=live();wasPending=AtlasProduction.pending!=null;
        add(243,7,66,"返回",()->minecraft.setScreen(new AtlasControls.Panel()),true);
        if(drawn==null||drawn.grant().equals("-")){grant="";return;}
        if(!grant.equals(drawn.grant())){
            page=index=0;count=1;confirmation="";queue=false;grant=drawn.grant();
        }
        var b=drawn;
        int length=queue?b.bills().size():b.recipes().size();
        int pages=Math.max(1,(length+ROWS-1)/ROWS);
        if(index>=length){index=Math.max(0,length-1);page=index/ROWS;confirmation="";}
        add(9,47,83,"配方  "+b.recipes().size(),()->{queue=false;flip(0);},queue);
        add(95,47,83,"队列  "+b.bills().size(),()->{queue=true;flip(0);},!queue);
        add(202,47,29,"<",()->flip(page-1),page>0);
        add(280,47,29,">",()->flip(page+1),page+1<pages);
        for(int i=0;i<ROWS&&page*ROWS+i<length;i++){
            int n=page*ROWS+i;
            String title;
            if(queue){
                var bill=b.bills().get(n);
                String state=switch(bill.state()){case "paused"->"已暂停";case "busy"->"制作中";case "done"->"完成";default->"待办";};
                title=(bill.id()==0?"殖民地":"本次")+" · "+font.plainSubstrByWidth(bill.name(),136)+"   /   "+state+
                    (bill.left()>=0?"  余 "+bill.left()+" 次":"");
            }else{
                var recipe=b.recipes().get(n);
                title=font.plainSubstrByWidth(recipe.name(),204)+"   /   每次 "+recipe.output()+" 件";
            }
            add(9,68+i*19,300,(n==index?"◆  ":"")+title,()->{index=n;count=1;update();},true);
        }
        if(length==0)return;
        if(queue){
            var bill=b.bills().get(index);
            String key="cancel/"+grant+"/"+bill.id();
            add(172,170,137,confirmation.equals(key)?"确认撤回":"撤回本次待办",()->send(key,bill.id(),0),bill.cancelable()&&!wasPending);
        }else{
            var recipe=b.recipes().get(index);
            add(9,170,35,"-",()->{count--;update();},count>1);
            add(116,170,35,"+",()->{count++;update();},count<Math.min(AtlasProduction.MAX_COUNT,b.remaining()));
            String key="add/"+grant+"/"+recipe.slot()+"/"+count;
            add(172,170,137,confirmation.equals(key)?"确认使用殖民地材料":"追加到队尾",()->send(key,recipe.slot(),count),
                !wasPending&&count<=b.remaining());
        }
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float partial){
        g.fill(0,0,width,height,0x8006121c);
        g.fill(left,top,left+318,top+228,0xfa13232d);
        g.fill(left,top,left+318,top+2,MINT);
        g.fill(left+7,top+194,left+311,top+223,0xff203942);
    }
    void label(GuiGraphics g,String s,int x,int y,int w,int color){
        g.drawString(font,font.plainSubstrByWidth(s,w),left+x,top+y,color,false);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        super.render(g,mx,my,partial);
        var b=drawn;
        label(g,"ATLAS   /   生产委托",10,11,225,MINT);
        if(b==null||b.grant().equals("-")){
            label(g,b==null?"等待殖民地连接":"尚未授权工作台",13,50,290,GOLD);
            label(g,"在 RimWorld 打开「跨界协作」→「授权工作台」",13,78,290,WHITE);
            label(g,"选择己方炉灶等工作台，确认允许 MC 追加生产任务。",13,99,290,MUTED);
            label(g,"任务消耗殖民地的真实材料，产物留在殖民地。",13,120,290,MUTED);
            label(g,"授权最长 15 分钟，单次最多 5 轮，累计最多 24 轮。",13,141,290,MUTED);
            label(g,b==null?"请确认两端版本一致并解除暂停":b.result(),12,203,290,MINT);
            return;
        }
        label(g,b.name()+"  ("+b.x()+", "+b.z()+")",10,32,176,WHITE);
        label(g,(b.powered()?"可用":"暂不可用")+" · 余 "+b.remaining()+" 次",189,32,120,b.powered()?MINT:GOLD);
        int length=queue?b.bills().size():b.recipes().size();
        g.drawCenteredString(font,(page+1)+" / "+Math.max(1,(length+ROWS-1)/ROWS),left+255,top+51,WHITE);
        if(length==0)label(g,queue?"工作台暂无任务":"没有可用的普通配方",12,83,284,MUTED);
        else if(queue){
            var bill=b.bills().get(index);
            label(g,bill.cancelable()?"可撤回此待办，已使用的授权次数不退回":"仅可撤回本次授权下未开始的原始待办",11,151,295,MUTED);
        }else{
            var recipe=b.recipes().get(index);
            label(g,"单次材料  "+recipe.ingredients(),11,146,294,MUTED);
            label(g,"按配方共 "+(count*recipe.output())+" 件，实际产量由游戏决定",11,158,294,WHITE);
            g.drawCenteredString(font,count+" 次",left+80,top+174,WHITE);
        }
        String note=!AtlasProduction.notice.isBlank()?AtlasProduction.notice:!hint.isEmpty()?hint:b.result();
        label(g,wasPending?"等待殖民地回执":note,12,197,294,wasPending?GOLD:MINT);
        label(g,"耗材和工时由殖民地承担，产物留在工作台一侧。",12,210,294,MUTED);
    }
}
