package rimlink;

import java.util.*;
import rimlink.WorldGrid.Tile;

final class WorldGridTest {
    static void run(){
        for(var map:List.of(new WorldGrid.Bounds(250,250,125,125),new WorldGrid.Bounds(99,85,41,32))){
            var loaded=map.tiles();
            var busy=new HashSet<Tile>();
            for(int i=1;i<loaded.size();i+=3)busy.add(loaded.get(i));
            int cursor=0;
            for(int n=0;n<loaded.size();n++){
                int next=WorldGrid.nextCold(loaded,cursor,busy);
                if(next<0)break;
                if(!busy.add(loaded.get(next)))throw new AssertionError("Duplicate survey");
                cursor=(next+1)%loaded.size();
            }
            if(busy.size()!=loaded.size()||WorldGrid.nextCold(loaded,cursor,busy)!=-1)throw new AssertionError("Unvisited tile");
            var pair=Set.of(loaded.getLast(),loaded.get(loaded.size()-2));
            var selection=WorldGrid.withSurvey(loaded.subList(0,6),loaded,pair);
            if(selection.size()!=6||!selection.containsAll(pair))throw new AssertionError("Survey exceeds budget or starves");
            var checked=new HashMap<Tile,Integer>();
            var retry=new HashSet<Tile>();
            var counts=new HashMap<Tile,Integer>();
            var far=loaded.get(0);
            for(int tick=1;tick<=map.tiles().size();tick++){
                var batch=WorldGrid.schedule(loaded,checked,17.5,-7.5,retry);
                if(batch.size()>6||new HashSet<>(batch).size()!=batch.size())
                    throw new AssertionError("Invalid tile budget");
                for(var tile:batch){
                    checked.put(tile,tick);
                    counts.merge(tile,1,Integer::sum);
                    // Permanent conflicts must not starve the rest of the map.
                    if(tile.equals(far)||tile.distance(17.5,-7.5)<=32)retry.add(tile);
                }
            }
            if(checked.size()!=loaded.size()||counts.getOrDefault(far,0)<2)
                throw new AssertionError("Unvisited cells or retry starvation");
            loaded.remove(far);
            if(WorldGrid.schedule(loaded,checked,17.5,-7.5,retry).contains(far))
                throw new AssertionError("Retried an unloaded tile");
        }
        if(!WorldGrid.acceptDoorReply(5,6,5,true,true)
            ||WorldGrid.acceptDoorReply(5,6,6,true,true)
            ||WorldGrid.acceptDoorReply(5,6,5,true,false)
            ||WorldGrid.acceptDoorReply(5,6,5,null,true)
            ||WorldGrid.acceptDoorReply(5,22,5,true,true)
            ||WorldGrid.acceptDoorReply(7,6,5,true,true))
            throw new AssertionError("Gate changed, unloaded, stale or invalid");
        System.out.println("PASS map retry fairness and gate acknowledgments");
    }
}
