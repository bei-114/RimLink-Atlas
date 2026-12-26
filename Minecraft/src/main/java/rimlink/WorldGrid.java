package rimlink;

import java.util.*;

/** Coordinates are always relative to the original settlement center, even on even-sized maps. */
final class WorldGrid {
    static final int CX=17,CZ=-8,SIDE=16,AREA=256,MAX_TILES=6;
    record Bounds(int width,int height,int centerX,int centerZ) {
        Bounds {
            if(width<33||height<33||width>1024||height>1024||centerX<16||centerX>=width-16||centerZ<16||centerZ>=height-16)
                throw new IllegalArgumentException("Invalid map dimensions");
        }
        boolean contains(double x,double z) {
            return x>=-centerX-.5&&x<width-centerX-.5&&z>=centerZ-height+.5&&z<centerZ+.5;
        }
        boolean outer(int x,int z) {
            return contains(x-CX,z-CZ) && !core(x-CX,z-CZ);
        }
        List<Tile> tiles(){
            var all=new ArrayList<Tile>();
            for(int z=(CZ+centerZ-height+1)>>4;z<=(CZ+centerZ)>>4;z++)
                for(int x=(CX-centerX)>>4;x<=(CX+width-centerX-1)>>4;x++) all.add(new Tile(x,z));
            return all;
        }
    }
    static final Bounds CORE=new Bounds(33,33,16,16);
    static boolean acceptDoorReply(int sent,int now,int changed,Boolean prior,boolean current) {
        return sent>0 && sent<=now && now-sent<=16 && sent>=changed && prior!=null && prior==current;
    }
    static boolean core(int dx,int dz){return Math.abs(dx)<=16&&Math.abs(dz)<=16;}
    record Tile(int x,int z){
        int blockX(int i){return 16*x+(i&15);}
        int blockZ(int i){return 16*z+(i>>4);}
        double distance(double px,double pz){return Math.hypot(x*16+8-px,z*16+8-pz);}
        boolean valid(){return x>=-65&&z>=-65&&x<=65&&z<=65;}
    }
    static Tile tileAt(int dx,int dz){return new Tile((CX+dx)>>4,(CZ+dz)>>4);}
    // Five fields are native RC8. A sixth field counts cells for which RW
    // kept its previous baseline. A malformed response must not retire a request.
    static int deferred(String[] row){
        if((row.length!=5&&row.length!=6)||!row[0].equals("Z")||row[4].length()!=AREA*2)return -1;
        if(row.length==5)return 0;
        String n=row[5];
        if(n.isEmpty()||n.length()>3||n.charAt(0)=='0')return -1;
        int count=0;
        for(int i=0;i<n.length();i++){
            char ch=n.charAt(i);
            if(ch<'0'||ch>'9')return -1;
            count=count*10+ch-'0';
        }
        return count<=AREA?count:-1;
    }
    static boolean releaseTicket(int exchanges,int deferred,boolean hasOperations){
        // A whole tile may need six or more passes at 48 colony writes per turn.
        // A permanent obstruction must not hold the two survey slots indefinitely.
        if(deferred>0)return exchanges>=12;
        return !hasOperations||exchanges>=4;
    }
    static int nextCold(List<Tile> all,int cursor,Set<Tile> busy){
        for(int n=0;n<all.size();n++){
            int i=(cursor+n)%all.size();
            if(!busy.contains(all.get(i)))return i;
        }
        return -1;
    }
    static List<Tile> withSurvey(List<Tile> normal,Collection<Tile> loaded,Set<Tile> priority){
        return withSurvey(normal,loaded,priority,null);
    }
    static List<Tile> withSurvey(List<Tile> normal,Collection<Tile> loaded,Set<Tile> priority,Tile focus){
        if(priority.isEmpty()&&focus==null)return normal;
        var result=new LinkedHashSet<Tile>();
        if(focus!=null&&loaded.contains(focus))result.add(focus);
        for(var t:priority)if(result.size()<MAX_TILES&&loaded.contains(t))result.add(t);
        // schedule() leaves loaded in oldest-first order. Reserve one ordinary
        // slot even during a continuous survey with manual requests.
        if(!loaded.isEmpty()&&result.size()<MAX_TILES)result.add(loaded.iterator().next());
        for(var t:normal)if(result.size()<MAX_TILES)result.add(t);
        return List.copyOf(result);
    }
    // Always revisit nearby chunks. Distant loaded chunks also get a turn while travelling.
    static List<Tile> schedule(List<Tile> loaded,Map<Tile,Integer> checked,double x,double z) {
        return schedule(loaded,checked,x,z,Set.of());
    }
    static List<Tile> schedule(List<Tile> loaded,Map<Tile,Integer> checked,double x,double z,Set<Tile> retry) {
        loaded.sort(Comparator.comparingDouble(t->t.distance(x,z)));
        var selected=new LinkedHashSet<Tile>();
        for(Tile tile:loaded)if(!checked.containsKey(tile)&&selected.size()<2)selected.add(tile);
        var oldest=Comparator.comparingInt((Tile t)->checked.getOrDefault(t,-1));
        loaded.stream().filter(retry::contains).min(oldest).ifPresent(selected::add);
        loaded.stream().limit(9).sorted(oldest).limit(2).forEach(selected::add);
        loaded.sort(oldest);
        for(Tile tile:loaded)if(selected.size()<MAX_TILES)selected.add(tile);
        return List.copyOf(selected);
    }
}
