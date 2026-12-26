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
    static int nextCold(List<Tile> all,int cursor,Set<Tile> busy){
        for(int n=0;n<all.size();n++){
            int i=(cursor+n)%all.size();
            if(!busy.contains(all.get(i)))return i;
        }
        return -1;
    }
    static List<Tile> withSurvey(List<Tile> normal,Collection<Tile> loaded,Set<Tile> priority){
        if(priority.isEmpty())return normal;
        var result=new LinkedHashSet<Tile>();
        for(var t:priority)if(loaded.contains(t))result.add(t);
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
