package rimlink;

import java.util.*;

/** Single-slot requests, identified by sender time and scoped to the current colony load. */
final class LinkWire {
    static final String[] TYPES={"","集合","危险","支援","补给"};
    static final String[] REPLIES={"等待回应","已接收","已到达","已拒绝"};
    static final String TILES=".#gdfbspwr~vWDTCLNX";
    static final long TTL=180000;
    static final int[] COLORS={0x14252e,0x384450,0x628459,0x967959,0x76844a,0x88755f,0xd6b979,0x9ea3a3,0xba8657,0x86888b,0x468aa9,0x325977,0xe0dac6,0xf8b14a,0x244f42,0xb6bd5b,0xffefa6,0x4e5056,0xc09c5b};
    static int color(char c){return COLORS[Math.max(0,TILES.indexOf(c))];}
    static int stride(WorldGrid.Bounds b){return (Math.max(b.width(),b.height())+255)/256;}
    static int count(int size,int stride){return (size+stride-1)/stride;}
    static int dx(WorldGrid.Bounds b,int column){return column-b.centerX();}
    static int dz(WorldGrid.Bounds b,int row){return row+b.centerZ()-b.height()+1;}
    static int row(WorldGrid.Bounds b,int z){return z-b.centerZ()+b.height()-1;}
    static int column(WorldGrid.Bounds b,int x){return x+b.centerX();}
    record Pin(long id,int type,int x,int z){
        static final Pin EMPTY=new Pin(0,0,0,0);
        boolean valid(long now){return type>0&&id>=now-TTL&&id<=now+2500;}
        String label(){return TYPES[type]+"  "+(x+17)+", "+(z-8);}
    }
    record Signal(String peer,Pin pin,long ack,int response,int stop) {
        String encode(){
            return "Y\t1\t"+peer+"\t"+pin.id+"\t"+pin.type+"\t"+pin.x+"\t"+pin.z+"\t"+ack+"\t"+response+"\t"+stop+"\n";
        }
        static Signal read(String[] lines,String peer,WorldGrid.Bounds b,long now){
            Signal signal=null;
            for(String row:lines){
                if(!row.startsWith("Y\t"))continue;
                String[] t=row.split("\t",-1);
                if(signal!=null||t.length!=10||!t[1].equals("1")||!t[2].equals(peer)||!peer.matches("[0-9a-f]{32}"))return null;
                try{
                    var pin=new Pin(Long.parseLong(t[3]),Integer.parseInt(t[4]),Integer.parseInt(t[5]),Integer.parseInt(t[6]));
                    long ack=Long.parseLong(t[7]);
                    int response=Integer.parseInt(t[8]),stop=Integer.parseInt(t[9]);
                    if(pin.type<0||pin.type>=TYPES.length||!b.contains(pin.x,pin.z)||pin.type==0&&!pin.equals(Pin.EMPTY)
                        ||response<0||response>=REPLIES.length||ack<0||(ack==0)!=(response==0)||stop<0)return null;
                    signal=new Signal(peer,pin.valid(now)?pin:Pin.EMPTY,ack,response,stop);
                }catch(NumberFormatException invalid){return null;}
            }
            return signal;
        }
    }
    record Chart(WorldGrid.Bounds bounds,int width,int height,char[] pixels,int seen){
        static Chart blank(WorldGrid.Bounds b){
            int step=stride(b),w=count(b.width(),step),h=count(b.height(),step);
            return new Chart(b,w,h,new char[w*h],0);
        }
        Chart append(String[] t){
            if(t.length!=5||!t[1].equals("1")||!t[2].equals(Integer.toString(stride(bounds)))||t[4].isEmpty()||t[4].length()>2048)return this;
            int start;
            try{start=Integer.parseInt(t[3]);}catch(NumberFormatException ex){return this;}
            if(start<0||start>pixels.length-t[4].length())return this;
            boolean changed=false;
            int visited=seen;
            for(int i=0;i<t[4].length();i++){
                char code=t[4].charAt(i);
                if(TILES.indexOf(code)<0)return this;
                if(pixels[start+i]==0)visited++;
                if(pixels[start+i]!=code)changed=true;
            }
            if(!changed)return this;
            var copy=pixels.clone();
            t[4].getChars(0,t[4].length(),copy,start);
            return new Chart(bounds,width,height,copy,visited);
        }
        char tile(int x,int z){
            if(!bounds.contains(x,z))return 0;
            int step=stride(bounds);
            return pixels[(row(bounds,z)/step)*width+column(bounds,x)/step];
        }
    }
}
