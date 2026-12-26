package rimlink;

import java.nio.charset.StandardCharsets;
import java.util.*;

/** Display metadata is never enough to create an item. Redemption needs the existing colony object. */
final class LootWire {
    static final int CAP=36;
    static final long TTL=6500;
    static final String[] QUALITY={"极差","较差","普通","良好","优秀","大师","传奇"};
    private static void check(boolean ok){if(!ok)throw new IllegalArgumentException("Invalid loot record");}
    static boolean valid(String id){return id!=null&&id.matches("[0-9a-f]{32}");}
    private static int num(String n,int min,int max){
        int result=Integer.parseInt(n);
        check(result>=min&&result<=max&&String.valueOf(result).equals(n));
        return result;
    }
    private static int pos(String s){return num(s,-1024,1024);}
    private static int id(String s){return num(s,1,Integer.MAX_VALUE);}
    private static String decode(String s,int max){
        check(!s.isEmpty()&&s.length()<=max*4);
        var raw=new String(Base64.getDecoder().decode(s),StandardCharsets.UTF_8);
        check(!raw.isEmpty()&&raw.length()<=max&&encode(raw).equals(s));
        return raw;
    }
    private static String encode(String s){return Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8));}
    static String clean(String s){
        return s.replaceAll("<[^>]*>","").replaceAll("[\\p{Cntrl}\\p{Cf}§<>]","");
    }
    record Body(int id,int x,int z,int pawn,boolean person,String name,String race,int skin,int hair,int coat){}
    record Entry(String src,int corpse,int id,int x,int z,int count,String def,String stuff,String label,int icon,
                 int hp,int quality,int flags,String ticket){
        Entry{
            check(Set.of("G","A","I","E","B","V").contains(src)&&id>0&&count>0&&corpse>=0);
            check((src.equals("G")||src.equals("V"))==(corpse==0));
            check(src.equals("V")?valid(ticket)&&x==0&&z==0:ticket.equals("-"));
            check(Math.abs((long)x)<=1024&&Math.abs((long)z)<=1024&&icon>=0&&icon<=14&&hp>=-1&&hp<=100);
            check(quality>=-1&&quality<QUALITY.length&&flags>=0&&flags<8);
            check(!def.isEmpty()&&def.length()<=192&&!stuff.isEmpty()&&stuff.length()<=192&&!label.isEmpty()&&label.length()<=72);
        }
        boolean carried(){return src.equals("V");}
        boolean game(){return src.equals("B");}
        String name(){return clean(label)+" ×"+count;}
        String source(){
            return switch(src){case "G"->"地面";case "B"->"猎物";case "A"->"衣物";case "E"->"装备";case "I"->"随身";default->"携出";};
        }
        String detail(){
            return (quality<0?"":QUALITY[quality]+"  ")+(hp<0?"":"耐久 "+hp+"%  ")+
                ((flags&1)!=0?"禁用  ":"")+((flags&2)!=0?"尸衣  ":"")+((flags&4)!=0?"生物编码  ":"");
        }
        String row(){
            return String.join("\t",src,""+corpse,""+id,""+x,""+z,""+count,encode(def),encode(stuff),encode(label),
                ""+icon,""+hp,""+quality,""+flags,ticket);
        }
        static Entry parse(String row){
            var a=row.split("\t",-1);check(a.length==14);
            var item=new Entry(a[0],num(a[1],0,Integer.MAX_VALUE),LootWire.id(a[2]),pos(a[3]),pos(a[4]),LootWire.id(a[5]),
                decode(a[6],192),decode(a[7],192),decode(a[8],72),num(a[9],0,14),num(a[10],-1,100),
                num(a[11],-1,6),num(a[12],0,7),a[13]);
            check(item.row().equals(row));
            return item;
        }
    }
    record Reply(String nonce,String status,String note){}
    record Snapshot(String peer,String vault,int held,boolean clipped,List<Entry> items,Map<Integer,Body> bodies,Reply reply,long stamp){
        boolean fresh(String current,long now){return peer.equals(current)&&stamp>=now-2800&&stamp<=now+500;}
        List<Entry> visible(boolean carried,int body,int first){
            var selected=new ArrayList<Entry>();
            var corpse=bodies.get(body);
            for(var e:items){
                if(e.carried()!=carried)continue;
                if(body!=0&&e.corpse()!=body&&(corpse==null||!e.src().equals("G")||
                        Math.hypot(e.x()-corpse.x(),e.z()-corpse.z())>2))continue;
                selected.add(e);
            }
            if(first>0||body>0)selected.sort(Comparator.comparingInt(e->e.id()==first?0:body>0&&e.corpse()==body?1:2));
            return selected;
        }
        Entry parcel(String ticket){
            for(var e:items)if(e.carried()&&e.ticket.equals(ticket))return e;
            return null;
        }
    }
    record Request(String peer,String vault,String nonce,long sent,String op,Entry entry){
        Request{
            check(valid(peer)&&valid(vault)&&valid(nonce)&&sent>0&&entry!=null);
            check(entry.carried()?Set.of("PUT","RECOVER").contains(op):(entry.game()?"DRESS":"TAKE").equals(op));
        }
        boolean fresh(long now){return sent>=now-TTL&&sent<=now+1000;}
        String row(){return "LX\t1\t"+peer+"\t"+vault+"\t"+nonce+"\t"+sent+"\t"+op+"\t"+entry.row();}
        boolean binds(Snapshot view){return view!=null&&peer.equals(view.peer)&&vault.equals(view.vault);}
        boolean acknowledged(Snapshot s){
            return binds(s)&&s.reply!=null&&s.reply.nonce.equals(nonce);
        }
        boolean settled(Snapshot s){
            if(!acknowledged(s)||!s.reply.status.equals("ok"))return false;
            if(entry.carried())return s.parcel(entry.ticket)==null;
            if(entry.game())return !s.bodies.containsKey(entry.corpse);
            var held=s.parcel(nonce);
            return held!=null&&held.id==entry.id&&held.count==entry.count&&held.def.equals(entry.def)&&held.stuff.equals(entry.stuff);
        }
    }
    static Snapshot read(String[] lines,String peer,long stamp){
        if(!valid(peer))return null;
        String vault=null;
        int held=0,carried=0;
        boolean clipped=false;
        Reply reply=null;
        var ids=new HashSet<Integer>();
        var tickets=new HashSet<String>();
        var bodies=new LinkedHashMap<Integer,Body>();
        var items=new ArrayList<Entry>();
        try{
            for(String line:lines){
                if(line.startsWith("LF\t")){
                    var a=line.split("\t",-1);
                    check(vault==null&&a.length==6&&a[1].equals("1")&&a[2].equals(peer)&&valid(a[3]));
                    vault=a[3];held=num(a[4],0,CAP);clipped=num(a[5],0,1)==1;
                }else if(line.startsWith("LB\t")){
                    var a=line.split("\t",-1);
                    check(a.length==11&&bodies.size()<16);
                    var body=new Body(id(a[1]),pos(a[2]),pos(a[3]),id(a[4]),num(a[5],0,1)==1,
                        clean(decode(a[6],40)),clean(decode(a[7],96)),num(a[8],0,0xffffff),num(a[9],0,0xffffff),num(a[10],0,0xffffff));
                    check(ids.add(body.id));bodies.put(body.id,body);
                }else if(line.startsWith("LI\t")){
                    check(items.size()<CAP+48&&line.length()<=2300);
                    var item=Entry.parse(line.substring(3));check(ids.add(item.id));
                    if(item.carried()){check(tickets.add(item.ticket));carried++;}
                    items.add(item);
                }else if(line.startsWith("LR\t")){
                    var a=line.split("\t",-1);
                    check(reply==null&&a.length==4&&valid(a[1])&&Set.of("ok","no","unknown").contains(a[2]));
                    reply=new Reply(a[1],a[2],clean(decode(a[3],84)));
                }
            }
            check(vault!=null&&carried<=held&&items.size()-carried<=48);
            for(var item:items)if(item.corpse!=0){
                var b=bodies.get(item.corpse);
                check(b!=null&&b.x==item.x&&b.z==item.z);
                if(item.game())check(!b.person&&b.pawn==item.id&&item.count==1);
            }
            return new Snapshot(peer,vault,held,clipped,List.copyOf(items),Collections.unmodifiableMap(bodies),reply,stamp);
        }catch(IllegalArgumentException e){return null;}
    }
}
