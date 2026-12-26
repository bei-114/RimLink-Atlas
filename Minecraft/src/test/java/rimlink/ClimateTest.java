package rimlink;

import java.util.Base64;
import java.nio.charset.StandardCharsets;

/** No game runtime required. The optional argument vector is produced by the actual RimWorld DLL. */
public final class ClimateTest {
    private static final String ID="0123456789abcdef0123456789abcdef";
    private static final String PREFIX="K\t1\t"+ID+"\t";
    private static final long NOW=1234567;
    private static void check(boolean ok){if(!ok)throw new AssertionError("Climate test failed");}
    private static String row(){
        var b=new StringBuilder();
        AtlasClimate.append(b);
        return b.toString().stripTrailing();
    }
    private static AtlasClimate.Sample read(String... rows){return AtlasClimate.accept(rows,ID,NOW,NOW);}
    public static void main(String[] args){
        int[] rev={0,0,1,2,3,4,5},op={0,2,3,5,4,4,6},phase={18000,0,6000,12000,17999,18000,0};
        int[] mode={0,1,2,2,0,0,0},time={0,0,0,1,1,0,0},result={0,1,2,3,4,5,5};
        check(args.length==0||args.length==op.length);
        AtlasClimate.reset();
        for(int i=0;i<op.length;i++){
            String input=PREFIX+rev[i]+"\t"+i+"\t"+op[i]+"\t"+phase[i]+"\t"+i%3;
            if(args.length!=0){
                String actual=new String(Base64.getDecoder().decode(args[i]),StandardCharsets.UTF_8);
                check(actual.equals(input));
                input=actual;
            }
            if(i==4)AtlasClimate.command(new String[]{"climate","off"}); // Simultaneous MC edit wins.
            var data=read(input);
            check(i==0?data!=null&&data.phase()==phase[i]&&data.sky()==i%3:data==null);
            String output=row();
            check(output.equals(PREFIX+result[i]+"\t"+mode[i]+"\t"+time[i]+"\t"+i));
            read(input);check(output.equals(row())); // Duplicate request cannot cycle twice.
            if(args.length==0)System.out.println(Base64.getEncoder().encodeToString(output.getBytes(StandardCharsets.UTF_8)));
        }
        String good=PREFIX+"5\t6\t0\t23999\t2";
        var sample=read(good);
        check(sample!=null&&sample.phase()==23999&&sample.sky()==2);
        check(read(good,good)==null&&read(good.replace(ID,"bad"))==null);
        check(read(good.replace("23999","24000"))==null&&read(good+"0")==null);
        check(AtlasClimate.accept(new String[]{good},ID,NOW-2500,NOW)==null);
        check(AtlasClimate.accept(new String[]{good},ID,NOW+600,NOW)==null);
        check(AtlasClimate.align(23900,60)==24060&&AtlasClimate.align(24060,23900)==23900);
        check(AtlasClimate.align(24001,23999)==24001&&AtlasClimate.align(0,23000)==23000);
        AtlasClimate.command(new String[]{"climate","mc"});check(!AtlasClimate.legacy());
        AtlasClimate.command(new String[]{"clock","rim"});check(row().endsWith("\t1\t1\t6"));
        AtlasClimate.command(new String[]{"climate"});check(row().endsWith("\t2\t1\t6"));
        AtlasClimate.command(new String[]{"climate"});check(row().endsWith("\t0\t1\t6"));
        AtlasClimate.command(new String[]{"clock"});check(row().endsWith("\t0\t0\t6"));
        AtlasClimate.accept(new String[]{good},"fedcba9876543210fedcba9876543210",NOW,NOW);
        check(row().equals("K\t1\t-\t0\t0\t0\t0"));
        read("J\t1\t"+ID+"\t0"); // RC5 advertises a combat peer but cannot parse K.
        AtlasClimate.command(new String[]{"climate"});check(AtlasClimate.legacy());
        read("J\t1\t"+ID+"\t0");check(AtlasClimate.legacy());
        AtlasClimate.command(new String[]{"climate"});check(!AtlasClimate.legacy());
        AtlasClimate.reset();
        if(args.length!=0)System.out.println("PASS MC -> CLR -> MC climate: 7 frames, modes, clock wrap, conflict, expiry, malformed, reset, RC5");
    }
}
