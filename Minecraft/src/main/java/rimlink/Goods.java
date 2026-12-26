package rimlink;
import java.nio.file.*;
import java.util.*;

/** Explicit shared allow-list. No automatic matching by translated names. */
final class Goods {
    static volatile Map<String,String> ITEMS = load();
    static void refresh(){ ITEMS=load(); }
    static String label(String name) {
        return switch(ITEMS.getOrDefault(name,name)){
            case "wood" -> "木材"; case "food" -> "小麦"; case "iron" -> "铁锭";
            case "minecraft:gold_ingot" -> "金锭"; case "minecraft:copper_ingot" -> "铜锭"; case "minecraft:coal" -> "煤";
            case "minecraft:redstone" -> "红石粉"; case "minecraft:potato" -> "马铃薯"; case "minecraft:emerald" -> "绿宝石";
            case "minecraft:leather" -> "皮革"; case "minecraft:white_wool" -> "白色羊毛"; case "minecraft:sweet_berries" -> "甜浆果";
            case "minecraft:egg" -> "鸡蛋"; case "minecraft:red_mushroom" -> "红色蘑菇"; case "minecraft:string" -> "线";
            default -> name;
        };
    }
    /** Capacity for a single shipment. Missing mod items are omitted, never substituted. */
    static String chestRow(String status,int x,int y,int z,java.util.function.ToIntFunction<String> capacity) {
        StringJoiner slots=new StringJoiner(",").setEmptyValue("-");
        if(status.equals("ready")){
            List<String> goods=new ArrayList<>(List.of("wood","iron","food"));
            goods.addAll(ITEMS.keySet());
            for(String name:goods){
                try{
                    int amount=capacity.applyAsInt(name);
                    if(amount>=0)slots.add(name+":"+Math.min(amount,256));
                }catch(IllegalArgumentException unavailable){ /* unmapped at runtime */ }
            }
        }
        return "I\t1\t"+status+"\t"+x+"\t"+y+"\t"+z+"\t"+slots+"\n";
    }
    static Map<String,String> parse(List<String> rows) {
        Map<String,String> ids=new LinkedHashMap<>();
        Set<String> names=new HashSet<>(Set.of("WoodLog","RawCorn","Steel"));
        for(String line:rows) {
            if(line.isBlank() || line.startsWith("#"))continue;
            String[] t=line.split("\t",-1);
            if(t.length!=3 || !t[0].matches("[a-z][a-z0-9_]{0,31}") || Set.of("wood","iron","food").contains(t[0])
             || !t[1].matches("[a-z0-9_.-]+:[a-z0-9_./-]+") || Set.of("minecraft:air","minecraft:iron_ingot","minecraft:oak_log","minecraft:wheat").contains(t[1])
             || !t[2].matches("[a-zA-Z0-9_.-]{1,96}") || !names.add(t[2]) || ids.containsKey(t[0]) || ids.containsValue(t[1]) || ids.size()>=128)
                throw new IllegalArgumentException("Invalid or duplicate atlas-goods.tsv mapping");
            ids.put(t[0],t[1]);
        }
        return Collections.unmodifiableMap(ids);
    }
    static Map<String,String> load() {
        if(!AtlasLaunch.enabled())return Map.of();
        try {
            Path file=Protocol.root().getParent().resolve("atlas-goods.tsv");
            if(Files.isRegularFile(file) && Files.size(file)<=32768)return parse(Files.readAllLines(file));
        }catch(Exception e){System.err.println("[Atlas] No extended goods: "+e);}
        return Map.of();
    }
}
