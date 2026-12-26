package rimlink;

import java.util.*;
import rimlink.WorldGrid.Tile;

final class SoilPolicy {
    record Reply(Tile tile,int seq,String cells) {}
    static Map<Tile,Reply> read(String[] rows,String key){
        Map<Tile,Reply> out=new HashMap<>();
        if(key.length()!=32)return out;
        for(String row:rows){
            if(!row.startsWith("SOIL\t"))continue;
            String[] t=row.split("\t",-1);
            if(t.length!=7||!t[1].equals("1")||!t[2].equals(key)||t[6].length()!=512)return Map.of();
            try{
                Tile tile=new Tile(Integer.parseInt(t[3]),Integer.parseInt(t[4]));
                int seq=Integer.parseInt(t[5]);
                if(seq<1||!tile.valid()||out.containsKey(tile)||out.size()>=WorldGrid.MAX_TILES)return Map.of();
                for(int i=0;i<512;i+=2){
                    char floor=t[6].charAt(i),obj=t[6].charAt(i+1);
                    if(floor=='.'&&obj=='.')continue;
                    if("gsbrpwdf~v_?".indexOf(floor)<0||"-WDTCLNX?~".indexOf(obj)<0)return Map.of();
                }
                out.put(tile,new Reply(tile,seq,t[6]));
            }catch(NumberFormatException bad){return Map.of();}
        }
        return out;
    }

    enum Action { SOIL, SHORE, REVERT, SKIP }
    static Action action(char local,char remote,char top,boolean equalTop,boolean stone,boolean floating,boolean projected){
        if(remote=='.'||!equalTop||"-WTC".indexOf(top)<0)return Action.SKIP;
        if(projected)return local==remote&&"fg".indexOf(local)>=0?Action.REVERT:Action.SKIP;
        if("gdf".indexOf(local)<0)return Action.SKIP;
        // Also stabilize actual farmland and covered grass before vanilla random ticks
        // can dry them out. Never replace a player's tilling on ordinary colony soil.
        if(stone&&remote=='f')return Action.SOIL;
        if(stone&&remote=='g'&&(local=='d'||local=='g'&&(top=='T'||top=='W')))return Action.SOIL;
        if(floating&&(local=='g'||local=='d')&&top=='-'&&(remote=='~'||remote=='v'))return Action.SHORE;
        return Action.SKIP;
    }
}
