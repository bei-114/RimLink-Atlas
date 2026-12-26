package rimlink;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Server-thread production messages and immutable copies for the client screen. */
final class AtlasProduction {
    static final int MAX_COUNT=5;
    record Recipe(int slot,String name,String ingredients,int output){}
    record Bill(int id,String name,int left,String state,boolean cancelable){}
    record Board(String peer,String grant,int ack,String result,String name,int x,int z,
                 boolean powered,int remaining,List<Recipe> recipes,List<Bill> bills,long readAt) {
        boolean active(long now){return !grant.equals("-")&&now>=readAt&&now-readAt<=5000;}
        Recipe find(int slot){for(var r:recipes)if(r.slot()==slot)return r;return null;}
        boolean canCancel(int id){for(var b:bills)if(b.id()==id&&b.cancelable())return true;return false;}
    }
    record Request(String peer,String grant,int seq,int slot,int count,long created){
        String line(){
            return "PROD\t1\t"+peer+"\t"+grant+"\t"+seq+"\t"+(count==0?"cancel":"add")+
                "\t"+slot+"\t"+count+"\t"+created+"\n";
        }
    }
    static volatile Board board;
    static volatile Request pending;
    static volatile String notice="";
    private static String peer="";
    private static int sequence;
    private static boolean token(String key){return key!=null&&key.matches("[a-f0-9]{32}");}
    static void reset(){board=null;pending=null;notice="";peer="";sequence=0;}
    static void open(){ProductionScreen.open();}
    private static String label(String field,int max){
        if(field.length()>384)throw new IllegalArgumentException();
        String s=new String(Base64.getDecoder().decode(field),StandardCharsets.UTF_8)
            .replaceAll("[\\p{Cntrl}§]","").replaceAll("<[^>]*>","").strip();
        return s.length()<=max?s:s.substring(0,max);
    }
    private static int number(String field,int min,int max){
        int n=Integer.parseInt(field);
        if(n<min||n>max)throw new IllegalArgumentException();
        return n;
    }
    private static boolean flag(String field){return number(field,0,1)==1;}
    static Board parse(String[] lines,String id,long now){
        if(!token(id))return null;
        try{
            String[] h=null;
            var recipes=new ArrayList<Recipe>();
            var bills=new ArrayList<Bill>();
            var mine=new HashSet<Integer>();
            for(String row:lines){
                if(row.startsWith("PROD\t")){
                    if(h!=null||row.length()>650)return null;
                    h=row.split("\t",-1);
                    if(h.length!=11||!h[1].equals("1")||!h[2].equals(id)||!h[3].equals("-")&&!token(h[3]))return null;
                }else if(row.startsWith("RECIPE\t")){
                    var t=row.split("\t",-1);
                    if(t.length!=5||h==null||h[3].equals("-")||recipes.size()>=32)return null;
                    int slot=number(t[1],1,32);
                    if(slot!=recipes.size()+1)return null;
                    recipes.add(new Recipe(slot,label(t[2],36),label(t[3],64),number(t[4],1,256)));
                }else if(row.startsWith("BILL\t")){
                    var t=row.split("\t",-1);
                    if(t.length!=6||h==null||h[3].equals("-")||bills.size()>=64||
                        !Set.of("busy","paused","wait","done").contains(t[4]))return null;
                    int ref=number(t[1],0,1000000),left=number(t[3],-1,Integer.MAX_VALUE);
                    boolean can=flag(t[5]);
                    if(ref!=0&&!mine.add(ref)||can&&(ref==0||left<=0||!t[4].equals("wait")))return null;
                    bills.add(new Bill(ref,label(t[2],36),left,t[4],can));
                }
            }
            if(h==null)return null;
            return new Board(id,h[3],number(h[4],0,1000000),label(h[5],40),label(h[6],30),
                number(h[7],-1024,1024)+17,number(h[8],-1024,1024)-8,flag(h[9]),number(h[10],0,24),
                List.copyOf(recipes),List.copyOf(bills),now);
        }catch(IllegalArgumentException malformed){return null;}
    }
    static void receive(String[] lines,String id){
        long now=System.currentTimeMillis();
        if(!id.equals(peer)){reset();peer=id;}
        var next=parse(lines,id,now);
        if(next==null){board=null;return;}
        if(board!=null&&board.grant().equals(next.grant())&&board.ack()>next.ack())return;
        var req=pending;
        if(req!=null){
            if(!req.grant.equals(next.grant())){
                pending=null;notice="授权变更，请核对工作台";
            }else if(next.ack()>=req.seq){pending=null;notice="";}
        }else if(board==null||!board.grant().equals(next.grant())||board.ack()<next.ack())notice="";
        sequence=Math.max(sequence,next.ack());
        board=next;
    }
    static void submit(String grant,int slot,int count){
        long now=System.currentTimeMillis();
        Board b=board;
        if(pending!=null)return;
        if(b==null||!b.active(now)||!b.grant().equals(grant)){notice="工作台授权已变更或过期";return;}
        if(count==0?!b.canCancel(slot):count<1||count>MAX_COUNT||count>b.remaining()||b.find(slot)==null){
            notice="队列或授权次数已变更";return;
        }
        if(sequence>=1000000){notice="请重新连接";return;}
        pending=new Request(b.peer(),grant,++sequence,slot,count,now);
        notice="";
    }
    static void publish(StringBuilder b){
        if(!token(peer))return;
        long now=System.currentTimeMillis();
        var req=pending;
        if(req!=null){
            if(now<req.created()||now-req.created()>5000){
                pending=null;notice="回执超时，请核实队列后再操作";
            }else if(board!=null&&board.active(now)&&board.grant().equals(req.grant())){
                b.append(req.line());return;
            }
        }
        b.append("PROD\t1\t").append(peer).append("\t-\t0\tsync\t0\t0\t").append(now).append('\n');
    }
}
