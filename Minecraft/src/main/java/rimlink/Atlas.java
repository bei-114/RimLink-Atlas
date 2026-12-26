package rimlink;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.minecraft.commands.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.*;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.phys.AABB;
import net.minecraftforge.event.RegisterCommandsEvent;

/** One paired local Atlas world. No remote coordinates, commands, NBT or arbitrary registry writes. */
final class Atlas {
    static String channel(MinecraftServer s){return TransferData.get(s).channel;}
    static final int R=16,N=33;
    static final BlockPos O=new BlockPos(17,150,-8);
    static final Map<Character,Block> ground=Map.of('g',Blocks.GRASS_BLOCK,'s',Blocks.SAND,'b',Blocks.GRAVEL,'r',Blocks.STONE,'p',Blocks.STONE_BRICKS,'w',Blocks.OAK_PLANKS,'d',Blocks.DIRT,'f',Blocks.FARMLAND);
    static final Map<Character,Block> things=Map.of('W',Blocks.COBBLESTONE,'D',Blocks.OAK_FENCE_GATE,'T',Blocks.OAK_LOG,'C',Blocks.WHEAT,'L',Blocks.TORCH,'-',Blocks.AIR);
    record Actor(int id,double x,double z,int direction,int hp,int mood,int skin,int hair,int coat,String kind,String name,String job,boolean armed,boolean moving,String race,RaceProfiles.Look look,CombatRules.Side side) {}
    record Frame(List<Actor> actors,long stamp,String weather,int hour,int applied,int conflicts) {}
    static volatile Frame frame;
    static volatile boolean visible=true;
    static volatile String session;
    static String order="-",verb="-",lastResult="",error="";
    static int goalX,goalZ;
    static int survey=149;
    static int arg,seq,ackSeq,applied,conflicts;
    static volatile boolean active;
    static boolean checked;
    static final Map<String,Character> aliases=new HashMap<>();
    static RaceProfiles profiles=new RaceProfiles();
    static Path dir;
    static void reset() {
        AtlasCare.reset();
        AtlasLoot.reset();
        CenterReview.reset();AtlasGround.reset();AtlasAnimals.reset();AtlasPlans.reset();AtlasProduction.reset();
        AtlasRepair.reset();AtlasRoofs.reset();AtlasPower.reset();AtlasSweep.forget();Encounters.reset();AtlasClimate.reset();AtlasLink.reset();WorldSurface.reset();PortraitFeed.stop();PortraitFeed.enabled=true;PortraitFeed.eye=null;
        survey=149;session=null;active=checked=false;frame=null;visible=true;order=verb="-";error=lastResult="";
        seq=ackSeq=applied=conflicts=arg=0;aliases.clear();dir=null;
    }
    static boolean allowed(MinecraftServer s) {
        Path p=s.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        String current=channel(s);
        if(current==null||!current.matches("rimlink-atlas-[0-9]{2}"))return false;
        if(!AtlasLaunch.enabled()||!p.endsWith(Path.of("RimLinkAtlas","saves",current))||!s.isSingleplayer())return false;
        return dir==null||dir.equals(Protocol.root().resolve("channels").resolve(current).resolve("atlas"));
    }
    static void start(MinecraftServer s) throws Exception {
        if(!allowed(s)) throw new IllegalArgumentException("请先打开联动助手，再进入 RimLinkAtlas 中频道相同的单人世界");
        AtlasSweep.stop();reset();checked=true;
        dir=Protocol.root().resolve("channels").resolve(channel(s)).resolve("atlas");
        Files.createDirectories(dir);
        Path config=Protocol.root().getParent().resolve("atlas-blocks.tsv");
        if(Files.isRegularFile(config)) for(String line:Files.readAllLines(config)) {
            if(line.isBlank()||line.startsWith("#"))continue;
            String[] t=line.split("\t");
            if(t.length!=2 || !t[0].matches("[a-z0-9_./-]+:[a-z0-9_./-]+") || !t[1].matches("[gsbrpwdf~WDTCL]")) throw new IllegalArgumentException("Invalid atlas-blocks.tsv");
            aliases.put(t[0],t[1].charAt(0));
        }
        profiles=RaceProfiles.load(Protocol.root().getParent().resolve("atlas-races.tsv"));
        session=UUID.randomUUID().toString();active=true;
    }
    static void commands(RegisterCommandsEvent e) {
        e.getDispatcher().register(Commands.literal("rimlink").requires(c->c.hasPermission(2))
            .then(Commands.literal("atlas").executes(c->command(c.getSource(),"status"))
                .then(Commands.argument("action",StringArgumentType.greedyString()).executes(c->command(c.getSource(),StringArgumentType.getString(c,"action"))))));
    }
    static void button(ServerPlayer p,String task,int id){
        var src=p.createCommandSourceStack();
        try{
            var l=p.serverLevel();
            if(l!=p.getServer().overworld())throw new IllegalArgumentException("请先回到主世界");
            if(task.startsWith("platform ")){CenterReview.button(p,task);return;}
            if(task.startsWith("ground ")){AtlasGround.button(p,task);return;}
            if(task.startsWith("animal ")){AtlasAnimals.button(p,task,id);return;}
            if(task.startsWith("loot ")){AtlasLoot.use(p,task,id);return;}
            if(task.startsWith("care ")){AtlasCare.use(p,task,id);return;}
            if(task.startsWith("plan ")){AtlasPlans.button(p,task);return;}
            if(task.startsWith("repair ")){AtlasRepair.button(p,task);return;}
            if(task.startsWith("roof ")){AtlasRoofs.button(p,task);return;}
            if(task.startsWith("power ")){AtlasPower.button(p,task);return;}
            if(task.startsWith("link ")){AtlasLink.button(p,task);return;}
            if(task.equals("home")){
                for(int d=0;d<8;d++)for(int x=-d;x<=d;x++)for(int z=-d;z<=d;z++){
                    BlockPos at=new BlockPos(17+x,150,5+z);
                    if(at.getZ()>8||!l.getBlockState(at.below()).isCollisionShapeFullBlock(l,at.below())
                        ||!l.isEmptyBlock(at)||!l.isEmptyBlock(at.above())||!l.getEntities(null,new AABB(at).expandTowards(0,1,0)).isEmpty())continue;
                    p.teleportTo(at.getX()+.5,150,at.getZ()+.5);p.fallDistance=0;return;
                }
                throw new IllegalArgumentException("平台未加载或没有安全的空地");
            }
            if(task.equals("bind")){p.sendSystemMessage(Component.literal(ChestReceiver.bind(src)));return;}
            if(task.startsWith("send ")){
                var req=ChestTransfer.send(src,ChestTransfer.target(src),task.substring(5),id,s->System.out.println("[Atlas] "+s));
                p.sendSystemMessage(Component.literal("已扣箱发货，等待回执 "+req.id()));return;
            }
            if(task.equals("point")){
                var hit=p.pick(20,1,false);
                if(!(hit instanceof net.minecraft.world.phys.BlockHitResult block)||hit.getType()!=net.minecraft.world.phys.HitResult.Type.BLOCK
                   ||block.getBlockPos().getY()!=149||block.getDirection()!=net.minecraft.core.Direction.UP||!order.equals("-"))
                    throw new IllegalArgumentException("请选择 20 格内无遮挡的联动地面，或等上一条指令完成");
                goalX=block.getBlockPos().getX()-17;goalZ=block.getBlockPos().getZ()+8;
            }
            if(Set.of("move","point","draft","guard","release","follow","rescue").contains(task))task+=" "+id;
            command(src,task);
        }catch(Exception ex){p.sendSystemMessage(Component.literal("[Atlas] "+ex.getMessage()));}
    }
    static int command(CommandSourceStack src,String cmd) {
        try {
            var p=src.getPlayerOrException(); var s=src.getServer();
            if(!allowed(s))throw new IllegalArgumentException("Outside the isolated Atlas pair");
            String[] input=cmd.trim().split(" +");
            String action=input[0];
            switch(action) {
                case "start" -> start(s);
                case "stop" -> {AtlasSweep.stop();reset();checked=true;}
                case "view" -> {visible=!visible;if(!visible)PortraitFeed.stop();}
                case "portraits" -> {
                    if(input.length>2 || (input.length==2&&!Set.of("live","pixel").contains(input[1])))throw new IllegalArgumentException("portraits [live|pixel]");
                    if(input.length==2)PortraitFeed.enabled=input[1].equals("live");
                    if(!PortraitFeed.enabled)PortraitFeed.stop();
                }
                case "survey" -> {
                    int layer=input.length==2?Integer.parseInt(input[1]):149;
                    if(layer < -64 || layer>316)throw new IllegalArgumentException("Height -64..316");
                    survey=layer;
                    p.sendSystemMessage(Component.literal("RimWorld preview Y="+survey+". Physical sync remains at 149/150."));
                }
                case "help" -> p.sendSystemMessage(Component.literal("list | races | goods | rally | move/follow/guard/draft/release/rescue/attack <id or look> | combat [on|off] | protect [ally|neutral|down|all on|off] | portraits [live|pixel] | view | survey [y] | climate [off|mc|rim] | clock [off|rim] | start | stop"));
                case "combat" -> {
                    if(input.length>2||input.length==2&&!Set.of("on","off").contains(input[1]))throw new IllegalArgumentException("combat [on|off]");
                    boolean on=input.length==1?!Encounters.rules.enabled():input[1].equals("on");
                    Encounters.configure(Encounters.rules.combat(on));
                    p.sendSystemMessage(Component.literal(on?"跨界战斗已开启，伤害会保存在双方存档中":"跨界战斗已关闭，三项保护均已恢复"));
                    return 1;
                }
                case "protect" -> {
                    if(input.length==3)Encounters.configure(Encounters.rules.protect(input[1],input[2]));
                    else if(input.length!=1)throw new IllegalArgumentException("protect [ally|neutral|down|all on|off]");
                    p.sendSystemMessage(Component.literal("[Atlas] "+Encounters.rules.summary()+(Encounters.rules.open()!=0?"  ·  真实伤害":"")));
                    return 1;
                }
                case "climate","clock" -> AtlasClimate.command(input);
                case "status","list","races" -> {}
                case "goods" -> p.sendSystemMessage(Component.literal("wood, iron, food + "+Goods.ITEMS));
                case "move","point","rally","draft","release","follow","attack","guard","rescue" -> {
                    if(!active || frame==null || System.currentTimeMillis()-frame.stamp()>5000)throw new IllegalStateException("Colony offline or paused");
                    if(!order.equals("-"))throw new IllegalStateException("Previous order still pending");
                    if(p.level()!=s.overworld() || !WorldSurface.bounds.contains(p.getX()-17.5,p.getZ()+7.5))throw new IllegalArgumentException("Stand in the linked area");
                    int id=input.length==2?("look".equals(input[1])?aim(p):Integer.parseInt(input[1])):0;
                    if(!action.equals("rally") && id<=0)throw new IllegalArgumentException("Supply the actor number shown with /rimlink atlas list");
                    if(action.equals("attack")){
                        var target=frame.actors.stream().filter(a->a.id()==id).findFirst().orElseThrow(()->new IllegalArgumentException("目标不在当前地图"));
                        if(!Encounters.live()||!Encounters.rules.allows(target.side()))throw new IllegalStateException(Encounters.live()?Encounters.rules.blocked(target.side()):"角色同步已暂停");
                    }
                    order=UUID.randomUUID().toString();verb=action.equals("point")?"point,"+goalX+","+goalZ:action;arg=id;
                    p.sendSystemMessage(Component.literal("Atlas > "+action+" #"+id+" queued"));return 1;
                }
                default -> throw new IllegalArgumentException("start | stop | list | view | climate | combat | protect | rally | move/follow/guard/draft/release/rescue/attack <id or look>");
            }
            p.sendSystemMessage(Component.literal("[Atlas] "+(!active?"off":frame==null || System.currentTimeMillis()-frame.stamp>5000?"waiting for RimWorld":"online "+frame.actors.size()+" actors, "+WorldSurface.bounds.width()+"x"+WorldSurface.bounds.height()+" | "+frame.weather+" "+frame.hour+"h | edits "+applied+" skipped "+conflicts)+" | combat="+Encounters.rules.enabled()+" "+Encounters.rules.summary()+" view="+visible+" portraits="+PortraitFeed.status()+" "+AtlasClimate.summary()+" mappings="+aliases.size()+" profiles="+profiles.count()+" invalid="+profiles.ignored+" "+error));
            if(action.equals("list") && frame!=null && System.currentTimeMillis()-frame.stamp<=5000)for(Actor a:frame.actors)p.sendSystemMessage(Component.literal("#"+a.id+" "+a.name+" "+a.look.description(a.race)+" "+a.job+" HP "+a.hp+" mood "+a.mood+" @ "+(int)Math.floor(17.5+a.x)+","+(int)Math.floor(-7.5+a.z)));
            if(action.equals("races") && frame!=null && System.currentTimeMillis()-frame.stamp<=5000)
                for(Actor a:frame.actors)if(a.look.person())p.sendSystemMessage(Component.literal("#"+a.id+" "+a.name+"  race="+a.race+"  xeno="+a.look.xeno()+"  "+a.look.label()+"  "+Math.round(a.look.scale()*100)+"% "+a.look.details()));
            return 1;
        } catch(Exception ex){src.sendFailure(Component.literal("Atlas: "+ex.getMessage()));return 0;}
    }
    private static int aim(ServerPlayer player) {
        var eye=player.getEyePosition();
        var hit=player.pick(20,1,false).getLocation();
        double best=eye.distanceToSqr(hit);
        int found=0;
        for(Actor a:frame.actors()) {
            if(!WorldSurface.bounds.contains(a.x,a.z))continue;
            double x=17.5+a.x,z=-7.5+a.z,y=150.02;
            var feet=BlockPos.containing(x,y,z);
            if(player.level().getBlockState(feet).isCollisionShapeFullBlock(player.level(),feet))y+=1;
            double scale=a.look.scale(),half=.48*scale;
            var box=new AABB(x-half,y,z-half,x+half,y+scale*(a.kind.equals("down")?.95:!a.look.person()?1.15:1.85+a.look.extra()),z+half);
            var intersection=box.clip(eye,hit);
            if(intersection.isEmpty())continue;
            double distance=eye.distanceToSqr(intersection.get());
            if(distance<best){best=distance;found=a.id;}
        }
        if(found<=0)throw new IllegalArgumentException("Aim at a visible unit within 20 blocks, or use its number");
        return found;
    }
    static void tick(MinecraftServer s) {
        if(s.getTickCount()%5!=0)return;
        if(s.getPlayerCount()!=1){frame=null;AtlasSweep.stop();Encounters.clear();return;}
        try {
            if(!active&&!AtlasLaunch.enabled()&&s.isSingleplayer()&&(!checked||s.getTickCount()%40==0)
                &&AtlasLaunch.tryAttach(s.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize(),channel(s)))checked=false;
            if(!checked) {checked=true;if(allowed(s))start(s);}
            if(!active || !allowed(s)) {frame=null;AtlasSweep.stop();return;}
            ServerPlayer p=s.getPlayerList().getPlayers().get(0);
            ServerLevel level=s.overworld();
            if(p.level()!=level || Math.abs(p.getX()-17.5)>1088 || Math.abs(p.getZ()+7.5)>1088) {frame=null;AtlasSweep.stop();return;}
            AtlasLink.expireWork(p);
            AtlasRoofs.expire(p);
            AtlasAnimals.expire(p);
            AtlasPlans.expire(p);
            AtlasGround.update(p);
            CenterReview.update(p);
            read(level,p);
            Encounters.update(level,p);
            AtlasCare.update(p);
            AtlasLoot.update(p);
            AtlasAnimals.observe(p);
            publish(level,p);
        } catch(java.nio.file.AccessDeniedException transientLock) {
            // NTFS can transiently reject replacement while the previous frame is read.
            // The next refresh carries the current state and outstanding order.
            error="Snapshot busy";
        } catch(Exception ex) {
            if(!error.equals(ex.toString())) {error=ex.toString();s.getPlayerList().broadcastSystemMessage(Component.literal("[Atlas] "+error),false);}
        }
    }
    static String encode(String s) {return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));}
    static String decode(String s) {
        String value=new String(Base64.getDecoder().decode(s),StandardCharsets.UTF_8).replaceAll("[\\p{Cntrl}§]","");
        return value.substring(0,Math.min(40,value.length()));
    }
    static String key(BlockState s) {return BuiltInRegistries.BLOCK.getKey(s.getBlock()).toString();}
    static char base(BlockState state) {
        Character a=aliases.get(key(state));if(a!=null && Character.isLowerCase(a))return a;
        if(state.isAir())return '_';
        if(state.is(Blocks.WATER) || (a!=null && a=='~'))return '~';
        if(state.is(BlockTags.PLANKS))return 'w';
        if(state.is(BlockTags.SAND))return 's';
        if(state.is(Blocks.GRAVEL))return 'b';
        if(state.is(AtlasSoil.RICH.get()))return 'f';
        if(state.is(AtlasSoil.MEADOW.get()))return 'g';
        if(state.is(Blocks.FARMLAND))return 'f';
        if(state.is(Blocks.GRASS_BLOCK))return 'g';
        if(state.is(BlockTags.DIRT))return 'd';
        if(state.is(Blocks.STONE_BRICKS))return 'p';
        return state.is(BlockTags.BASE_STONE_OVERWORLD) || state.is(Blocks.COBBLESTONE)?'r':'?';
    }
    static char object(BlockState s) {
        if(s.isAir())return '-';
        Character a=aliases.get(key(s)); if(a!=null&&Character.isUpperCase(a))return a;
        if(s.hasBlockEntity())return 'X';
        if(s.is(BlockTags.LOGS))return 'T';
        if(s.is(BlockTags.CROPS))return 'C';
        if(s.is(BlockTags.DOORS)||s.is(BlockTags.FENCE_GATES))return 'D';
        if(s.is(Blocks.TORCH))return 'L';
        if(s.is(Blocks.WATER))return '~';
        if(s.is(Blocks.COBBLESTONE)||s.is(BlockTags.PLANKS)||s.is(Blocks.STONE)||s.is(Blocks.STONE_BRICKS)||s.is(Blocks.BRICKS)||s.is(BlockTags.WALLS))return 'W';
        return '?';
    }
    static void publish(ServerLevel level,ServerPlayer p)throws Exception {
        StringBuilder b=new StringBuilder(4400);
        String weather=level.isThundering()?"RainyThunderstorm":level.isRaining()?"Rain":"Clear";
        b.append("MC1\t").append(System.currentTimeMillis()).append('\t').append(session).append('\t').append(++seq)
          .append('\t').append(p.getX()-17.5).append('\t').append(p.getZ()+7.5).append('\t').append(p.getYRot())
          .append('\t').append((int)(p.getHealth()*100/p.getMaxHealth())).append('\t').append(level.getDayTime()%24000)
          .append('\t').append(weather).append('\t').append(order).append('\t').append(verb).append('\t').append(arg)
          .append('\t').append(ackSeq).append('\t').append(AtlasClimate.legacy()?1:0).append('\t').append((int)p.getY())
          .append('\t').append(encode(p.getName().getString())).append('\t').append(encode(BuiltInRegistries.ITEM.getKey(p.getMainHandItem().getItem()).toString())).append('\n');
        for(int z=-R;z<=R;z++){
            for(int x=-R;x<=R;x++) {
                BlockPos q=O.offset(x,0,z);
                if(!level.hasChunkAt(q)){b.append("..0");continue;}
                b.append(base(level.getBlockState(q.below()))).append(object(level.getBlockState(q))).append(level.canSeeSky(q.above(2))?'0':'1');
            } b.append('\n');
        }
        if(survey!=149){
            b.append("S\t").append(survey).append('\t');
            for(int z=-R;z<=R;z++)for(int x=-R;x<=R;x++){
                BlockPos q=O.offset(x,survey-150,z);
                if(!level.hasChunkAt(q)){b.append("..0");continue;}
                b.append(base(level.getBlockState(q))).append(object(level.getBlockState(q.above()))).append('0');
            }
            b.append('\n');
        }
        WorldSurface.request(b,level,p);
        appendViews(b,p);
        Encounters.publish(b,level,p);
        AtlasClimate.append(b);
        ChestReceiver.appendStatus(b,level);
        AtlasLink.publish(b,p);
        AtlasCare.publish(b);
        AtlasLoot.publish(b);
        AtlasRoofs.publish(b);
        AtlasPower.publish(b,p);
        AtlasGround.request(b);
        CenterReview.request(b);
        AtlasProduction.publish(b);
        AtlasPlans.publish(b);
        Path tmp=dir.resolve("mc.next");
        Files.writeString(tmp,b);
        Files.move(tmp,dir.resolve("mc.frame"),StandardCopyOption.REPLACE_EXISTING,StandardCopyOption.ATOMIC_MOVE);
    }
    static void appendViews(StringBuilder b,ServerPlayer player){
        var f=frame;
        long now=System.currentTimeMillis();
        if(!visible||!PortraitFeed.enabled||f==null||now-f.stamp()>5000){PortraitFeed.stop();return;}
        var cam=PortraitFeed.eye;
        boolean current=cam!=null&&now-cam.at()<1000;
        double x=(current?cam.x():player.getX())-17.5,z=(current?cam.z():player.getZ())+7.5;
        var actors=new ArrayList<>(f.actors());
        actors.sort(Comparator.comparingDouble(a->Math.hypot(x-a.x(),z-a.z())));
        StringJoiner requested=new StringJoiner(",");
        Set<Integer> ids=new LinkedHashSet<>();
        for(var a:actors){
            if(!WorldSurface.bounds.contains(a.x(),a.z())||Math.hypot(x-a.x(),z-a.z())>38||!ids.add(a.id()))continue;
            requested.add(a.id()+":"+PortraitFeed.rotation(a.direction(),x-a.x(),z-a.z()));
            if(ids.size()==PortraitFeed.LIMIT)break;
        }
        if(!ids.isEmpty())b.append("V\t1\t").append(requested).append('\n');
        PortraitFeed.watch(session,ids);
    }
    static void read(ServerLevel level,ServerPlayer p)throws Exception {
        Path path=dir.resolve("rw.frame");
        if(!Files.isRegularFile(path) || Files.size(path)>393216)return;
        String[] lines=Files.readString(path).split("\n");
        String[] h=lines[0].split("\t");
        if(h.length!=8 || !h[0].equals("RW1") || !session.equals(h[2]) || Math.abs(System.currentTimeMillis()-Long.parseLong(h[1]))>5000)return;
        int version=Integer.parseInt(h[3]);
        if(version<=ackSeq)return;
        List<Actor> actors=new ArrayList<>();
        var extras=RaceProfiles.extras(lines);
        Encounters.configure(Encounters.rules.receive(lines));
        var sides=CombatRules.sides(lines);
        WorldSurface.begin();
        for(String row:lines)if(row.startsWith("W\t"))WorldSurface.bounds(row.split("\t"));
        AtlasLink.receive(lines,p);
        AtlasCare.receive(lines,Long.parseLong(h[1]));
        AtlasLoot.receive(lines,Long.parseLong(h[1]));
        AtlasRoofs.receive(lines);
        AtlasPower.receive(lines,p);
        AtlasGround.receive(lines,p,Long.parseLong(h[1]));
        CenterReview.receive(lines,p,Long.parseLong(h[1]));
        AtlasAnimals.receive(lines,p);
        AtlasPlans.receive(lines);
        AtlasProduction.receive(lines,Encounters.rules.peer());
        for(int i=1;i<lines.length;i++){
            String[] t=lines[i].split("\t");
            if(t[0].equals("B")&&t.length==2)Encounters.ack(Integer.parseInt(t[1]));
            else if(t[0].equals("F"))Encounters.strike(level,p,t);
            else if(t[0].equals("Z"))WorldSurface.reply(level,p,t);
            else if(t[0].equals("U"))WorldSurface.coreReply(level,p,t);
            else if(t[0].equals("D"))WorldSurface.doorReply(level,t);
            else if(t.length==16 && t[0].equals("P") && actors.size()<96) {
                try {
                    double x=Double.parseDouble(t[2]),z=Double.parseDouble(t[3]);
                    int id=Integer.parseInt(t[1]);
                    if(id<=0 || !(Math.abs(x)<=1024 && Math.abs(z)<=1024))continue;
                    String race=RaceProfiles.decode(t[15],96);
                    actors.add(new Actor(id,x,z,Integer.parseInt(t[4]),Integer.parseInt(t[5]),Integer.parseInt(t[6]),
                        Integer.parseInt(t[7]),Integer.parseInt(t[8]),Integer.parseInt(t[9]),t[10],decode(t[11]),decode(t[12]),
                        t[13].equals("1"),t[14].equals("1"),race,profiles.resolve(race,t[10],extras.get(id)),Encounters.rules.side(sides,id,t[10])));
                } catch(IllegalArgumentException ex) { /* Keep other pawns and terrain deltas. */ }
            } else if(t.length==5 && t[0].equals("E")) {
                int index=Integer.parseInt(t[1]);
                if(index<0||index>=N*N)continue;
                boolean floor=t[2].equals("0");
                BlockPos pos=O.offset(index%N-R,floor?-1:0,index/N-R);
                if(level.hasChunkAt(pos)&&edit(level,pos,floor,t[3].charAt(0),t[4].charAt(0)))applied++;else conflicts++;
            }
        }
        if(!order.equals("-") && h[4].equals(order)) {
            lastResult=decode(h[5]);AtlasLink.notify(p,lastResult);order=verb="-";arg=0;
        }
        frame=new Frame(List.copyOf(actors),Long.parseLong(h[1]),decode(h[6]),Integer.parseInt(h[7]),applied,conflicts);
        AtlasClimate.receive(level,lines,Long.parseLong(h[1]));
        ackSeq=version;error="";
    }
    static boolean edit(ServerLevel level,BlockPos pos,boolean floor,char expect,char desired) {
        BlockState old=level.getBlockState(pos);
        Block target=(floor?ground:things).get(desired);
        if(target==null || old.hasBlockEntity() || (floor?base(old):object(old))!=expect)return false;
        if(floor && (!ground.containsValue(old.getBlock())|| !level.getBlockState(pos.above()).isAir())) return false;
        if(!floor && !old.isAir() && !things.containsValue(old.getBlock()))return false;
        if(!floor && desired!='-' && (!level.getEntities(null,new AABB(pos)).isEmpty() || !target.defaultBlockState().canSurvive(level,pos)))return false;
        return level.setBlockAndUpdate(pos,target.defaultBlockState());
    }
}
