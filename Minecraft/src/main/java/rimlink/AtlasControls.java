package rimlink;

import java.util.*;
import net.minecraft.client.*;
import net.minecraft.client.gui.*;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.entity.NoopRenderer;
import net.minecraft.network.chat.Component;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.*;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.*;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod.EventBusSubscriber(modid="rimlink",value=Dist.CLIENT)
public final class AtlasControls {
    private static final KeyMapping MENU=new KeyMapping("殖民地联动面板",86,"RimLink Atlas");
    private static int chosen,placing;
    private static boolean hinted;
    @Mod.EventBusSubscriber(modid="rimlink",value=Dist.CLIENT,bus=Mod.EventBusSubscriber.Bus.MOD)
    public static final class Setup {
        @SubscribeEvent public static void colors(net.minecraftforge.client.event.RegisterColorHandlersEvent.Block e){
            e.register((s,world,pos,index)->world==null||pos==null?0x87b659:net.minecraft.client.renderer.BiomeColors.getAverageGrassColor(world,pos),AtlasSoil.MEADOW.get());
        }
        @SubscribeEvent public static void keys(RegisterKeyMappingsEvent e){e.register(MENU);}
        @SubscribeEvent public static void overlay(AddGuiOverlayLayersEvent e){
            e.getLayeredDraw().add(net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("rimlink","requests"),(g,t)->ColonyMap.guidance(g));
        }
        @SubscribeEvent public static void bodies(EntityRenderersEvent.RegisterRenderers e){
            e.registerEntityRenderer(AtlasBody.PERSON.get(),NoopRenderer::new);
            e.registerEntityRenderer(AtlasBody.SMALL.get(),NoopRenderer::new);
        }
    }
    static void submit(String task,int id){
        var mc=Minecraft.getInstance();
        var server=mc.getSingleplayerServer();
        if(server==null||mc.player==null)return;
        UUID user=mc.player.getUUID();
        String session=Atlas.session;
        server.execute(()->{
            var player=server.getPlayerList().getPlayer(user);
            if(player!=null&&player.isAlive()&&server.getPlayerCount()==1&&Atlas.active&&Objects.equals(session,Atlas.session)&&Atlas.allowed(server))
                Atlas.button(player,task,id);
        });
    }
    private static int aimed(Minecraft mc){
        if(mc.hitResult instanceof EntityHitResult e&&e.getEntity() instanceof AtlasBody)
            return Encounters.ids.getOrDefault(e.getEntity().getId(),0);
        return 0;
    }
    @SubscribeEvent public static void logout(ClientPlayerNetworkEvent.LoggingOut e){chosen=placing=0;hinted=false;}
    @SubscribeEvent public static void tick(TickEvent.ClientTickEvent e){
        if(e.phase!=TickEvent.Phase.END)return;
        var mc=Minecraft.getInstance();
        if(!Atlas.active||mc.player==null||mc.getSingleplayerServer()==null)return;
        if(!hinted&&mc.screen==null&&mc.player.isAlive()){
            hinted=true;
            mc.player.sendSystemMessage(Component.literal("§b[Atlas] §f按 "+MENU.getTranslatedKeyMessage().getString()+" 打开殖民地面板 · 右键点选角色 · 潜行右键互动或搜刮"));
        }
        while(MENU.consumeClick()){
            if(mc.screen!=null||!mc.player.isAlive())continue;
            placing=0;
            int id=aimed(mc);if(id!=0)chosen=id;
            mc.setScreen(new Panel());
        }
    }
    @SubscribeEvent public static void use(InputEvent.InteractionKeyMappingTriggered e){
        var mc=Minecraft.getInstance();
        if(!e.isUseItem()||mc.screen!=null||e.getHand()!=InteractionHand.MAIN_HAND||mc.player==null||!Atlas.active||!Encounters.live())return;
        int target=aimed(mc);
        if(placing==0&&target==0){
            boolean inHand=LootItem.is(mc.player.getMainHandItem());
            var aim=mc.player.isShiftKeyDown()?LootView.aimed(mc):null;
            if(!inHand&&aim==null)return;
            e.setCanceled(true);e.setSwingHand(false);
            mc.setScreen(aim==null?new LootScreen(0,0,true):new LootScreen(aim.body(),aim.ground(),false));
            return;
        }
        e.setCanceled(true);e.setSwingHand(false);
        if(placing!=0){
            int id=placing;placing=0;submit("point",id);
        }else{
            chosen=target;mc.setScreen(mc.player.isShiftKeyDown()?new CareScreen(target):new Panel());
        }
    }
    static final class Panel extends Screen {
        int left,top,index,amount=1;
        boolean cargo,battle,systems;
        private String state="";
        List<String> goods=new ArrayList<>(List.of("wood","food","iron"));

        Panel(){super(Component.literal("殖民地联动"));goods.addAll(Goods.ITEMS.keySet());}
        @Override public boolean isPauseScreen(){return false;}
        List<Atlas.Actor> roster(){
            var f=Atlas.frame;
            if(f==null||System.currentTimeMillis()-f.stamp()>5000)return List.of();
            return f.actors();
        }
        Atlas.Actor selected(){
            for(var a:roster())if(a.id()==chosen)return a;
            return null;
        }
        void cycle(int step){
            var all=roster();if(all.isEmpty())return;
            int i=0;for(;i<all.size();i++)if(all.get(i).id()==chosen)break;
            chosen=all.get(Math.floorMod(i+step,all.size())).id();rebuildWidgets();
        }
        void add(int x,int y,int w,String label,Runnable action,boolean enabled){
            var b=Button.builder(Component.literal(label),e->action.run()).bounds(left+x,top+y,w,19).build();
            b.active=enabled;addRenderableWidget(b);
        }
        void run(String task){submit(task,chosen);onClose();}
        private String selection(){
            var a=selected();
            var rules=Encounters.rules;
            return (a==null?(roster().isEmpty()?"offline":"select"):a.kind()+a.id())
                +"/"+rules.enabled()+"/"+rules.open()+"/"+rules.downSupported()+"/"+rules.peer()+"/"+Encounters.live()+"/"+AtlasLink.live()+AtlasClimate.summary()+AtlasRoofs.label()+AtlasRepair.ready()+AtlasAnimals.has(chosen);
        }
        void protection(int y,int bit,String group,CombatRules rules){
            boolean shield=(rules.open()&bit)==0;
            boolean supported=bit!=CombatRules.DOWN||rules.downSupported();
            String task="protect "+group+(shield?" off":" on");
            add(222,y,106,!supported?"需更新对端":shield?"关闭保护":"开启保护",()->submit(task,0),
                !shield||supported&&rules.enabled()&&!rules.peer().isEmpty()&&Encounters.live());
        }
        @Override public void tick(){
            if(!selection().equals(state))rebuildWidgets();
        }
        @Override protected void init(){
            left=(width-340)/2;top=(height-212)/2;
            var all=roster();
            if(selected()==null&&!all.isEmpty())chosen=all.get(0).id();
            state=selection();
            var actor=selected();
            boolean own=actor!=null&&Set.of("draft","colonist").contains(actor.kind());
            var rules=Encounters.rules;
            add(252,7,78,cargo||battle||systems?"返回队伍":"物资运输",()->{cargo=!cargo&&!battle&&!systems;battle=systems=false;rebuildWidgets();},true);
            if(!cargo&&!battle&&!systems){
                add(126,7,48,"搜刮",()->minecraft.setScreen(new LootScreen(0,0,false)),AtlasLink.live());
                add(179,7,67,"近身互动",()->minecraft.setScreen(new CareScreen(chosen)),AtlasLink.live());
            }
            if(systems){
                boolean live=AtlasLink.live(),ready=AtlasRepair.ready();
                add(12,46,99,AtlasClimate.weatherLabel(),()->submit("climate",0),live);
                add(120,46,99,AtlasClimate.clockLabel(),()->submit("clock",0),live);
                add(228,46,100,AtlasRoofs.label(),()->submit("roof toggle",0),live||AtlasRoofs.enabled());
                add(12,103,121,"绑定拉杆或红石灯",()->submit("power bind",0),live);
                add(138,103,90,"断开电力端",()->submit("power off",0),true);
                add(233,103,95,"地表校准",()->minecraft.setScreen(new GroundScreen()),live);
                add(12,148,151,"检查附近水面",()->submit("repair scan",0),live);
                add(169,148,159,"确认修补",()->submit("repair apply",0),live&&ready);
            }else if(battle){
                add(222,44,106,rules.enabled()?"关闭战斗":"开启战斗",()->submit(rules.enabled()?"combat off":"combat on",0),true);
                protection(84,1,"ally",rules);
                protection(116,2,"neutral",rules);
                protection(148,CombatRules.DOWN,"down",rules);
                add(12,182,110,"恢复全部保护",()->submit("protect all on",0),rules.open()!=0);
            }else if(cargo){
                add(12,182,75,"生产委托",AtlasProduction::open,AtlasLink.live());
                add(12,47,28,"<",()->{index=Math.floorMod(index-1,goods.size());rebuildWidgets();},true);
                add(300,47,28,">",()->{index=(index+1)%goods.size();rebuildWidgets();},true);
                add(12,84,70,"减半",()->{amount=Math.max(1,amount/2);rebuildWidgets();},amount>1);
                add(86,84,34,"-1",()->{amount--;rebuildWidgets();},amount>1);
                add(220,84,34,"+1",()->{amount++;rebuildWidgets();},amount<256);
                add(258,84,70,"加倍",()->{amount=Math.min(256,amount*2);rebuildWidgets();},amount<256);
                add(12,130,150,"绑定准星下的单箱",()->run("bind"),true);
                add(172,130,156,"确认扣箱并发送",()->{submit("send "+goods.get(index),amount);onClose();},true);
            }else{
                add(12,40,24,"<",()->cycle(-1),roster().size()>1);
                add(304,40,24,">",()->cycle(1),roster().size()>1);
                if(actor!=null&&AtlasAnimals.has(actor.id()))add(12,82,75,"动物照料",()->AtlasAnimals.open(actor.id()),AtlasLink.live());
                else add(12,82,75,"到我身边",()->run("move"),own);
                add(92,82,75,"指定地点",()->{
                    placing=chosen;onClose();
                    minecraft.player.displayClientMessage(Component.literal("瞄准 20 格内的地面并右键，打开面板取消"),true);
                },own);
                add(172,82,75,"跟随我",()->run("follow"),own);
                add(252,82,76,"原地驻守",()->run("guard"),own);
                add(12,105,75,"征召",()->run("draft"),own);
                add(92,105,75,"解除征召",()->run("release"),own);
                add(172,105,75,"全体集合",()->run("rally"),!roster().isEmpty());
                add(252,105,76,"返回平台",()->run("home"),true);
                add(12,135,151,rules.enabled()?"关闭跨界战斗":"开启战斗 · 真实伤害",()->run("combat"),true);
                add(169,135,77,"世界设置",()->{systems=true;rebuildWidgets();},true);
                add(252,135,76,PortraitFeed.enabled?"实时外观":"像素外观",()->run(PortraitFeed.enabled?"portraits pixel":"portraits live"),true);
                add(12,182,75,"联动地图",()->minecraft.setScreen(new ColonyMap()),true);
                if(actor!=null&&actor.kind().equals("down"))add(92,182,75,"呼叫救援",()->run("rescue"),true);
                else add(92,182,75,"生产委托",AtlasProduction::open,AtlasLink.live());
                add(169,182,77,"战斗设置",()->{battle=true;rebuildWidgets();},true);
            }
            add(252,182,76,"关闭",this::onClose,true);
        }
        @Override public void renderBackground(GuiGraphics g,int mx,int my,float partial){
            g.fill(0,0,width,height,0x68040c10);
            g.fill(left,top,left+340,top+212,0xf4111d26);
            g.fill(left,top,left+340,top+2,0xff60e0c4);
            g.fill(left+10,top+32,left+330,top+76,0xff1e323e);
            g.fill(left+12,top+176,left+328,top+177,0xff365260);
        }
        void line(GuiGraphics g,String s,int x,int y,int color){g.drawString(font,s,left+x,top+y,color,false);}
        @Override public void render(GuiGraphics g,int mx,int my,float partial){
            super.render(g,mx,my,partial);
            int mint=0xff70e8c7,white=0xfff4f1e8,muted=0xffb5cfdb;
            var map=WorldSurface.bounds;
            var snapshot=Atlas.frame;
            boolean on=snapshot!=null&&System.currentTimeMillis()-snapshot.stamp()<5000;
            var rules=Encounters.rules;
            int warn=0xffff986e;
            String title="ATLAS   /   "+(systems?"世界设置":battle?"战斗设置":cargo?"物资运输":"殖民地")+"    "+(on?map.width()+" × "+map.height()+"   已连接":"等待 RimWorld");
            line(g,systems||battle||cargo?font.plainSubstrByWidth(title,236):on?"ATLAS  /  殖民地":"等待 RimWorld",12,13,on?mint:0xffedab67);
            if(systems){
                line(g,font.plainSubstrByWidth(AtlasPower.status(),309),14,82,mint);
                line(g,font.plainSubstrByWidth(AtlasRepair.description(),309),14,132,muted);
                String tip=System.currentTimeMillis()-AtlasLink.noticeTime<5000?AtlasLink.notice:"拉杆接收供电状态，红石灯发送开关请求";
                line(g,font.plainSubstrByWidth(tip,231),13,188,white);
            }else if(battle){
                line(g,rules.enabled()?"跨界战斗已开启":"跨界战斗已关闭",17,39,rules.enabled()?warn:mint);
                line(g,"伤害会写入存档，关闭战斗会恢复保护",17,59,muted);
                line(g,"友方保护  "+rules.status(1),14,81,(rules.open()&1)==0?mint:warn);
                line(g,"殖民者、己方动物和盟友",14,95,muted);
                line(g,"中立保护  "+rules.status(2),14,113,(rules.open()&2)==0?mint:warn);
                line(g,"中立访客、非敌对野生动物",14,127,muted);
                line(g,"倒地保护  "+rules.status(CombatRules.DOWN),14,145,(rules.open()&CombatRules.DOWN)==0?mint:warn);
                line(g,"仅限玩家手动攻击，仍按阵营判断",14,159,muted);
                String message=!Encounters.live()?"等待联动连接":rules.peer().isEmpty()?"请更新对端":
                    !rules.enabled()?"请先开启战斗":rules.open()!=rules.echoed()?"等待殖民地确认":
                    rules.open()==0?"仅可攻击站立敌人":"殖民地已确认";
                line(g,message,131,188,rules.open()!=0?warn:mint);
            }else if(cargo){
                String s=goods.get(index);
                g.drawCenteredString(font,Goods.label(s)+"   /   "+s,left+170,top+50,white);
                g.drawCenteredString(font,"数量    "+amount,left+170,top+90,mint);
                line(g,"先瞄准附近关闭的单箱，然后打开面板。",14,162,muted);
            }else{
                var a=selected();
                if(a!=null){
                    String label=a.side().label+"   "+a.name()+"   "+a.race()+"   #"+a.id();
                    g.drawCenteredString(font,font.plainSubstrByWidth(label,248),left+170,top+41,white);
                    String info="生命 "+a.hp()+"%   "+a.job()+"   X "+(int)Math.floor(17.5+a.x())+"   Z "+(int)Math.floor(-7.5+a.z());
                    g.drawCenteredString(font,font.plainSubstrByWidth(info,248),left+170,top+59,muted);
                }else line(g,on?"没有可选角色":"请启动配对存档并解除暂停",48,49,muted);
                String details=a==null?null:AtlasLink.vitals.get(a.id());
                line(g,details!=null?details:"已加载 "+WorldSurface.loadedCount+" 区块   ·   已交换 "+WorldSurface.visited+"/"+WorldSurface.total+"   ·   待重试 "+WorldSurface.waiting,14,161,muted);
            }
            if(!battle&&!cargo&&!systems&&rules.open()!=0)line(g,rules.summary(),14,-11,warn);
            if(cargo)line(g,font.plainSubstrByWidth(rules.open()==0?PortraitFeed.status():rules.summary(),150),94,188,rules.open()!=0?warn:mint);
        }
    }
}
