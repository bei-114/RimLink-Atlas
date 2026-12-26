package rimlink;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;

/** Explicit, bounded repairs for the legacy platform. The only writes outside Y=149 are
 * separately approved stone supports at Y=148 and replacement short grass at Y=150.
 * A request has to match two distinct MC -> colony -> MC observations. */
final class CenterReview {
    enum Group {
        HOLES("石基空洞","补齐有石基、无遮挡的地面空格。"),
        VOID("悬空缺口","在 Y=148 加石基，再补地面。可能封住手挖洞口。"),
        COVER("覆盖下的土","铺设联动草土，保留上方的墙、沙和树。"),
        ROCK("岩石地面","把开阔草地或泥土地面改为石头。"),
        WATER("水域地面","把开阔草地或泥土地面改成水面玻璃。"),
        CHEST("收货箱下方","换成水面玻璃，会影响下方红石导电。"),
        PLANTS("缺失植被","在 Y=150 空格补矮草，用来表示殖民地植物。"),
        REVERT("还原原版土","换回原版泥土，可能再次发生类别差异。");
        final String title,warning;
        Group(String t,String w){title=t;warning=w;}
    }
    enum Phase { IDLE, SCAN, READY, APPLY }
    record Row(Group group,int x,int z,String material){}
    record View(Phase phase,String key,int seen,int diff,List<Row> rows,String status){}
    record Entry(int index,Group group,BlockPos at,BlockState ground,BlockState top,Block replacement,
                 ChestBlockEntity chest,char target,char object,String material){
        Row row(){return new Row(group,at.getX(),at.getZ(),material);}
    }
    private static final Map<Integer,Entry> entries=new LinkedHashMap<>();
    private static String owner="",nonce="",replySeq="",data="";
    private static UUID user;
    private static long expires;
    private static WorldGrid.Bounds bounds;
    private static Group requested;
    private static Phase phase=Phase.IDLE;
    private static int checked,diff;
    static volatile View view=new View(Phase.IDLE,"",0,0,List.of(),"请在中心区域附近重新扫描");
    private static void display(String status){
        view=new View(phase,nonce,checked,diff,entries.values().stream().map(Entry::row).toList(),status);
    }
    static void reset(){
        entries.clear();phase=Phase.IDLE;requested=null;owner=nonce=replySeq=data="";
        expires=checked=diff=0;user=null;bounds=null;
        display("请在中心区域附近重新扫描");
    }
    private static boolean valid(ServerPlayer p){
        return p.isAlive()&&p.mayBuild()&&!p.isSpectator()&&p.getUUID().equals(user)
            &&p.serverLevel()==p.getServer().overworld()&&Math.abs(p.getY()-150)<=10
            &&Math.abs(p.getX()-17.5)<=24&&Math.abs(p.getZ()+7.5)<=24
            &&WorldSurface.bounds.equals(bounds)&&AtlasLink.live()&&owner.equals(AtlasLink.peer);
    }
    static void update(ServerPlayer p){
        if(phase==Phase.IDLE)return;
        if(!valid(p)||System.currentTimeMillis()>expires){reset();display("预览已过期或未连接，请回到中心并重扫");}
    }
    private static void begin(Phase next){
        phase=next;nonce=UUID.randomUUID().toString().replace("-","");replySeq=data="";
        expires=System.currentTimeMillis()+6500;
        display(next==Phase.SCAN?"正在核对中心区两端地面":"正在逐格复查本组");
    }
    static void button(ServerPlayer p,String task){
        var parts=task.split(" ");
        update(p);
        if(parts.length<2)return;
        if(parts[1].equals("scan")){
            if(phase==Phase.APPLY)return;
            reset();user=p.getUUID();owner=AtlasLink.peer;bounds=WorldSurface.bounds;
            if(!valid(p)){reset();display("请靠近中心 X 17 Z -8 并等待连接");return;}
            begin(Phase.SCAN);return;
        }
        if(phase!=Phase.READY||parts.length!=3||!nonce.equals(parts[2])||!valid(p))return;
        requested=Group.valueOf(parts[1]);
        if(entries.values().stream().noneMatch(v->v.group==requested))return;
        begin(Phase.APPLY);
    }
    static void request(StringBuilder b){
        if(phase==Phase.SCAN||phase==Phase.APPLY)b.append("BASE\t1\t").append(owner).append('\t').append(nonce).append('\n');
    }
    static void receive(String[] lines,ServerPlayer p,long stamp){
        replySeq=data="";update(p);
        if(phase!=Phase.SCAN&&phase!=Phase.APPLY||Math.abs(System.currentTimeMillis()-stamp)>1800)return;
        for(String line:lines){
            if(!line.startsWith("BASE\t"))continue;
            var t=line.split("\t",-1);
            if(!data.isEmpty()||t.length!=5||!t[1].equals("1")||!nonce.equals(t[2])||t[4].length()!=2178){
                replySeq=data="";return;
            }
            replySeq=t[3];data=t[4];
        }
    }
    private static Entry inspect(ServerPlayer p,int i,char goal,char obj){
        var level=p.serverLevel();
        var pos=Atlas.O.offset(i%33-16,-1,i/33-16);
        if(!level.hasChunkAt(pos)||!level.mayInteract(p,pos))return null;
        var anchor=level.getBlockState(pos.below());
        boolean noBase=anchor.isAir();
        if(!anchor.is(Blocks.STONE)&&!(noBase&&level.mayInteract(p,pos.below())))return null;
        var g=level.getBlockState(pos);
        var t=level.getBlockState(pos.above());
        if(g.hasBlockEntity())return null;
        Group group;
        Block block;
        String material;
        ChestBlockEntity chest=null;
        boolean plain=t.isAir()&&obj=='-'&&level.getBlockState(pos.above(2)).isAir()&&level.canSeeSky(pos.above());
        boolean dirt=g.is(Blocks.GRASS_BLOCK)||g.is(Blocks.DIRT);
        boolean known=obj=='W'&&(t.is(Blocks.COBBLESTONE)||t.is(Blocks.BRICKS))
            ||obj=='T'&&t.is(Blocks.OAK_LOG)||obj=='-'&&t.is(Blocks.SAND);
        if(noBase&&!(g.isAir()&&plain&&"gsb".indexOf(goal)>=0))return null;
        if(g.isAir()&&plain&&"gsbrwp~v".indexOf(goal)>=0){
            group=noBase?Group.VOID:Group.HOLES;
            block=switch(goal){
                case 'g'->Blocks.GRASS_BLOCK;case 's'->Blocks.SAND;case 'b'->Blocks.GRAVEL;
                case 'r'->Blocks.STONE;case 'w'->Blocks.OAK_PLANKS;case 'p'->Blocks.STONE_BRICKS;
                case '~'->Blocks.LIGHT_BLUE_STAINED_GLASS;default->Blocks.BLUE_STAINED_GLASS;};
            material=switch(goal){case 'g'->"草方块";case 's'->"沙子";case 'b'->"砂砾";case 'r'->"石头";
                case 'w'->"橡木板";case 'p'->"石砖";case '~'->"淡蓝玻璃";default->"蓝色玻璃";};
            if(noBase)material="石头+"+material;
        }else if(obj=='C'&&goal=='g'&&g.is(Blocks.GRASS_BLOCK)&&t.isAir()&&level.canSeeSky(pos.above())
                &&level.mayInteract(p,pos.above())&&Blocks.SHORT_GRASS.defaultBlockState().canSurvive(level,pos.above())){
            group=Group.PLANTS;block=Blocks.SHORT_GRASS;material="矮草";
        }else if(known&&dirt&&goal=='g'){
            group=Group.COVER;block=AtlasSoil.MEADOW.get();material="联动草土";
        }else if(g.is(AtlasSoil.MEADOW.get())&&goal=='g'&&(known||plain)){
            group=Group.REVERT;block=Blocks.DIRT;material="泥土";
        }else if(plain&&dirt&&goal=='r'){
            group=Group.ROCK;block=Blocks.STONE;material="石头";
        }else if(dirt&&obj=='-'&&(goal=='~'||goal=='v')){
            if(plain)group=Group.WATER;
            else if(t.is(Blocks.CHEST)&&level.mayInteract(p,pos.above())
                &&(chest=ChestReceiver.boundSingle(level,pos.above()))!=null)group=Group.CHEST;
            else return null;
            block=goal=='~'?Blocks.LIGHT_BLUE_STAINED_GLASS:Blocks.BLUE_STAINED_GLASS;
            material=goal=='~'?"淡蓝玻璃":"蓝色玻璃";
        }else return null;
        return new Entry(i,group,pos,g,t,block,chest,goal,obj,material);
    }
    private static boolean apply(ServerPlayer p,Entry entry){
        var l=p.serverLevel();
        boolean support=entry.group==Group.VOID;
        var box=new AABB(entry.at).expandTowards(0,1,0);
        if(!l.getEntities(null,support?box.expandTowards(0,-1,0):box).isEmpty())return false;
        ItemStack payment=ItemStack.EMPTY,stone=ItemStack.EMPTY;
        if(!p.isCreative()&&entry.group!=Group.COVER&&entry.group!=Group.REVERT){
            for(int i=0;i<36;i++){
                var stack=p.getInventory().getItem(i);
                if(!stack.getComponentsPatch().isEmpty())continue;
                if(stack.is(entry.replacement.asItem()))payment=stack;
                if(support&&stack.is(Blocks.STONE.asItem()))stone=stack;
            }
            if(payment.isEmpty()||support&&stone.isEmpty())return false;
        }
        var dest=entry.group==Group.PLANTS?entry.at.above():entry.at;
        var base=entry.at.below();
        if(support&&!l.setBlock(base,Blocks.STONE.defaultBlockState(),Block.UPDATE_CLIENTS))return false;
        boolean placed=false;
        try{
            placed=l.setBlock(dest,entry.replacement.defaultBlockState(),Block.UPDATE_CLIENTS);
            if(!placed)return false;
            if(!stone.isEmpty())stone.shrink(1);
            if(!payment.isEmpty()){payment.shrink(1);p.getInventory().setChanged();}
            return true;
        }finally{
            if(!placed&&support&&l.isEmptyBlock(dest)&&l.getBlockState(base).is(Blocks.STONE))
                l.setBlock(base,Blocks.AIR.defaultBlockState(),Block.UPDATE_CLIENTS);
        }
    }
    static void snapshot(ServerPlayer p,String seq,String before,String changes){
        if(data.length()!=2178||!seq.equals(replySeq)||!valid(p))return;
        var copy=data;data=replySeq="";
        boolean scan=phase==Phase.SCAN;
        if(!scan&&phase!=Phase.APPLY)return;
        if(scan){entries.clear();checked=diff=0;}
        int done=0,rejected=0;
        for(int i=0;i<1089;i++){
            var previous=entries.get(i);
            if(!scan&&(previous==null||previous.group!=requested))continue;
            char goal=copy.charAt(2*i),obj=copy.charAt(2*i+1);
            boolean ok=goal!='.'&&changes.charAt(i*2)=='.'&&changes.charAt(i*2+1)=='.';
            Entry sample=ok?inspect(p,i,goal,obj):null;
            if(scan){
                if(ok){checked++;if(goal!=before.charAt(i*2))diff++;}
                if(sample!=null)entries.put(i,sample);
            }else{
                entries.remove(i);
                if(previous.equals(sample)&&apply(p,previous))done++;else rejected++;
            }
        }
        phase=Phase.READY;expires=System.currentTimeMillis()+120000;
        if(scan)display("预览保留 2 分钟 · 数量按扫描时统计，修改后请重扫");
        else{
            String msg="已改 "+done+" 格 · 跳过 "+rejected+" 格 · 复查占用和材料请重扫";
            display(msg);AtlasLink.notify(p,msg);
        }
    }
}
