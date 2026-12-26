package rimlink;

import java.util.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import rimlink.LinkWire.*;

final class AtlasLink {
    static volatile Chart chart=Chart.blank(WorldGrid.CORE);
    static volatile Pin local=Pin.EMPTY,remote=Pin.EMPTY;
    static volatile int toRim,fromRim;
    static volatile String peer="";
    static volatile Map<Integer,String> vitals=Map.of();
    static volatile String notice="";
    static volatile long noticeTime;
    private static int stop;
    private static long workAt;
    static void reset(){
        chart=Chart.blank(WorldGrid.CORE);local=remote=Pin.EMPTY;
        peer="";toRim=fromRim=stop=0;notice="";workAt=noticeTime=0;vitals=Map.of();
    }
    static boolean live(){
        var frame=Atlas.frame;
        return frame!=null&&!peer.isEmpty()&&System.currentTimeMillis()-frame.stamp()<4900;
    }
    static void notify(ServerPlayer p,String value){
        notice=value;noticeTime=System.currentTimeMillis();
        p.sendSystemMessage(Component.literal("§b[Atlas] §f"+value));
    }
    private static String stat(String code){
        int v=Integer.parseInt(code);
        return v>=0&&v<=100?v+"%":"—";
    }
    static void receive(String[] lines,ServerPlayer p){
        long now=System.currentTimeMillis();
        var b=WorldSurface.bounds;
        String token=Encounters.rules.peer();
        if(!token.equals(peer)||!chart.bounds().equals(b)){
            if(Atlas.verb.startsWith("work,")){Atlas.verb=Atlas.order="-";Atlas.arg=0;}
            reset();chart=Chart.blank(b);
        }
        var next=Signal.read(lines,token,b,now);
        if(next==null){if(!peer.isEmpty())reset();return;}
        peer=token;
        if(next.stop()>stop){
            stop=next.stop();
            Encounters.configure(Encounters.rules.combat(false));
            notify(p,"殖民地已要求停战，三项保护已恢复");
        }
        if(!local.valid(now)){local=Pin.EMPTY;fromRim=0;}
        if(next.ack()==local.id()&&local.type()!=0&&fromRim!=next.response()){
            fromRim=next.response();
            notify(p,"殖民地回应了"+local.label()+"  ·  "+LinkWire.REPLIES[fromRim]);
        }
        if(next.pin().id()!=remote.id()){
            toRim=0;
            if(next.pin().type()>0)notify(p,"殖民地请求 "+next.pin().label()+"  ·  V → 联动地图");
        }
        remote=next.pin();
        if(toRim==1&&remote.valid(now)&&Math.abs(p.getY()-150)<=4&&p.isAlive()
            &&Math.hypot(p.getX()-17.5-remote.x(),p.getZ()+7.5-remote.z())<3){
            toRim=2;notify(p,"已抵达 "+remote.label());
        }
        var data=new HashMap<Integer,String>();
        for(String row:lines){
            if(row.startsWith("G\t"))chart=chart.append(row.split("\t",-1));
            if(!row.startsWith("T\t"))continue;
            String[] s=row.split("\t",-1);
            if(s.length!=5||data.size()>=96)continue;
            try{
                data.put(Integer.parseInt(s[1]),"食物 "+stat(s[2])+"   休息 "+stat(s[3])+"   疼痛 "+stat(s[4]));
            }catch(NumberFormatException ignored){}
        }
        vitals=Map.copyOf(data);
    }
    static String stack(ItemStack s){
        if(s.isEmpty())return "-";
        String key=BuiltInRegistries.ITEM.getKey(s.getItem()).toString();
        return key.length()>112?"-":Atlas.encode(key)+"*"+s.getCount();
    }
    static void publish(StringBuilder b,ServerPlayer p){
        if(peer.isEmpty())return;
        long now=System.currentTimeMillis();
        b.append(new Signal(peer,local.valid(now)?local:Pin.EMPTY,toRim==0?0:remote.id(),toRim,stop).encode());
        b.append("L\t1\t").append(p.getFoodData().getFoodLevel()).append('\t').append(p.getArmorValue())
         .append('\t').append(p.experienceLevel).append('\t').append(p.getInventory().selected)
         .append('\t').append(stack(p.getOffhandItem()));
        for(int i=0;i<9;i++)b.append('\t').append(stack(p.getInventory().getItem(i)));
        b.append('\n');
    }
    static void button(ServerPlayer p,String task){
        String[] a=task.split(" ");
        if(!live()||a.length<3||!peer.equals(a[1]))throw new IllegalStateException("请重新连接殖民地");
        long now=System.currentTimeMillis();
        switch(a[2]){
            case "rescan" -> {
                if(a.length!=5)throw new IllegalArgumentException("缺少区块坐标");
                WorldSurface.prioritize(p,Integer.parseInt(a[3]),Integer.parseInt(a[4]));
            }
            case "sweep" -> {
                if(a[3].equals("on"))AtlasSweep.start(p.serverLevel());else AtlasSweep.stop();
                notify(p,AtlasSweep.enabled?"已开启全图巡回，可能生成远处区块":"已停止巡回，仅同步常规加载区块");
            }
            case "clear" -> {local=Pin.EMPTY;fromRim=0;}
            case "accept","decline" -> {
                if(!remote.valid(now)||remote.id()!=Long.parseLong(a[3]))throw new IllegalArgumentException("位置请求已更新");
                toRim=a[2].equals("accept")?1:3;
            }
            case "mark","work" -> {
                int x=Integer.parseInt(a[3]),z=Integer.parseInt(a[4]);
                if(!WorldSurface.bounds.contains(x,z))throw new IllegalArgumentException("超出殖民地范围");
                if(a[2].equals("mark")){
                    int type=Integer.parseInt(a[5]);
                    if(type<1||type>=LinkWire.TYPES.length)return;
                    local=new Pin(Math.max(now,local.id()+1),type,x,z);fromRim=0;
                }else{
                    if(!Atlas.order.equals("-"))throw new IllegalStateException("请等待上一项操作完成");
                    char tile=chart.tile(x,z);
                    if("TCN".indexOf(tile)<0||!a[5].equals(String.valueOf(tile)))throw new IllegalArgumentException("目标已变化，请重新选择");
                    if(Math.abs(p.getY()-150)>5||!WorldSurface.bounds.contains(p.getX()-17.5,p.getZ()+7.5))throw new IllegalArgumentException("请先回到共享地面");
                    Atlas.order=UUID.randomUUID().toString();Atlas.arg=0;workAt=now;
                    Atlas.verb="work,"+x+","+z+","+tile+","+peer+","+workAt;
                    notify(p,"已申请殖民地作业，等待确认");
                }
            }
            default -> throw new IllegalArgumentException("未知地图操作");
        }
    }
    static void expireWork(ServerPlayer p){
        if(Atlas.verb.startsWith("work,")&&System.currentTimeMillis()-workAt>6000){
            Atlas.verb=Atlas.order="-";Atlas.arg=0;
            notify(p,"作业回执超时，请在殖民地核实");
        }
    }
}
