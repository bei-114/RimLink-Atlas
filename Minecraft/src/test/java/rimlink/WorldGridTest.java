package rimlink;

import java.util.*;
import rimlink.WorldGrid.Tile;

final class WorldGridTest {
    static void run(){
        if(!WorldGrid.tileAt(-18,7).equals(new Tile(-1,-1))||
           !WorldGrid.tileAt(-17,8).equals(new Tile(0,0)))throw new AssertionError("Negative chunk boundary");
        String legacy="Z\t-1\t2\t78\t"+".".repeat(512);
        if(WorldGrid.deferred(legacy.split("\t"))!=0||
           WorldGrid.deferred((legacy+"\t256").split("\t"))!=256)throw new AssertionError("RC8 tile format");
        for(String bad:List.of("0","-1","257","02","9999999999","+1","1\t1","")){
            if(WorldGrid.deferred((legacy+"\t"+bad).split("\t",-1))!=-1)
                throw new AssertionError("Invalid deferred count "+bad);
        }
        for(int exchange=1;exchange<12;exchange++)
            if(WorldGrid.releaseTicket(exchange,1,false))throw new AssertionError("Deferred edit treated as idle");
        if(!WorldGrid.releaseTicket(12,1,false)||!WorldGrid.releaseTicket(2,0,false)||
            WorldGrid.releaseTicket(1,0,true)||!WorldGrid.releaseTicket(4,0,true))
            throw new AssertionError("Ticket expiry or echo policy");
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
            Tile focus=loaded.get(7);
            var direct=WorldGrid.withSurvey(loaded.subList(0,6),loaded,pair,focus);
            if(direct.size()!=6||!direct.getFirst().equals(focus)||!direct.containsAll(pair)||!direct.contains(loaded.getFirst()))
                throw new AssertionError("Selected chunk, survey and normal work must fit together");
            if(WorldGrid.withSurvey(loaded.subList(0,6),loaded,pair,new Tile(65,65)).size()!=6||
                WorldGrid.withSurvey(loaded.subList(0,6),loaded,pair,new Tile(65,65)).contains(new Tile(65,65)))
                throw new AssertionError("Manual rescan of an unloaded tile");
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
