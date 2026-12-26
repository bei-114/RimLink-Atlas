package rimlink;

import java.io.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/** Bounded in-memory video channel for the current, local single-player session. */
final class PortraitFeed {
    static final int EDGE=192, BYTES=EDGE*EDGE*4, LIMIT=16;
    record Picture(int id,int rotation,byte[] rgba,int left,int top,int right,int bottom,long stamp) {
        int color(int pos) {
            int i=pos*4;
            return (rgba[i]&255)|((rgba[i+1]&255)<<8)|((rgba[i+2]&255)<<16)|(rgba[i+3]<<24);
        }
    }
    record Eye(double x,double z,long at){}
    static volatile Eye eye;
    static volatile boolean enabled=true;
    private static volatile PortraitFeed current;
    private final String session;
    private volatile Set<Integer> wanted=Set.of();
    private volatile long heartbeat;
    private final Map<Integer,Picture> latest=new ConcurrentHashMap<>();
    private PortraitFeed(String session){this.session=UUID.fromString(session).toString();}
    static int rotation(int facing,double dx,double dz){
        return Math.floorMod(facing+(int)Math.round(Math.atan2(dx,dz)*2/Math.PI),4);
    }
    static Picture receive(DataInputStream in) throws IOException{
        if(in.readInt()!=0x41545631)throw new IOException("bad portrait signature");
        int id=Integer.reverseBytes(in.readInt()), rot=Integer.reverseBytes(in.readInt());
        if(id<1||rot<0||rot>3||Integer.reverseBytes(in.readInt())!=BYTES)throw new IOException("invalid portrait header");
        byte[] pixels=new byte[BYTES];
        in.readFully(pixels);
        int x0=EDGE,y0=EDGE,x1=-1,y1=-1,n=0;
        for(int i=0;i<EDGE*EDGE;i++){
            if((pixels[i*4+3]&255)<64)continue;
            int x=i%EDGE,y=i/EDGE;
            x0=Math.min(x0,x);x1=Math.max(x1,x);y0=Math.min(y0,y);y1=Math.max(y1,y);n++;
        }
        if(n<40 || n>EDGE*EDGE*95/100)return null;
        return new Picture(id,rot,pixels,Math.max(0,x0-1),Math.max(0,y0-1),Math.min(EDGE,x1+2),Math.min(EDGE,y1+2),System.currentTimeMillis());
    }
    static void watch(String token,Set<Integer> ids){
        if(!enabled || ids.isEmpty()){stop();return;}
        PortraitFeed f=current;
        boolean start=f==null||!f.session.equals(token);
        if(start)current=f=new PortraitFeed(token);
        f.wanted=Set.copyOf(ids);
        f.heartbeat=System.currentTimeMillis();
        f.latest.keySet().retainAll(ids);
        if(start) {
            Thread t=new Thread(f::listen,"Atlas portrait receiver");
            t.setDaemon(true);t.start();
        }
    }
    static void stop(){current=null;}
    static Picture picture(int id,long now) {
        var f=current;
        if(f==null||!enabled||!f.wanted.contains(id))return null;
        var p=f.latest.get(id);
        return p==null||now-p.stamp>4500?null:p;
    }
    static String status(){
        var f=current;
        if(!enabled)return "pixel";
        if(f==null)return "live waiting";
        int ready=0;long now=System.currentTimeMillis();
        for(int id:f.wanted)if(picture(id,now)!=null)ready++;
        return "live "+ready+"/"+f.wanted.size();
    }
    private boolean running(){return enabled&&current==this&&System.currentTimeMillis()-heartbeat<5000;}
    private void listen(){
        boolean first=true;
        try {
            while(running()){
                // FileInputStream reads the Windows named pipe. No texture files or sockets.
                try(var in=new DataInputStream(new FileInputStream("\\\\.\\pipe\\rimlink-atlas-"+session))){
                    while(running()){
                        var p=receive(in);
                        if(p!=null&&wanted.contains(p.id)){
                            latest.put(p.id,p);
                            if(first){System.out.println("[Atlas] Received live pawn view "+EDGE+"x"+EDGE);first=false;}
                        }
                    }
                }catch(IOException ex){
                    try{Thread.sleep(300);}catch(InterruptedException interrupted){return;}
                }
            }
        } finally {if(current==this)current=null;}
    }
}
