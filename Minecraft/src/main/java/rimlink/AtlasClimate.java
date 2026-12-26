package rimlink;

import net.minecraft.server.level.ServerLevel;

/** One authority per setting. A colony may propose a change against the last confirmed revision. */
final class AtlasClimate {
    private static final int OFF=0,MC=1,RIM=2;
    private static volatile int weather,clock;
    private static String connection="",peer="";
    private static int revision,ack;
    private static long weatherAt,clockAt;
    static void reset(){
        weather=clock=revision=ack=0;
        weatherAt=clockAt=0;
        connection=peer="";
    }
    static String weatherLabel(){return "天气 "+switch(weather){case MC->"MC→环";case RIM->"环→MC";default->"关";};}
    static String clockLabel(){return clock==1?"时钟 环→MC":"时钟 关";}
    static String summary(){return weatherLabel()+" "+clockLabel();}
    // Only an old client needs the header switch. A new peer must echo the current colony ID.
    static boolean legacy(){return peer.isEmpty()&&weather==MC;}
    static void command(String[] input){
        if(input.length<1||input.length>2)throw new IllegalArgumentException("climate off|mc|rim / clock off|rim");
        if(input[0].equals("climate")){
            int next=input.length==1?(weather+1)%(peer.isEmpty()?2:3):switch(input[1]){
                case "mc"->MC;case "rim"->RIM;case "off"->OFF;
                default->throw new IllegalArgumentException("climate off|mc|rim");
            };
            if(next==RIM&&peer.isEmpty())throw new IllegalStateException("先连接支持环境同步的 RimWorld");
            change(next,clock);
        }else if(input[0].equals("clock")){
            int next=input.length==1?1-clock:switch(input[1]){
                case "rim"->1;case "off"->0;
                default->throw new IllegalArgumentException("clock off|rim");
            };
            if(next!=0&&peer.isEmpty())throw new IllegalStateException("先连接支持环境同步的 RimWorld");
            change(weather,next);
        }else throw new IllegalArgumentException("climate / clock");
    }
    private static void change(int mode,int time){
        if(mode!=weather)weatherAt=0;
        if(time!=clock)clockAt=0;
        weather=mode;clock=time;
        revision++;
    }
    static void append(StringBuilder b){
        b.append("K\t1\t").append(peer.isEmpty()?"-":peer).append('\t').append(revision)
            .append('\t').append(weather).append('\t').append(clock).append('\t').append(ack).append('\n');
    }
    record Sample(int phase,int sky){}
    private static int number(String s){
        if(s.isEmpty()||s.length()>9)return -1;
        int n=0;
        for(int i=0;i<s.length();i++){
            int c=s.charAt(i)-'0';
            if(c<0||c>9)return -1;
            n=n*10+c;
        }
        return n;
    }
    static Sample accept(String[] rows,String id,long stamp,long now){
        if(!id.equals(connection)){reset();connection=id;}
        if(id.isEmpty()||stamp<now-2000||stamp>now+500)return null;
        String row=null;
        for(String s:rows)if(s.startsWith("K\t")){
            if(row!=null)return null;
            row=s;
        }
        if(row==null||row.length()>106)return null;
        var k=row.split("\t",-1);
        if(k.length!=8||!k[1].equals("1")||!k[2].equals(id))return null;
        int rev=number(k[3]),request=number(k[4]),op=number(k[5]),phase=number(k[6]),sky=number(k[7]);
        if(rev<0||rev>revision||request<ack||op<0||op>6||phase<0||phase>=24000||sky<0||sky>2)return null;
        peer=id;
        if(request>ack){
            if(request!=ack+1||op==0)return null;
            ack=request;
            // MC wins simultaneous edits. A stale proposal is consumed, never replayed.
            if(rev==revision&&op!=6){
                if(op<=3)change(op-1,clock);
                else change(weather,op-4);
            }
            return null;
        }
        if(rev!=revision||op!=0)return null;
        return new Sample(phase,sky);
    }
    // Adjust solar phase only. Midnight wraps over the shortest arc, without rewriting gameTime.
    static long align(long current,int phase){
        long offset=Math.floorMod(phase-Math.floorMod(current,24000L)+12000L,24000L)-12000L;
        if(Math.abs(offset)<48)return current;
        long next=current+offset;
        return next<0?phase:next;
    }
    static void receive(ServerLevel level,String[] rows,long stamp){
        long now=System.currentTimeMillis();
        Sample sample=accept(rows,Encounters.rules.peer(),stamp,now);
        if(sample==null)return;
        if(weather==RIM&&now>=weatherAt){
            boolean wet=sample.sky()!=0,thunder=sample.sky()==2;
            var data=level.getLevelData();
            if(data.isRaining()!=wet||data.isThundering()!=thunder){
                level.setWeatherParameters(wet?0:1200,wet?1200:0,wet,thunder);
                weatherAt=now+3000;
            }
        }
        if(clock==1&&now>=clockAt){
            long current=level.getDayTime(),next=align(current,sample.phase());
            if(next!=current){level.setDayTime(next);clockAt=now+1000;}
        }
    }
}
