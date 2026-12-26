package rimlink;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import rimlink.LinkWire.*;

public final class LinkTest {
    static void require(boolean ok){if(!ok)throw new AssertionError("Map or signal mismatch");}
    static final String peer="0123456789abcdef0123456789abcdef";
    static final long now=1780000000123L;
    static String send(int type,int x,int z){
        return new Signal(peer,new Pin(now,type,x,z),now-1,1,7).encode().stripTrailing();
    }
    static void check(){
        for(var bounds:List.of(WorldGrid.CORE,new WorldGrid.Bounds(250,250,125,125),new WorldGrid.Bounds(173,201,71,140),new WorldGrid.Bounds(1024,1024,512,512))){
            int step=LinkWire.stride(bounds);
            var map=Chart.blank(bounds);
            for(int i=0;i<map.pixels().length;i+=2048){
                int count=Math.min(map.pixels().length-i,2048);
                String[] sample={"G","1",""+step,""+i,"T".repeat(count)};
                map=map.append(sample);
                require(map.append(sample)==map);
            }
            require(map.seen()==map.pixels().length);
            for(int i=0;i<bounds.width();i++)for(int j=0;j<bounds.height();j++){
                int x=LinkWire.dx(bounds,i),z=LinkWire.dz(bounds,j);
                require(bounds.contains(x,z)&&LinkWire.column(bounds,x)==i&&LinkWire.row(bounds,z)==j&&map.tile(x,z)=='T');
            }
            require(map.append(new String[]{"G","1",""+step,"2147483647","T"})==map);
            require(map.append(new String[]{"G","1",""+step,"0","!"})==map);
        }
        var b=new WorldGrid.Bounds(250,250,125,125);
        var payload=send(3,-125,-124);
        require(Signal.read(new String[]{payload},peer,b,now).pin().type()==3);
        require(Signal.read(new String[]{payload},peer,b,now+180001).pin().equals(Pin.EMPTY));
        require(Signal.read(new String[]{payload},peer,b,now-3000).pin().equals(Pin.EMPTY));
        require(Signal.read(new String[]{payload,payload},peer,b,now)==null);
        require(Signal.read(new String[]{payload},"bad",b,now)==null);
        for(String bad:List.of(send(1,-126,10),send(1,0,-125),send(2,125,125),send(1,1,126),send(8,0,0),payload+"!"))
            require(Signal.read(new String[]{bad},peer,b,now)==null);
        System.out.println("PASS chart coverage, orientation, edges, expiry, duplicate, malformed and old-session requests");
    }
    public static void main(String[] args)throws Exception{
        if(args.length==0){
            for(int k=1;k<=4;k++)System.out.println(Base64.getEncoder().encodeToString(send(k,k%2==0?124:-125,k<=2?-124:125).getBytes(StandardCharsets.UTF_8)));
            return;
        }
        if(args.length!=4)throw new AssertionError("Need 4 responses");
        for(int i=0;i<4;i++){
            String value=new String(Base64.getDecoder().decode(args[i]),StandardCharsets.UTF_8);
            var s=Signal.read(new String[]{value.stripTrailing()},peer,new WorldGrid.Bounds(250,250,125,125),now);
            require(s!=null&&s.pin().type()==i+1&&s.ack()==now&&s.response()==1+i%3&&s.stop()==8);
        }
        System.out.println("PASS MC -> CLR -> MC four signal types, responses, emergency stop and map edges");
    }
}
