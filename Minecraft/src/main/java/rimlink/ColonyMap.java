package rimlink;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.Level;
import rimlink.LinkWire.*;

/** Transient, north-up tactical map. It never loads or teleports to a chunk. */
final class ColonyMap extends Screen {
    static final int E=176,MINT=0xff62e4c1,GOLD=0xffffc36b,INK=0xff12212a,PALE=0xffe9f0ec,MUTED=0xffadc6d1;
    static final ResourceLocation KEY=ResourceLocation.fromNamespaceAndPath("rimlink","survey/colony");
    int left,top,x,z,zoom=1,startX,startZ,span;
    boolean centered,confirmSweep;
    Chart drawn;
    DynamicTexture texture;
    String state="";
    ColonyMap(){super(Component.literal("联动地图"));}
    @Override public boolean isPauseScreen(){return false;}
    static void guidance(GuiGraphics g){
        var mc=Minecraft.getInstance();
        var s=AtlasLink.remote;
        if(mc.screen!=null||mc.options.hideGui||mc.player==null||mc.level==null||mc.level.dimension()!=Level.OVERWORLD||
            !AtlasLink.live()||!s.valid(System.currentTimeMillis())||AtlasLink.toRim>=2)return;
        double dx=s.x()+17.5-mc.player.getX(),dz=s.z()-7.5-mc.player.getZ();
        double offset=Math.atan2(-dx,dz)-Math.toRadians(mc.player.getYRot());
        int q=Math.floorMod((int)Math.round(offset*4/Math.PI),8);
        String[] dirs={"前","右前","右","右后","后","左后","左","左前"};
        String label="环  /  "+LinkWire.TYPES[s.type()]+"   "+dirs[q]+"  "+Math.round(Math.hypot(dx,dz))+" 格   "+(AtlasLink.toRim==1?"已接收":"V 回应");
        int w=mc.font.width(label),cx=g.guiWidth()/2;
        g.fill(cx-w/2-7,7,cx+w/2+7,24,0xe01b303b);
        g.fill(cx-w/2-7,7,cx-w/2-5,24,GOLD);
        g.drawCenteredString(mc.font,label,cx,12,GOLD);
    }
    void button(int x,int y,int w,String text,Runnable run,boolean on){
        var b=Button.builder(Component.literal(text),v->run.run()).bounds(left+x,top+y,w,17).build();
        b.active=on;addRenderableWidget(b);
    }
    String current(){
        var b=AtlasLink.chart;
        long now=System.currentTimeMillis();
        return AtlasSweep.enabled+"/"+AtlasLink.peer+"/"+b.bounds()+"/"+AtlasLink.live()+"/"+b.tile(x,z)+"/"+AtlasRoofs.enabled()+AtlasRoofs.actionLabel(x,z)+"/"+
            AtlasLink.local.valid(now)+"/"+AtlasLink.remote.id()+"/"+AtlasLink.remote.valid(now);
    }
    @Override public void tick(){if(!current().equals(state))rebuildWidgets();}
    void center(int cx,int cz){
        var b=AtlasLink.chart.bounds();
        x=Math.clamp(cx,-b.centerX(),b.width()-1-b.centerX());
        z=Math.clamp(cz,b.centerZ()-b.height()+1,b.centerZ());
        centerView();
    }
    void centerView(){
        var b=AtlasLink.chart.bounds();
        span=(Math.max(b.width(),b.height())+zoom-1)/zoom;
        startX=b.width()<span?(b.width()-span)/2:Math.clamp(LinkWire.column(b,x)-span/2,0,b.width()-span);
        startZ=b.height()<span?(b.height()-span)/2:Math.clamp(LinkWire.row(b,z)-span/2,0,b.height()-span);
        drawn=null;
    }
    void here(){
        if(minecraft.player!=null)center(minecraft.player.getBlockX()-17,minecraft.player.getBlockZ()+8);
    }
    void scale(int value){zoom=value;centerView();rebuildWidgets();}
    @Override protected void init(){
        left=(width-318)/2;top=(height-228)/2;
        var chart=AtlasLink.chart;
        var bounds=chart.bounds();
        if(!centered){here();centered=true;}
        else if(!bounds.contains(x,z))center(0,0);
        else if(span!=(Math.max(bounds.width(),bounds.height())+zoom-1)/zoom)centerView();
        boolean live=AtlasLink.live();
        long now=System.currentTimeMillis();
        String prefix="link "+AtlasLink.peer+" ";
        int pickedX=x,pickedZ=z;
        state=current();
        boolean sweep=AtlasSweep.enabled;
        button(108,3,76,sweep?"停止巡回":confirmSweep?"确认加载":"全图巡回",()->{
            if(!sweep&&!confirmSweep){confirmSweep=true;rebuildWidgets();return;}
            confirmSweep=false;AtlasControls.submit(prefix+"sweep "+(sweep?"off":"on"),0);rebuildWidgets();
        },live);
        button(8,202,50,"我在这",()->{here();rebuildWidgets();},true);
        button(61,202,31,"-",()->scale(zoom/2),zoom>1);
        button(95,202,31,"+",()->scale(zoom*2),zoom<8);
        button(129,202,55,"返回",()->minecraft.setScreen(new AtlasControls.Panel()),true);
        for(int i=1;i<=4;i++){
            String task=prefix+"mark "+x+" "+z+" "+i;
            button(192+(i-1)%2*60,37+(i-1)/2*19,57,LinkWire.TYPES[i],()->AtlasControls.submit(task,0),live);
        }
        char tile=chart.tile(x,z);
        String work=switch(tile){case 'T'->"标记砍伐";case 'C'->"标记采收";case 'N'->"标记采矿";default->"点选树木、作物或矿岩";};
        boolean roofs=AtlasRoofs.enabled();
        if(roofs)button(252,77,57,AtlasRoofs.actionLabel(x,z),()->AtlasControls.submit("roof mark "+pickedX+" "+pickedZ,0),live&&AtlasRoofs.canMark(x,z));
        button(192,77,roofs?57:117,roofs&&"TCN".indexOf(tile)<0?"作业":work,()->AtlasControls.submit(prefix+"work "+pickedX+" "+pickedZ+" "+tile,0),
               live&&"TCN".indexOf(tile)>=0&&LinkWire.stride(bounds)==1);
        button(192,126,57,"建筑蓝图",()->AtlasPlans.open(pickedX,pickedZ),live);
        button(252,126,57,"撤回标记",()->AtlasControls.submit(prefix+"clear",0),live&&AtlasLink.local.valid(now));
        var request=AtlasLink.remote;boolean present=live&&request.valid(now);
        button(192,179,117,"定位殖民地请求",()->{center(request.x(),request.z());rebuildWidgets();},present);
        button(192,202,57,"接收",()->AtlasControls.submit(prefix+"accept "+request.id(),0),present);
        button(252,202,57,"拒绝",()->AtlasControls.submit(prefix+"decline "+request.id(),0),present);
    }
    boolean onMap(double mx,double my){return mx>=left+8&&my>=top+22&&mx<left+8+E&&my<top+22+E;}
    int col(double mx){return startX+(int)((mx-left-8)*span/E);}
    int row(double my){return startZ+(int)((my-top-22)*span/E);}
    boolean pick(double mx,double my){
        var b=AtlasLink.chart.bounds();
        int ax=LinkWire.dx(b,col(mx)),az=LinkWire.dz(b,row(my));
        if(!b.contains(ax,az))return false;
        x=ax;z=az;return true;
    }
    @Override public boolean mouseClicked(double mx,double my,int key){
        if((key==0||key==1)&&onMap(mx,my)){
            if(pick(mx,my)){
                rebuildWidgets();
                if(key==1&&AtlasLink.live())AtlasControls.submit("link "+AtlasLink.peer+" rescan "+x+" "+z,0);
            }
            return true;
        }
        return super.mouseClicked(mx,my,key);
    }
    @Override public boolean mouseScrolled(double mx,double my,double sx,double sy){
        if(onMap(mx,my)&&sy!=0&&pick(mx,my)){
            scale(sy>0?Math.min(8,zoom*2):Math.max(1,zoom/2));return true;
        }
        return super.mouseScrolled(mx,my,sx,sy);
    }
    void drawChart(Chart value){
        if(drawn==value)return;
        if(texture==null){
            texture=new DynamicTexture(E,E,true);
            minecraft.getTextureManager().register(KEY,texture);
        }
        var im=texture.getPixels();var b=value.bounds();
        for(int j=0;j<E;j++)for(int i=0;i<E;i++){
            int u=LinkWire.dx(b,startX+i*span/E),v=LinkWire.dz(b,startZ+j*span/E);
            int rgb=b.contains(u,v)?LinkWire.color(value.tile(u,v)):0x0d1920;
            im.setPixelRGBA(i,j,0xff000000|(rgb&255)<<16|(rgb&0xff00)|(rgb>>16));
        }
        texture.upload();texture.setFilter(false,false);drawn=value;
    }
    @Override public void removed(){
        if(texture!=null){minecraft.getTextureManager().release(KEY);texture=null;drawn=null;}
        super.removed();
    }
    void dot(GuiGraphics g,WorldGrid.Bounds b,double x,double z,int color,int size){
        int cx=left+8+(int)Math.floor((x+b.centerX()+.5-startX)*E/span);
        int cy=top+22+(int)Math.floor((z-b.centerZ()+b.height()-.5-startZ)*E/span);
        if(cx<left+8||cx>=left+8+E||cy<top+22||cy>=top+22+E)return;
        if(size<0){
            g.fill(cx-5,cy,cx+6,cy+1,color);g.fill(cx,cy-5,cx+1,cy+6,color);return;
        }
        g.fill(cx-size-1,cy-size-1,cx+size+2,cy+size+2,INK);
        g.fill(cx-size,cy-size,cx+size+1,cy+size+1,color);
    }
    void label(GuiGraphics g,String value,int x,int y,int w,int color){
        g.drawString(font,font.plainSubstrByWidth(value,w),left+x,top+y,color,false);
    }
    @Override public void renderBackground(GuiGraphics g,int mx,int my,float partial){
        g.fill(0,0,width,height,0x7a081217);g.fill(left,top,left+318,top+228,0xfa13232d);
        g.fill(left,top,left+318,top+2,MINT);
        g.fill(left+190,top+97,left+311,top+124,0xff203942);
        g.fill(left+190,top+147,left+311,top+176,0xff29383f);
    }
    @Override public void render(GuiGraphics g,int mx,int my,float partial){
        super.render(g,mx,my,partial);
        Chart chart=AtlasLink.chart;var b=chart.bounds();long now=System.currentTimeMillis();
        drawChart(chart);
        g.blit(KEY,left+8,top+22,0,0,E,E,E,E);
        boolean live=AtlasLink.live();
        var backlog=WorldSurface.backlog;
        if(live)for(var tile:backlog.keySet()){
            int dx=tile.x()*16+8-WorldGrid.CX,dz=tile.z()*16+8-WorldGrid.CZ;
            dot(g,b,Math.clamp(dx,-b.centerX(),b.width()-1-b.centerX()),
                Math.clamp(dz,b.centerZ()-b.height()+1,b.centerZ()),0xffff875f,1);
        }
        var f=Atlas.frame;
        if(live&&f!=null)for(var a:f.actors()){
            int color=switch(a.side()){case HOSTILE->0xffff695a;case FRIEND->0xffe6f5fc;case LOCKED,DOWN_HOSTILE,DOWN_FRIEND,DOWN_NEUTRAL->0xffef8ebb;default->0xffbbc8b0;};
            dot(g,b,a.x(),a.z(),color,a.look().person()?1:0);
        }
        if(minecraft.player!=null)dot(g,b,minecraft.player.getX()-17.5,minecraft.player.getZ()+7.5,MINT,2);
        var sent=AtlasLink.local;var request=AtlasLink.remote;
        boolean local=live&&sent.valid(now),remote=live&&request.valid(now);
        if(local)dot(g,b,sent.x(),sent.z(),0xff74cdff,2);
        if(remote)dot(g,b,request.x(),request.z(),GOLD,2);
        dot(g,b,x,z,0xffffffff,-1);
        String progress=chart.seen()*100/chart.pixels().length+"%";
        String title=live?"北 ↑  "+zoom+"×   扫描 "+progress:"等待殖民地连接";
        label(g,title,9,8,97,live?MINT:GOLD);
        label(g,"发送标记   /   "+(x+17)+", "+(z-8),192,8,119,PALE);
        Integer waiting=live&&!WorldGrid.core(x,z)?backlog.get(WorldGrid.tileAt(x,z)):null;
        String hint=waiting!=null?(waiting>0?"环端待处理 "+waiting+" 格":"本区块待重试"):
            AtlasSweep.enabled?"巡回 "+AtlasSweep.held+"   已查 "+WorldSurface.visited+"/"+WorldSurface.total:
            LinkWire.stride(b)>1?"大地图仅供标记":"右键优先同步区块";
        label(g,hint,192,23,119,waiting!=null?GOLD:MUTED);
        label(g,local?"我  "+sent.label():"我  /  暂无标记",194,101,114,MINT);
        label(g,local?LinkWire.REPLIES[AtlasLink.fromRim]:"绿色为当前位置",194,113,114,MUTED);
        label(g,remote?"环  "+request.label():"环  /  暂无请求",194,151,114,GOLD);
        label(g,remote?LinkWire.REPLIES[AtlasLink.toRim]:"橙色为请求地点",194,164,114,MUTED);
        if(confirmSweep||now-AtlasLink.noticeTime<4800){
            String line=confirmSweep?"将加载并可能生成远处区块":font.plainSubstrByWidth(AtlasLink.notice,167);
            g.fill(left+8,top+179,left+184,top+198,0xe511242d);
            label(g,line,12,184,167,GOLD);
        }
    }
}
