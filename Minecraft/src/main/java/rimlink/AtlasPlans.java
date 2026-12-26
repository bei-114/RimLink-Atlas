package rimlink;

import java.util.*;
import java.nio.charset.StandardCharsets;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;

/** Selecting a plan is read-only. Only a confirmed server-side request can create a colony blueprint. */
final class AtlasPlans {
    private static final String[] LABELS={"木墙","木门","火把","电力开关","木床","立灯","燃料炉","电炉"};
    private static final String[] DIRECTIONS={"北","东","南","西"};
    private static Query selected;
    private static volatile Report report;
    private static volatile boolean busy;
    private static volatile String siteWarning;
    private static long posted,watchUntil;

    record Query(String peer,String key,int x,int z,int kind,int turn){
        Query {
            if(!peer.matches("[0-9a-f]{32}")||!key.matches("[0-9a-f]{32}")||key.equals("0".repeat(32))||
                x< -1024||x>1024||z< -1024||z>1024||kind<0||kind>=8||turn<0||turn>3||!rotates(kind)&&turn!=0)
                throw new IllegalArgumentException("无效的蓝图选择");
        }
        static boolean rotates(int kind){return kind==4||kind==6||kind==7;}
        String fields(String sep){return String.join(sep,peer,key,""+x,""+z,""+kind,""+turn);}
        String row(){return "BP\t1\t"+fields("\t")+"\n";}
        String order(int id,long now){return "plan,"+key+","+peer+","+id+","+now+","+x+","+z+","+kind+","+turn;}
    }
    record Report(String key,String state,int id,int progress,int minX,int maxX,int minZ,int maxZ,String cost,String info,long at){
        boolean fresh(long now){return at<=now+500&&at>=now-3000;}
        boolean permits(int expected){
            return expected==0?state.equals("ready")&&id==0:expected>0&&state.equals("mine")&&id==expected;
        }
        static String decode(String v){
            if(v.length()>240)throw new IllegalArgumentException();
            String s=new String(Base64.getDecoder().decode(v),StandardCharsets.UTF_8).replaceAll("[\\p{Cntrl}§]","");
            return s.substring(0,Math.min(40,s.length()));
        }
        static Report parse(String[] rows,Query q,long stamp){
            Report result=null;
            for(var line:rows){
                if(!line.startsWith("BP\t"))continue;
                if(result!=null||line.length()>640)return null;
                var a=line.split("\t",-1);
                if(a.length!=13||!a[1].equals("1")||!q.peer.equals(a[2])||!q.key.equals(a[3]))return null;
                try{
                    int id=Integer.parseInt(a[5]),progress=Integer.parseInt(a[6]),u=Integer.parseInt(a[7]),
                        v=Integer.parseInt(a[8]),t=Integer.parseInt(a[9]),b=Integer.parseInt(a[10]);
                    if(!Set.of("ready","blocked","mine","queued","frame","built").contains(a[4])||
                        id<0||a[4].equals("mine")!=(id>0)||progress<0||progress>100||
                        u< -1||u>0||v<0||v>1||t< -1||t>0||b<0||b>1)return null;
                    if(!a[4].equals("blocked")){
                        int sx=q.kind>=6?3:1,sz=q.kind==4?2:1;
                        if(v-u+1!=(q.turn%2==0?sx:sz)||b-t+1!=(q.turn%2==0?sz:sx))return null;
                    }
                    result=new Report(q.key,a[4],id,progress,u,v,t,b,decode(a[11]),decode(a[12]),stamp);
                }catch(IllegalArgumentException invalid){return null;}
            }
            return result;
        }
    }
    static void reset(){
        selected=null;report=null;siteWarning=null;busy=false;posted=watchUntil=0;
        if(Atlas.verb.startsWith("plan,")){Atlas.order=Atlas.verb="-";Atlas.arg=0;}
    }
    static void receive(String[] lines){
        if(selected==null)return;
        if(!selected.peer.equals(AtlasLink.peer)){reset();return;}
        report=Report.parse(lines,selected,System.currentTimeMillis());
    }
    static void publish(StringBuilder b){
        if(selected!=null&&selected.peer.equals(AtlasLink.peer)&&AtlasLink.live())b.append(selected.row());
    }
    static void expire(ServerPlayer p){
        if(selected==null)return;
        long now=System.currentTimeMillis();
        if(busy&&!Atlas.verb.startsWith("plan,"))busy=false;
        if(busy&&now-posted>6000){reset();AtlasLink.notify(p,"蓝图回执超时，请在殖民地核实");return;}
        if(!busy&&now>watchUntil){reset();return;}
        var r=report;
        siteWarning=r!=null&&r.fresh(now)&&r.permits(r.id)?siteProblem(p,selected,r):null;
    }
    static void button(ServerPlayer p,String task){
        String[] a=task.split(" ");
        long now=System.currentTimeMillis();
        if(a.length==3&&a[1].equals("close")){
            if(selected!=null&&selected.key.equals(a[2])){watchUntil=0;if(!busy)reset();}
            return;
        }
        if(!AtlasLink.live()||busy)return;
        if(a.length==8&&a[1].equals("watch")){
            var q=new Query(a[2],a[3],Integer.parseInt(a[4]),Integer.parseInt(a[5]),Integer.parseInt(a[6]),Integer.parseInt(a[7]));
            if(!q.peer.equals(AtlasLink.peer)||!WorldSurface.bounds.contains(q.x,q.z))return;
            if(!q.equals(selected)){report=null;siteWarning=null;}
            selected=q;watchUntil=now+5500;return;
        }
        if(a.length!=4||!a[1].equals("confirm")||selected==null||!selected.key.equals(a[2]))return;
        int id=Integer.parseInt(a[3]);var snapshot=report;
        if(!selected.peer.equals(AtlasLink.peer)||snapshot==null||!snapshot.key.equals(selected.key)||!snapshot.fresh(now)||!snapshot.permits(id)){
            AtlasLink.notify(p,"施工状态已变化，请重新核对");return;
        }
        if(!Atlas.order.equals("-")){AtlasLink.notify(p,"请先等上一项操作完成");return;}
        String problem=siteProblem(p,selected,snapshot);
        if(problem!=null){AtlasLink.notify(p,problem);return;}
        Atlas.order=UUID.randomUUID().toString();
        Atlas.verb=selected.order(id,now);
        Atlas.arg=0;posted=now;busy=true;
        AtlasLink.notify(p,id==0?"已提交蓝图请求":"已请求撤销本次连接的蓝图");
    }
    private static String siteProblem(ServerPlayer p,Query q,Report s){
        if(!p.isAlive()||p.isSpectator()||!p.mayBuild()||Math.abs(p.getY()-150)>5)return "请在共享地表使用有建造权限的角色";
        var l=p.serverLevel();
        for(int dx=s.minX;dx<=s.maxX;dx++)for(int dz=s.minZ;dz<=s.maxZ;dz++){
            var pos=Atlas.O.offset(q.x+dx,0,q.z+dz);
            if(!WorldSurface.bounds.contains(q.x+dx,q.z+dz)||Math.hypot(pos.getX()+.5-p.getX(),pos.getZ()+.5-p.getZ())>20)
                return "请靠近目标，整块占地须在 20 格内";
            for(int cx=Math.min(p.getBlockX(),pos.getX())>>4;cx<=Math.max(p.getBlockX(),pos.getX())>>4;cx++)
                for(int cz=Math.min(p.getBlockZ(),pos.getZ())>>4;cz<=Math.max(p.getBlockZ(),pos.getZ())>>4;cz++)
                    if(l.getChunkSource().getChunkNow(cx,cz)==null)return "请等附近区块加载完成";
            if(!l.getWorldBorder().isWithinBounds(pos)||!l.mayInteract(p,pos))return "该位置受保护";
            if(s.id==0&&(!l.isEmptyBlock(pos)||!l.getBlockState(pos.below()).isCollisionShapeFullBlock(l,pos.below())))return "MC 占地须为空且地面完整";
            var hit=l.clip(new ClipContext(p.getEyePosition(),Vec3.atCenterOf(pos),ClipContext.Block.COLLIDER,ClipContext.Fluid.NONE,p));
            if(hit.getType()!=HitResult.Type.MISS&&!hit.getBlockPos().equals(pos))return "MC 视线受阻";
        }
        return null;
    }

    static void open(int dx,int dz){
        var mc=Minecraft.getInstance();
        if(AtlasLink.live()&&WorldSurface.bounds.contains(dx,dz))mc.setScreen(new Desk(mc.screen,dx,dz));
    }
    static final class Desk extends Screen {
        static final int MINT=0xff6ce3c2,TEXT=0xffedf3f2,MUTED=0xffa8c0c8,GOLD=0xffffc475;
        final Screen parent;
        final int x,z;
        final String peer;
        Query choice;
        int kind,turn,left,top,confirm=-1;
        long nextWatch;
        String last="";
        Desk(Screen parent,int x,int z){
            super(Component.literal("殖民地施工"));
            this.parent=parent;this.x=x;this.z=z;peer=AtlasLink.peer;
        }
        @Override public boolean isPauseScreen(){return false;}
        @Override public void onClose(){minecraft.setScreen(parent);}
        @Override public void removed(){
            if(choice!=null)AtlasControls.submit("plan close "+choice.key,0);
            super.removed();
        }
        void watch(){
            if(choice==null||!AtlasLink.live()||!peer.equals(AtlasLink.peer))return;
            AtlasControls.submit("plan watch "+choice.fields(" "),0);nextWatch=System.currentTimeMillis()+1800;
        }
        void choose(int value,int angle){
            kind=value;turn=angle;confirm=-1;
            choice=new Query(peer,UUID.randomUUID().toString().replace("-",""),x,z,kind,turn);
            watch();
        }
        Report snapshot(){
            var r=report;
            return r!=null&&r.key.equals(choice.key)&&r.fresh(System.currentTimeMillis())&&peer.equals(AtlasLink.peer)&&AtlasLink.live()?r:null;
        }
        String state(){
            var r=snapshot();
            return kind+" "+turn+" "+confirm+" "+busy+" "+siteWarning+" "+(r==null?"offline":r.state+" "+r.id);
        }
        @Override public void tick(){
            if(!peer.equals(AtlasLink.peer)){onClose();return;}
            if(System.currentTimeMillis()>=nextWatch)watch();
            var r=snapshot();
            if(confirm!=-1&&(r==null||!r.permits(confirm)||busy||siteWarning!=null))confirm=-1;
            if(!last.equals(state()))rebuildWidgets();
        }
        void add(int x,int y,int w,String label,boolean active,Runnable run){
            var b=Button.builder(Component.literal(label),e->run.run()).bounds(left+x,top+y,w,18).build();
            b.active=active;addRenderableWidget(b);
        }
        @Override protected void init(){
            left=(width-316)/2;top=(height-222)/2;
            if(choice==null)choose(0,0);
            last=state();
            for(int i=0;i<LABELS.length;i++){
                int value=i;
                add(10+i%4*75,28+i/4*21,71,LABELS[i],!busy&&value!=kind,()->{choose(value,0);rebuildWidgets();});
            }
            add(213,75,93,"旋转 · "+DIRECTIONS[turn],!busy&&Query.rotates(kind),()->{choose(kind,(turn+1)%4);rebuildWidgets();});
            var r=snapshot();
            boolean can=r!=null&&r.permits(r.id)&&!busy&&siteWarning==null;
            boolean cancel=can&&r.id>0;
            String action=busy?"等待殖民地确认":!can?"当前无法操作":cancel?(confirm<0?"撤销我的蓝图":"确认撤销蓝图"):(confirm<0?"申请放置蓝图":"确认放置蓝图");
            add(10,194,191,action,can,()->{
                var view=snapshot();
                if(view==null||!view.permits(r.id))return;
                if(confirm==r.id){
                    AtlasControls.submit("plan confirm "+choice.key+" "+confirm,0);
                    confirm=-1;
                }else confirm=r.id;
                rebuildWidgets();
            });
            add(207,194,99,"返回地图",true,this::onClose);
        }
        void text(GuiGraphics g,int x,int y,int width,String value,int color){
            g.drawString(font,font.plainSubstrByWidth(value,width),left+x,top+y,color,false);
        }
        @Override public void renderBackground(GuiGraphics g,int mx,int my,float delta){
            g.fill(0,0,width,height,0x80081218);
            g.fill(left,top,left+316,top+222,0xfa12232e);
            g.fill(left,top,left+316,top+2,MINT);
            g.fill(left+10,top+98,left+306,top+155,0xff203743);
        }
        @Override public void render(GuiGraphics g,int mx,int my,float delta){
            super.render(g,mx,my,delta);
            var r=snapshot();
            text(g,11,11,293,"ATLAS    /    殖民地施工        X "+(x+17)+"    Z "+(z-8),MINT);
            text(g,11,80,200,"选中    "+LABELS[kind]+"    /    "+(Query.rotates(kind)?"朝"+DIRECTIONS[turn]:"固定朝向"),TEXT);
            String warning=siteWarning;
            text(g,17,106,228,r==null?"正在查询殖民地…":warning!=null?warning:r.info,warning!=null||r!=null&&r.state.equals("blocked")?GOLD:TEXT);
            text(g,17,123,228,r==null?"等待材料清单":"预计用料   "+r.cost,MUTED);
            text(g,17,139,228,r!=null&&r.state.equals("frame")?"施工进度   "+r.progress+"%":"由殖民者备料施工，按实际消耗结算",MINT);
            if(r!=null){
                for(int v=-1;v<=1;v++)for(int u=-1;u<=1;u++){
                    int px=left+271+u*15,py=top+120+v*15;
                    boolean used=u>=r.minX&&u<=r.maxX&&v>=r.minZ&&v<=r.maxZ;
                    g.fill(px,py,px+13,py+13,used?(u==0&&v==0?GOLD:MINT):0xff142732);
                }
            }
            text(g,11,162,296,"北朝上，橙色格为落点。只能撤销本次连接中未开工的蓝图。",MUTED);
            boolean latest=System.currentTimeMillis()-AtlasLink.noticeTime<4800;
            text(g,11,178,296,latest?AtlasLink.notice:confirm<0?"目标须可见、占地无物体，距离不超过 20 格":"再次点击确认，殖民者可能立即接手。",latest||confirm>=0?GOLD:TEXT);
        }
    }
}
