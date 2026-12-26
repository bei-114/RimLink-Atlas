package rimlink;

import java.nio.file.*;
import java.util.*;
import static rimlink.LootWire.*;

public final class LootTest {
    static final String peer="a".repeat(32),vault="b".repeat(32);
    static final long now=1900000000000L;
    static int checks;
    static void check(boolean ok,String why){if(!ok)throw new AssertionError(why);checks++;}
    static String ticket(int n){return String.format(Locale.ROOT,"%032x",n);}
    static Entry entry(String src,int id){
        boolean bag=src.equals("V"),ground=src.equals("G");
        return new Entry(src,bag||ground?0:27,id,0,bag?0:2,8,"TestMod_Dust","-","星尘",0,-1,-1,0,bag?ticket(1):"-");
    }
    static Request request(int n,String op,Entry entry){return new Request(peer,vault,ticket(n),now,op,entry);}
    static final List<Request> commands=List.of(request(1,"TAKE",entry("G",318)),request(2,"TAKE",entry("I",901)),
        request(3,"TAKE",entry("E",902)),request(4,"TAKE",entry("A",903)),request(5,"PUT",entry("V",318)),
        request(6,"RECOVER",entry("V",318)),request(7,"DRESS",new Entry("B",28,36,1,2,1,"Deer","-","分解猎物",5,-1,-1,0,"-")));
    static void send(Path folder)throws Exception{
        var text=new StringBuilder();
        var frame=new ArrayList<String>();
        String head="LF\t1\t"+peer+"\t"+vault+"\t0\t0";
        String corpse="LB\t27\t0\t2\t35\t1\t5pif5bCY\tSHVtYW4=\t1\t2\t3";
        frame.add(head);frame.add(corpse);
        for(var r:commands){
            check(r.fresh(now+6500)&&!r.fresh(now+6501)&&!r.fresh(now-1001),"expiry");
            check(r.entry().equals(Entry.parse(r.entry().row())),"roundtrip");
            if(!r.entry().carried())frame.add("LI\t"+r.entry().row());
            text.append(r.row()).append('\n');
        }
        String animal="LB\t28\t1\t2\t36\t0\t5pif5bCY\tRGVlcg==\t1\t2\t3";
        frame.add(animal);
        var sight=read(frame.toArray(String[]::new),peer,now);
        check(sight!=null&&sight.items().size()==5&&sight.bodies().get(27).name().equals("星尘"),"corpse plus ground");
        check(sight.visible(false,27,0).size()==4&&sight.visible(false,27,0).get(0).corpse()==27,"ground item beside corpse");
        check(sight.visible(false,28,0).size()==2&&sight.visible(false,28,0).get(0).game(),"wild game");
        check(sight.visible(false,0,902).get(0).id()==902,"prioritize target");
        check(sight.visible(true,0,0).isEmpty(),"no original held yet");
        check(read(new String[]{head,animal.replace("\t36\t0","\t36\t1"),frame.get(6)},peer,now)==null,"cannot process humanlike");
        check(read(new String[]{head,animal.replace("\t36\t0","\t37\t0"),frame.get(6)},peer,now)==null,"changed pawn");
        check(sight.fresh(peer,now)&&!sight.fresh(vault,now)&&!sight.fresh(peer,now+3000),"stale");
        check(read(new String[]{head,frame.get(3)},peer,now)==null,"missing corpse");
        check(read(new String[]{head,head},peer,now)==null,"two frames");
        check(read(new String[]{head,frame.get(2),frame.get(2)},peer,now)==null,"duplicate item");
        check(read(new String[]{head,corpse.replace("\t2\t35","\t3\t35"),frame.get(3)},peer,now)==null,"moved owner");
        check(read(new String[]{head,frame.get(3)+"\textra"},peer,now)==null,"malformed");
        check(read(new String[]{head,"LI\t"+entry("V",318).row()},peer,now)==null,"false vault count");
        var quality=new Entry("E",27,865,0,2,1,"OtherMod_Lance","Plasteel","长矛",1,79,5,7,"-");
        check(quality.detail().contains("大师")&&quality.detail().contains("79%")&&Entry.parse(quality.row()).equals(quality),"material and quality");
        check(clean("§<color=#ff0000>test</color>\n").equals("test"),"safe label");
        try{request(3,"TAKE",entry("V",318));throw new AssertionError("take original twice");}catch(IllegalArgumentException ok){checks++;}
        Files.writeString(folder.resolve("orders.txt"),text);
        System.out.println("PASS Java loot preview and actions "+checks+" checks");
    }
    static void receive(Path folder)throws Exception{
        String held=Files.readString(folder.resolve("held.txt"));
        String clear=Files.readString(folder.resolve("empty.txt"));
        var carrying=read(held.split("\n"),peer,now);
        var empty=read(clear.split("\n"),peer,now);
        var take=commands.get(0);var put=commands.get(4);
        var harvested=read(clear.replace(ticket(5),ticket(7)).split("\n"),peer,now);
        check(commands.get(6).settled(harvested)&&!put.settled(harvested),"no proxy for field dressing");
        check(take.settled(carrying)&&put.settled(empty),"both directions");
        check(carrying.parcel(ticket(1)).equals(put.entry()),"item identity");
        check(!take.settled(empty)&&!put.settled(carrying)&&!commands.get(5).settled(empty),"unrelated response");
        check(!take.settled(read(held.replace("\t8\t","\t9\t").split("\n"),peer,now)),"count mismatch");
        check(!take.settled(read(held.replace(vault,peer).split("\n"),peer,now)),"vault mismatch");
        check(!take.settled(read(held.replace("\tok\t","\tno\t").split("\n"),peer,now)),"rejected");
        check(!take.settled(read(held.replace("\t318\t","\t319\t").split("\n"),peer,now)),"substitution");
        check(!take.settled(read(held.replace(ticket(1),ticket(2)).split("\n"),peer,now)),"other ticket");
        check(!put.settled(read(held.replace("LR\t"+ticket(1),"LR\t"+ticket(5)).split("\n"),peer,now)),"original still held");
        check(read(held.split("\n"),vault,now)==null,"wrong peer");
        System.out.println("PASS Java receipt and vault checks "+checks);
    }
    public static void main(String[] args)throws Exception{
        if(args[0].equals("send"))send(Path.of(args[1]));else receive(Path.of(args[1]));
    }
}
