package rimlink;
import java.util.Map;
import static rimlink.SoilPolicy.Action.*;
public final class SoilTest {
    private static int count;
    private static void expect(boolean ok){
        count++;
        if(!ok)throw new AssertionError("soil test "+count);
    }
    public static void main(String[] args){
        String key="0123456789abcdef0123456789abcdef";
        String row="SOIL\t1\t"+key+"\t-3\t1\t21\t"+"..gWfT~-".repeat(64);
        var one=SoilPolicy.read(new String[]{row},key);
        expect(one.size()==1&&one.get(new WorldGrid.Tile(-3,1)).seq()==21);
        for(String bad:new String[]{row+"x",row.substring(0,row.length()-1),row.replace("gW","g."),row.replace("fT","MX"),row.replace("\t21\t","\t0\t"),row.replace("-3","-66"),row.replace("-3","abcd"),row.replace("\t1\t","\t2\t")})
            expect(SoilPolicy.read(new String[]{bad},key).isEmpty());
        expect(SoilPolicy.read(new String[]{row,row},key).isEmpty());
        expect(SoilPolicy.read(new String[]{row},key.replace("a","b")).isEmpty());
        expect(SoilPolicy.action('g','g','-',true,true,false,false)==SKIP);
        expect(SoilPolicy.action('d','g','W',true,true,false,false)==SOIL);
        expect(SoilPolicy.action('g','g','T',true,true,false,false)==SOIL);
        expect(SoilPolicy.action('f','f','-',true,true,false,false)==SOIL);
        expect(SoilPolicy.action('f','g','-',true,true,false,false)==SKIP);
        expect(SoilPolicy.action('d','f','C',false,true,false,false)==SKIP);
        expect(SoilPolicy.action('g','f','-',true,false,false,false)==SKIP);
        expect(SoilPolicy.action('g','~','-',true,true,false,false)==SKIP);
        expect(SoilPolicy.action('d','v','-',true,false,true,false)==SHORE);
        expect(SoilPolicy.action('g','~','-',true,false,true,false)==SHORE);
        expect(SoilPolicy.action('g','~','W',true,false,true,false)==SKIP);
        expect(SoilPolicy.action('f','f','-',true,true,false,true)==REVERT);
        expect(SoilPolicy.action('f','g','-',true,true,false,true)==SKIP);
        for(char c:"?wprs_b~v".toCharArray())expect(SoilPolicy.action(c,'f','-',true,true,false,false)==SKIP);
        for(char c:"?XNLD~.".toCharArray())expect(SoilPolicy.action('d','f',c,true,true,false,false)==SKIP);
        System.out.println("PASS soil preview, protections, restore and reply checks "+count);
    }
}
