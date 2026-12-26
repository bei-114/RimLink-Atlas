package rimlink;

import java.util.Map;
import java.util.StringJoiner;

/** Only the count of plain, deliverable stacks is relevant to restocking. */
final class DepotStock {
    static String row(String binding,int exports,Map<String,Integer> counts){
        StringJoiner values=new StringJoiner(",");
        for(var item:counts.entrySet())values.add(item.getKey()+":"+item.getValue());
        return "STOCK\t1\t"+binding+"\t"+exports+"\t"+values+"\n";
    }
}
