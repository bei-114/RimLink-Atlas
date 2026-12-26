package rimlink;

import java.util.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/** Session-scoped animal observations. All jobs, handling, food and ownership stay in the colony. */
final class AtlasAnimals {
    record Animal(int id,char side,int diet,int food,int wild,int skill,int risk,int flags,int trainable,int wanted,int learned) {
        static final int TAMEABLE=1,MARKED=2,OURS=4,BUSY=8,PEN=16,NEAR=32,OTHER=64,COOLDOWN=128,LOCKED=256;
        static final List<String> actions=List.of("maintain","guard","rescue","haul");
        static final List<String> titles=List.of("维持驯服","护卫","救援","搬运");
        static final List<String> foods=List.of("果蔬","植物","树木","肉","动物制品","尸体","种子","餐食","饲料","真菌","液体");
        boolean has(int mask){return (flags&mask)!=0;}
        boolean allows(String op){
            if(!has(NEAR)||has(LOCKED))return false;
            if(side=='W'){
                if(has(BUSY|OTHER))return false;
                return op.equals("tame")?has(TAMEABLE)&&!has(MARKED):
                    op.equals("cancel")&&has(OURS)&&has(MARKED);
            }
            int i=actions.indexOf(op);
            return side=='C'&&i>=0&&(trainable&~wanted&(1<<i))!=0;
        }
        String description(){
            return switch(side){case 'W'->"野生";case 'C'->"己方驯养";case 'V'->"其他阵营";default->"不可操作";};
        }
        String menu(){
            var result=new StringJoiner("、");
            for(int i=0;i<foods.size();i++)if((diet&(1<<i))!=0)result.add(foods.get(i));
            return result.length()>0?result.toString():"无常规食物或特殊食性";
        }
        String progress(int i){
            int bit=1<<i;
            if((learned&bit)!=0)return (wanted&bit)!=0?"维持中":"已学会";
            if((wanted&bit)!=0)return "待训练";
            return (trainable&bit)!=0?"可申请":"不适用";
        }
        String condition(){
            if(side=='X')return "敌对、倒地或异常状态，仅供观察";
            if(side=='V')return "有其他归属，仅供观察";
            if(has(LOCKED))return "该目标受保护或有冲突任务";
            if(!has(NEAR))return "请靠近到 12 格内，确保两端直线可见";
            if(has(OTHER))return "已有其他标记，先在殖民地核实";
            if(side=='W'){
                if(has(BUSY))return "已有队员预订或正在处理，暂不可更改";
                if(has(MARKED))return has(OURS)?"已标记驯服，等待殖民地执行":"殖民地已有驯服标记";
                return has(TAMEABLE)?"可申请原生驯服任务":"该动物当前无法驯服";
            }
            if(has(COOLDOWN))return "刚训练过，须等待下次训练";
            return trainable!=0?"申请会包含所需的基础训练":"暂时没有可申请的训练";
        }
        static String request(String peer,String action,long now){
            return "animal,"+action+","+peer+","+now;
        }
        static int number(String value,int low,int high){
            int n=Integer.parseInt(value);
            if(n<low||n>high)throw new NumberFormatException();
            return n;
        }
        static Map<Integer,Animal> parse(String[] lines,String peer){
            if(!peer.matches("[0-9a-f]{32}"))return Map.of();
            var result=new HashMap<Integer,Animal>();
            var seen=new HashSet<Integer>();
            for(String line:lines){
                if(!line.startsWith("AN\t")||line.length()>170)continue;
                String[] t=line.split("\t",-1);
                if(t.length<4||!t[1].equals("1")||!t[2].equals(peer))continue;
                try{
                    int id=number(t[3],1,Integer.MAX_VALUE);
                    if(!seen.add(id)){result.remove(id);continue;}
                    if(t.length!=14||t[4].length()!=1||"WCVX".indexOf(t[4].charAt(0))<0||result.size()>=96)continue;
                    var animal=new Animal(id,t[4].charAt(0),number(t[5],0,2047),number(t[6],-1,100),
                        number(t[7],-1,100),number(t[8],0,999),number(t[9],-1,100),number(t[10],0,511),
                        number(t[11],0,15),number(t[12],0,15),number(t[13],0,15));
                    result.put(id,animal);
                }catch(NumberFormatException ignored){}
            }
            return Map.copyOf(result);
        }
    }
    private record Snapshot(String peer,long stamp,Map<Integer,Animal> animals){
        static final Snapshot NONE=new Snapshot("",0,Map.of());
        boolean fresh(){
            long age=System.currentTimeMillis()-stamp;
            return age>=-500&&age<2800&&!peer.isEmpty()&&peer.equals(AtlasLink.peer);
        }
    }
    private static volatile Snapshot current=Snapshot.NONE;
    private static long requested;
    private static String pending="";
    static void reset(){current=Snapshot.NONE;access=null;requested=0;pending="";}
    private static void forgetOrder(){
        if(Atlas.verb.startsWith("animal,")&&pending.equals(Atlas.order)){
            Atlas.verb=Atlas.order="-";Atlas.arg=0;
        }
        requested=0;pending="";
    }
    static void expire(ServerPlayer p){
        if(!pending.isEmpty()&&!pending.equals(Atlas.order)){pending="";return;}
        if(!pending.isEmpty()&&System.currentTimeMillis()-requested>5500){
            forgetOrder();AtlasLink.notify(p,"动物操作回执超时，请在殖民地核实");
        }
    }
    static void receive(String[] lines,ServerPlayer p){
        String peer=AtlasLink.peer;
        if(!current.peer.equals(peer)){forgetOrder();reset();}
        if(peer.isEmpty()||lines.length==0)return;
        String[] h=lines[0].split("\t",4);
        if(h.length<2||!h[0].equals("RW1")){current=Snapshot.NONE;return;}
        try{current=new Snapshot(peer,Long.parseLong(h[1]),Animal.parse(lines,peer));}
        catch(NumberFormatException invalid){current=Snapshot.NONE;}
    }
    static boolean has(int actorId){
        var snapshot=current;
        return snapshot.fresh()&&snapshot.animals.containsKey(actorId);
    }
    // Read the projected body only on the integrated server, after Encounters has
    // refreshed it. A colony observation can outlive the body over a gap in the floor.
    private record Access(int id,String peer,long stamp,String reason){}
    private static volatile int focus;
    private static volatile Access access;
    private static String blocked(ServerPlayer p,int id){
        if(!Encounters.live())return "等待连接，请确认已开启联动角色显示";
        if(p.isSpectator()||!p.isAlive()||p.serverLevel()!=p.getServer().overworld()||Math.abs(p.getY()-150)>4)
            return "请回到主世界的共享地面附近";
        var body=Encounters.bodies.get(id);
        if(body==null||body.isRemoved()||body.level()!=p.level()||!body.isAlive()||body.pawn==null||
            body.pawn.id()!=id||!body.pawn.kind().equals("animal"))
            return "等待 MC 动物出现，请靠近并检查脚下地面";
        if(p.distanceToSqr(body)>144)return "请靠近动物，保持在 12 格内";
        if(!p.hasLineOfSight(body))return "MC 视线受阻，请移到能看见动物的位置";
        if(!Atlas.order.equals("-"))return "上一条指令仍在等待确认";
        return "";
    }
    static void observe(ServerPlayer p){
        int id=focus;
        if(id>0)access=new Access(id,current.peer,System.currentTimeMillis(),blocked(p,id));
    }
    static void button(ServerPlayer p,String task,int id){
        var snapshot=current;
        var a=snapshot.animals.get(id);
        String[] parts=task.split(" ",-1);
        if(parts.length!=3||!parts[0].equals("animal")||!parts[1].equals(snapshot.peer)||a==null||
           !snapshot.fresh()||!Encounters.live())throw new IllegalStateException("动物不在当前连接中");
        if(!a.allows(parts[2])){AtlasLink.notify(p,"该操作不可用，请检查动物状态");return;}
        String reason=blocked(p,id);
        if(!reason.isEmpty()){AtlasLink.notify(p,reason);return;}
        requested=System.currentTimeMillis();
        pending=UUID.randomUUID().toString();Atlas.order=pending;Atlas.arg=id;
        Atlas.verb=Animal.request(snapshot.peer,parts[2],requested);
        AtlasLink.notify(p,"已提交动物任务，请等待殖民地确认");
    }
    static void open(int actorId){
        Minecraft.getInstance().setScreen(new AnimalScreen(actorId,current.peer));
    }
    private static final class AnimalScreen extends Screen {
        static final int MINT=0xff68e0c0,WHITE=0xffeff5f3,SOFT=0xffacc7cf,GOLD=0xffffbc74;
        final int id;
        final String peer;
        int left,top;
        long confirmUntil;
        String key="";
        AnimalScreen(int id,String peer){super(Component.literal("动物照料"));this.id=id;this.peer=peer;}
        @Override public boolean isPauseScreen(){return false;}
        Animal animal(){
            var s=current;
            return s.peer.equals(peer)&&s.fresh()?s.animals.get(id):null;
        }
        @Override public void removed(){
            if(focus==id)focus=0;
            super.removed();
        }
        String localReason(){
            var check=access;
            if(check==null||check.id()!=id||!check.peer().equals(peer)||Math.abs(System.currentTimeMillis()-check.stamp())>1500)
                return "正在核对 MC 动物位置和视线";
            return check.reason();
        }
        String identity(Animal a){
            if(a==null)return "off";
            return localReason()+"/"+a.side+"/"+a.flags+"/"+a.trainable+"/"+a.wanted+"/"+a.learned+"/"+(confirmUntil>System.currentTimeMillis());
        }
        void add(int x,int y,int w,String label,boolean enabled,Runnable run){
            var button=Button.builder(Component.literal(label),b->run.run()).bounds(left+x,top+y,w,18).build();
            button.active=enabled;addRenderableWidget(button);
        }
        void command(String action){
            long now=System.currentTimeMillis();
            if(action.equals("tame")&&confirmUntil<=now){
                confirmUntil=now+5000;rebuildWidgets();return;
            }
            confirmUntil=0;
            AtlasControls.submit("animal "+peer+" "+action,id);
            rebuildWidgets();
        }
        @Override public void tick(){
            var a=animal();
            if(a==null||!a.allows("tame")||!localReason().isEmpty())confirmUntil=0;
            if(!identity(a).equals(key))rebuildWidgets();
        }
        @Override protected void init(){
            left=(width-312)/2;top=(height-222)/2;
            if(focus!=id){access=null;focus=id;}
            var a=animal();key=identity(a);
            boolean ready=localReason().isEmpty();
            add(236,7,67,"返回",true,()->minecraft.setScreen(new AtlasControls.Panel()));
            if(a==null)return;
            if(a.side=='W'){
                add(12,152,139,confirmUntil>System.currentTimeMillis()?"确认申请驯服":"申请驯服",ready&&a.allows("tame"),()->command("tame"));
                add(157,152,142,"撤销本次驯服标记",ready&&a.allows("cancel"),()->command("cancel"));
            }else if(a.side=='C'){
                for(int i=0;i<4;i++){
                    String action=Animal.actions.get(i);
                    int bit=1<<i;
                    String label=(i>0&&(a.learned&bit)!=0&&(a.wanted&bit)==0&&(a.trainable&bit)!=0?"维持":"")+Animal.titles.get(i);
                    add(12+73*i,152,69,label,ready&&a.allows(action),()->command(action));
                }
            }
        }
        void text(GuiGraphics g,String s,int x,int y,int w,int color){
            g.drawString(font,font.plainSubstrByWidth(s,w),left+x,top+y,color,false);
        }
        static String pct(int value){return value<0?"未知":value+"%";}
        @Override public void renderBackground(GuiGraphics g,int mx,int my,float partial){
            g.fill(0,0,width,height,0x75091219);
            g.fill(left,top,left+312,top+222,0xfa13232c);
            g.fill(left,top,left+312,top+2,MINT);
            g.fill(left+9,top+31,left+303,top+103,0xff1f3642);
            g.fill(left+11,top+194,left+301,top+195,0xff365260);
        }
        @Override public void render(GuiGraphics g,int mx,int my,float partial){
            super.render(g,mx,my,partial);
            var a=animal();var f=Atlas.frame;
            String name="#"+id;
            if(f!=null)for(var actor:f.actors())if(actor.id()==id){name=actor.name()+"  #"+id;break;}
            text(g,"动物照料   /   "+name,12,12,215,MINT);
            if(a==null){text(g,"动物已离开范围或连接已过期，请重新选择",14,50,284,GOLD);return;}
            text(g,a.description()+(a.has(Animal.PEN)?"    围栏动物":"")+"    野性 "+pct(a.wild)+"    驯兽技能 "+a.skill,15,39,283,WHITE);
            text(g,"饱腹 "+pct(a.food),15,58,90,MINT);
            g.fill(left+96,top+58,left+295,top+65,0xff0c1a22);
            if(a.food>=0)g.fill(left+96,top+58,left+96+199*a.food/100,top+65,a.food<20?GOLD:MINT);
            text(g,"食性   "+a.menu(),15,81,283,SOFT);
            String local=a.side=='W'||a.side=='C'?localReason():"";
            text(g,local.isEmpty()?a.condition():local,12,112,289,local.isEmpty()&&a.has(Animal.NEAR)?WHITE:GOLD);
            if(a.side=='W'){
                text(g,"驯服失败时发狂的基础概率   "+pct(a.risk),12,134,289,GOLD);
            }else if(a.side=='C'){
                for(int i=0;i<4;i++){
                    String state=a.progress(i);
                    g.drawCenteredString(font,state,left+46+73*i,top+134,state.equals("不适用")?SOFT:MINT);
                }
            }
            String help=a.side=='W'?"驯服由殖民者执行，可能失败或激怒动物":
                a.side=='C'?"训练仍需驯兽师、合适食物和时间":"不更改动物归属，也不会发起攻击";
            text(g,help,12,179,289,SOFT);
            String notice=System.currentTimeMillis()-AtlasLink.noticeTime<5500?AtlasLink.notice:"操作同步至殖民地，需分别保存两边进度";
            text(g,notice,12,203,289,confirmUntil>System.currentTimeMillis()?GOLD:MINT);
        }
    }
}
