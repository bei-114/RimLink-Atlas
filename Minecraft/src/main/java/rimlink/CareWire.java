package rimlink;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** One interaction at a time. Inventory values and effect sizes are never read from the wire. */
final class CareWire {
    static final int DOWN=4096;
    static final long TTL=6500;
    enum Action {
        GOLD(1,"golden_apple","金苹果","优先止血，最多 3 处共 12 点，能吃水果则补饱腹"),
        ROYAL(1,"enchanted_golden_apple","附魔金苹果","缓解失血，最多 6 处共 30 点，能吃水果则补饱腹"),
        WRAP(2,"paper","包扎","用纸包扎一处尚未处理的伤口，优先止血"),
        APPLE(4,"apple","喂苹果","补充 22% 饱腹"),
        BERRY(4,"sweet_berries","喂甜浆果","补充 16% 饱腹"),
        CARROT(4,"carrot","喂胡萝卜","补充 20% 饱腹"),
        BREAD(8,"bread","喂面包","补充 32% 饱腹"),
        WHEAT(8,"wheat","喂小麦","补充 16% 饱腹"),
        MEAT(16,"cooked_beef","喂牛排","补充 38% 饱腹"),
        TALK(32,"","聊天打气","增加社交娱乐，短时间内不能重复"),
        STEEL(64,"iron_ingot","送钢材","把 1 份钢材放进对方的随身物品"),
        GOLDGIFT(64,"gold_ingot","送黄金","把 1 份黄金放进对方的随身物品"),
        PATCH(128,"iron_ingot","修理建筑","修复己方建筑，最多恢复 40 点耐久"),
        GROW(256,"bone_meal","施骨粉","使健康的植物生长 20 个百分点"),
        DOUSE(512,"","扑火","扑灭目标身上的火焰或该地块的一处明火"),
        MECH(1024,"iron_ingot","维修机械体","用铁锭修复机械体的受损部件，最多 10 点");
        final int bit;
        final String item,title,tip;
        Action(int bit,String item,String title,String tip){
            this.bit=bit;this.item=item;this.title=title;this.tip=tip;
        }
        boolean tile(){return this==PATCH||this==GROW||this==DOUSE;}
        boolean pawn(){return this!=PATCH&&this!=GROW;}
    }
    record Focus(String peer,boolean tile,int id,int x,int z){
        Focus{
            if(!peer.matches("[a-f0-9]{32}")||id<0||!tile&&(id==0||x!=0||z!=0)
                ||Math.abs((long)x)>1024||Math.abs((long)z)>1024)throw new IllegalArgumentException("Invalid contact");
        }
        String fields(){return peer+"\t"+(tile?"T":"P")+"\t"+id+"\t"+x+"\t"+z;}
        String row(){return "CV\t1\t"+fields()+"\n";}
        boolean matches(Focus result){
            return peer.equals(result.peer)&&tile==result.tile&&x==result.x&&z==result.z&&(tile||id==result.id);
        }
    }
    record View(Focus target,String kind,int flags,int hp,int food,int joy,int wounds,int bleeding,
                String name,String note,long stamp){
        boolean has(Action a){return target.id>0&&(a.bit&flags)!=0&&(target.tile?a.tile():a.pawn());}
        boolean fresh(long now){return stamp>=now-2800&&stamp<=now+500;}
    }
    static final Set<String> TYPES=Set.of("human","animal","mech","other","building","plant","fire","none");
    static String text(String encoded){
        if(encoded.length()>512)throw new IllegalArgumentException();
        String s=new String(Base64.getDecoder().decode(encoded),StandardCharsets.UTF_8).replaceAll("[\\p{Cntrl}§<>]","");
        return s.equals("-")?"":s.substring(0,Math.min(96,s.length()));
    }
    private static int number(String field,int min,int max){
        int value=Integer.parseInt(field);
        if(value<min||value>max)throw new IllegalArgumentException();
        return value;
    }
    static View read(String[] lines,Focus focus,long stamp){
        if(focus==null)return null;
        View found=null;
        try{
            for(String row:lines){
                if(!row.startsWith("CS\t"))continue;
                String[] a=row.split("\t",-1);
                if(found!=null||a.length!=16||!a[1].equals("1")||!Set.of("T","P").contains(a[3])||!TYPES.contains(a[7]))return null;
                var target=new Focus(a[2],a[3].equals("T"),Integer.parseInt(a[4]),Integer.parseInt(a[5]),Integer.parseInt(a[6]));
                if(!focus.matches(target))return null;
                int flags=number(a[8],0,6143);
                if((flags&2048)!=0||(a[7].equals("none")||target.id==0)&&flags!=0)return null;
                found=new View(target,a[7],flags,number(a[9],-1,100),number(a[10],-1,100),number(a[11],-1,100),
                    number(a[12],0,999),number(a[13],0,9999),text(a[14]),text(a[15]),stamp);
            }
        }catch(IllegalArgumentException bad){return null;}
        return found;
    }
    record Request(Focus target,Action action,String nonce,long sent){
        Request{
            if(target.id<=0||!(target.tile?action.tile():action.pawn())||!nonce.matches("[a-f0-9]{32}")||sent<=0)
                throw new IllegalArgumentException("Invalid interaction");
        }
        String row(){return "CA\t1\t"+target.fields()+"\t"+action.name()+"\t"+nonce+"\t"+sent;}
        Path file(Path folder,String ext){return folder.resolve(nonce+ext);}
        boolean expired(long now){return sent<now-TTL||sent>now+1000;}
        static Request parse(String row){
            String[] a=row.split("\t",-1);
            if(a.length!=10||row.length()>256)throw new IllegalArgumentException("Invalid interaction");
            var r=new Request(new Focus(a[2],a[3].equals("T"),Integer.parseInt(a[4]),Integer.parseInt(a[5]),Integer.parseInt(a[6])),
                Action.valueOf(a[7]),a[8],Long.parseLong(a[9]));
            if(!row.equals(r.row()))throw new IllegalArgumentException("Noncanonical interaction");
            return r;
        }
    }
    record Receipt(String status,String note){}
    static Receipt receipt(Request request,String record){
        String prefix=request.row()+"\t";
        if(!record.startsWith(prefix))return null;
        String[] a=record.substring(prefix.length()).split("\t",-1);
        if(a.length!=2||!Set.of("ok","no","unknown").contains(a[0]))return null;
        try{return new Receipt(a[0],text(a[1]));}catch(IllegalArgumentException invalid){return null;}
    }
    // Both peers compete to rename the exact same offer. Only one can win.
    static Receipt poll(Path folder,Request r,long now,boolean recovered)throws IOException{
        Path reply=r.file(folder,".reply"),offer=r.file(folder,".offer"),returned=r.file(folder,".cancel");
        if(Files.isRegularFile(reply,LinkOption.NOFOLLOW_LINKS)){
            var result=receipt(r,new String(Protocol.read(reply),StandardCharsets.UTF_8));
            return result!=null?result:new Receipt("unknown","回执不匹配，请核对目标状态");
        }
        if(recovered||r.expired(now)){
            if(Files.isRegularFile(offer,LinkOption.NOFOLLOW_LINKS)){
                try{Files.move(offer,returned,StandardCopyOption.ATOMIC_MOVE);}
                catch(NoSuchFileException raced){return null;}
            }
            if(Files.isRegularFile(returned,LinkOption.NOFOLLOW_LINKS)&&
               Arrays.equals(Protocol.read(returned),r.row().getBytes(StandardCharsets.UTF_8)))
                return new Receipt("no","请求在签收前已取消");
            if(now-r.sent>20000||r.sent>now+1000)return new Receipt("unknown","未收到处理结果，请在殖民地核对");
        }
        return null;
    }
}
