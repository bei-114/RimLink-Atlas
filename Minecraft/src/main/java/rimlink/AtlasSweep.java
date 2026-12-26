package rimlink;

import java.util.*;
import net.minecraft.server.level.*;
import net.minecraft.world.level.ChunkPos;
import rimlink.WorldGrid.Tile;

/** Opt-in survey. Only request FULL, never force ticking. Tickets also expire in vanilla. */
final class AtlasSweep {
    private static final TicketType<ChunkPos> TYPE=TicketType.create("rimlink_surface",Comparator.comparingLong(ChunkPos::toLong),160);
    static volatile boolean enabled;
    static volatile int held;
    private static final Map<Tile,Integer> tickets=new LinkedHashMap<>();
    private static final Map<Tile,Integer> replies=new HashMap<>();
    private static String peer="";
    private static ServerLevel world;
    private static int cursor,after;
    static void forget(){
        world=null;peer="";enabled=false;cursor=after=held=0;tickets.clear();replies.clear();
    }
    private static void remove(Tile t){
        var pos=new ChunkPos(t.x(),t.z());
        world.getChunkSource().removeRegionTicket(TYPE,pos,0,pos);
        tickets.remove(t);replies.remove(t);held=tickets.size();
    }
    static void stop(){
        for(var t:List.copyOf(tickets.keySet()))remove(t);
        forget();
    }
    static void start(ServerLevel level){
        stop();
        peer=AtlasLink.peer;world=level;enabled=true;
    }
    static void reply(Tile tile,String operations,int deferred){
        if(!tickets.containsKey(tile))return;
        // Keep the ticket for a second exchange so successful block edits can be echoed.
        int count=replies.merge(tile,1,Integer::sum);
        if(WorldGrid.releaseTicket(count,deferred,operations.chars().anyMatch(code->code!='.')))remove(tile);
    }
    static Set<Tile> priority(){return tickets.keySet();}
    static void tick(ServerLevel level,List<Tile> all,List<Tile> ready){
        if(!enabled)return;
        if(level!=world||!AtlasLink.live()||!peer.equals(AtlasLink.peer)||all.isEmpty()){stop();return;}
        int tick=level.getServer().getTickCount();
        for(var t:List.copyOf(tickets.keySet()))if(tick-tickets.get(t)>=125)remove(t);
        if(tick<after||tickets.size()>=2||level.getServer().getAverageTickTimeNanos()>55000000L)return;
        after=tick+10;
        var busy=new HashSet<>(ready);busy.addAll(tickets.keySet());
        int next=WorldGrid.nextCold(all,cursor,busy);
        if(next<0)return;
        cursor=(next+1)%all.size();
        Tile t=all.get(next);
        var pos=new ChunkPos(t.x(),t.z());
        level.getChunkSource().addRegionTicket(TYPE,pos,0,pos);
        tickets.put(t,tick);held=tickets.size();
    }
}
