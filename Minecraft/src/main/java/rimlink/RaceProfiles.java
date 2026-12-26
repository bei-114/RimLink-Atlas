package rimlink;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Data-only adapter: no executable scripts, skin URLs or foreign mod classes. */
final class RaceProfiles {
    static final Set<String> ALLOWED=Set.of("round","long","point","floppy","tail","plume","tuft","horn","horns",
                                          "feelers","plates","halo","wings","snout","fur");
    private static final List<Set<String>> SLOTS=List.of(Set.of("round","long","point","floppy"),
            Set.of("tail","plume","tuft"),Set.of("horn","horns"));
    record Look(boolean person,String xeno,String label,Set<String> details,float scale) {
        boolean has(String key){return details.contains(key);}
        float extra(){
            if(has("long"))return .57f;
            if(has("halo")||has("horn")||has("horns")||has("feelers"))return .35f;
            return has("round")||has("point")?.23f:0;
        }
        String description(String race) {
            if(xeno.equals("-") || xeno.equals("Baseliner") && (label.equals("-")||label.equalsIgnoreCase("Baseliner")))return race;
            return race+" / "+(label.equals("-")?xeno:label);
        }
    }
    private record Rule(Set<String> details,int percent) {}
    record Extra(boolean person,String xeno,String label,List<String> genes) {}
    private final Map<String,Rule> rules=new HashMap<>();
    int ignored;
    int count(){return rules.size();}
    static RaceProfiles load(Path path) {
        try {
            if(Files.isRegularFile(path) && Files.size(path)<=65536)return parse(Files.readAllLines(path));
        }catch(IOException e){System.err.println("[Atlas] Profiles unavailable: "+e.getClass().getSimpleName());}
        return new RaceProfiles();
    }
    static RaceProfiles parse(List<String> lines){
        RaceProfiles result=new RaceProfiles();
        for(String line:lines){
            if(line.isBlank()||line.startsWith("#"))continue;
            try {
                String[] t=line.split("\t",-1);
                if(t.length!=4 || !Set.of("race","xeno","gene").contains(t[0]) ||
                        !t[1].matches("[a-zA-Z0-9_.-]{1,96}") || result.count()>=512)throw new IllegalArgumentException();
                Set<String> details=t[2].equals("-")?Set.of():Set.of(t[2].split(",",-1));
                int percent=Integer.parseInt(t[3]);
                if(!ALLOWED.containsAll(details)||percent<65||percent>145||(t[0].equals("gene")&&percent!=100))
                    throw new IllegalArgumentException();
                for(var group:SLOTS)if(details.stream().filter(group::contains).count()>1)throw new IllegalArgumentException();
                if(result.rules.putIfAbsent(t[0]+":"+t[1],new Rule(details,percent))!=null)throw new IllegalArgumentException();
            } catch(IllegalArgumentException ex){result.ignored++;}
        }
        return result;
    }
    static String decode(String encoded,int limit) {
        if(encoded.length()>1024)throw new IllegalArgumentException("overlong identifier");
        String value=new String(Base64.getDecoder().decode(encoded),StandardCharsets.UTF_8)
                .replaceAll("[\\p{Cntrl}\u00a7]","");
        return value.substring(0,Math.min(limit,value.length()));
    }
    static Map<Integer,Extra> extras(String[] lines){
        var rows=new HashMap<Integer,Extra>();
        for(String line:lines){
            if(!line.startsWith("R\t") || rows.size()>=96)continue;
            try {
                String[] t=line.split("\t",-1);
                if(t.length!=6 || !Set.of("person","other").contains(t[2]))continue;
                int id=Integer.parseInt(t[1]);
                if(id>0)rows.putIfAbsent(id,new Extra(t[2].equals("person"),decode(t[3],96),decode(t[4],36),
                        List.of(decode(t[5],192).split(","))));
            }catch(IllegalArgumentException ex){ /* Only this optional record is bad. */ }
        }
        return rows;
    }
    Look resolve(String race,String kind,Extra extra){
        boolean person=extra!=null?extra.person:!kind.equals("animal");
        if(!person)return new Look(false,"-","-",Set.of(),1f);
        String xeno=extra==null?"-":extra.xeno;
        Rule base=rules.get("race:"+race);
        if(base==null)base=rules.get("xeno:"+xeno);
        Set<String> details=new HashSet<>();
        if(base!=null)details.addAll(base.details);
        if(extra!=null)for(String id:extra.genes){
            Rule gene=rules.get("gene:"+id);
            if(gene==null)continue;
            for(var group:SLOTS)if(!Collections.disjoint(group,gene.details))details.removeAll(group);
            details.addAll(gene.details);
        }
        return new Look(true,xeno,extra==null?"-":extra.label,Set.copyOf(details),base==null?1f:base.percent/100f);
    }
}