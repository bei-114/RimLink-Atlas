package rimlink;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import rimlink.CareWire.*;

/** Java creates the offers. The game CLR claims them and writes real replies in the same temporary folder. */
public final class CareTest {
    static final long NOW=1900000000000L;
    static final String PEER="123456789abcdef0123456789abcdef0";
    static int checks;
    static void require(boolean success,String message){
        checks++;if(!success)throw new AssertionError(message);
    }
    static Request request(Action a,boolean tile,int n){
        return new Request(new Focus(PEER,tile,98,tile?8:0,tile?-12:0),a,String.format(Locale.ROOT,"%032x",n),NOW);
    }
    static void create(Path dir,Request r)throws Exception{
        require(Request.parse(r.row()).equals(r),"noncanonical offer");
        Protocol.atomicNew(r.file(dir,".offer"),r.row().getBytes(StandardCharsets.UTF_8));
    }
    static void send(Path dir)throws Exception{
        int n=0;
        for(var a:Action.values()){
            var r=request(a,!a.pawn(),++n);
            create(dir,r);
            require(CareWire.poll(dir,r,NOW,false)==null,"premature completion");
        }
        create(dir,request(Action.DOUSE,true,++n));
        var missed=request(Action.GOLD,false,101);
        create(dir,missed);
        require(CareWire.poll(dir,missed,NOW+6500,false)==null,"early expiry");
        require(CareWire.poll(dir,missed,NOW+6501,false).status().equals("no"),"lost timeout refund");
        require(!Files.exists(missed.file(dir,".offer")),"cancelled offer visible");
        var restored=request(Action.BREAD,false,102);
        create(dir,restored);
        require(CareWire.poll(dir,restored,NOW,true).status().equals("no"),"reload did not cancel");
        var bad=request(Action.ROYAL,false,103);
        Files.writeString(bad.file(dir,".reply"),missed.row()+"\tno\tLQ==");
        require(CareWire.poll(dir,bad,NOW,false).status().equals("unknown"),"wrong receipt allowed a refund");
        var uncertain=request(Action.MECH,false,104);
        Files.writeString(uncertain.file(dir,".taken"),uncertain.row());
        require(CareWire.poll(dir,uncertain,NOW+6600,false)==null,"charged reservation was returned");
        require(CareWire.poll(dir,uncertain,NOW+21000,false).status().equals("unknown"),"unknown outcome must not refund");
        try{new Focus(PEER,true,0,1025,0);throw new AssertionError("unbounded tile");}catch(IllegalArgumentException ok){}
        try{Request.parse(missed.row().replace("GOLD","MALFORMED"));throw new AssertionError("unknown item");}catch(IllegalArgumentException ok){}
        try{request(Action.GROW,false,105);throw new AssertionError("plant effect on pawn");}catch(IllegalArgumentException ok){}
        System.out.println("PASS Java care offers and cancellation "+checks+" checks");
    }
    static void receive(Path dir)throws Exception{
        int n=0;
        for(var a:Action.values()){
            var r=request(a,!a.pawn(),++n);
            var reply=CareWire.poll(dir,r,NOW+12000,false);
            require(reply!=null&&reply.status().equals(a==Action.BERRY?"no":"ok")&&reply.note().equals("确认"+a.name()),"unexpected reply "+a);
            require(!Files.exists(r.file(dir,".offer")),"claimed offer still visible");
        }
        require(CareWire.poll(dir,request(Action.DOUSE,true,++n),NOW+200,false).status().equals("ok"),"ground fire");
        var f=new Focus(PEER,false,98,0,0);
        var tile=new Focus(PEER,true,0,8,-12);
        var row=Files.readString(dir.resolve("pawn.row")).strip();
        var v=CareWire.read(new String[]{row},f,NOW);
        require(v!=null&&v.has(Action.GOLD)&&v.has(Action.WRAP)&&!v.has(Action.GROW)&&!v.has(Action.MECH),"bad capabilities");
        require(v.wounds()==3&&v.bleeding()==18&&v.name().equals("伤员")&&v.fresh(NOW)&&!v.fresh(NOW+3000),"diagnosis");
        require(CareWire.read(new String[]{row,row},f,NOW)==null,"duplicate preview");
        require(CareWire.read(new String[]{row.replace(PEER,"0".repeat(32))},f,NOW)==null,"stale peer");
        require(CareWire.read(new String[]{row},new Focus(PEER,false,99,0,0),NOW)==null,"wrong target");
        require(CareWire.read(new String[]{row+"\textra"},f,NOW)==null,"malformed preview");
        var plot=CareWire.read(new String[]{Files.readString(dir.resolve("tile.row")).strip()},tile,NOW);
        require(plot!=null&&plot.has(Action.GROW)&&!plot.has(Action.GOLD)&&plot.target().id()==98,"plant preview");
        System.out.println("PASS CLR replies, UI eligibility and target binding "+checks+" checks");
    }
    public static void main(String[] args)throws Exception{
        var dir=Path.of(args[1]);
        if(args[0].equals("send"))send(dir);else receive(dir);
    }
}
