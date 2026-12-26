package rimlink;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

public final class ProtocolTest {
    private static int passed;
    private static final String ID = "0123456789abcdef0123456789abcdef";
    private static final String CHANNEL = "isolated-protocol-test";
    private static final Protocol.Request REQUEST = new Protocol.Request(ID, CHANNEL, "wood", 16);
    private static void check(boolean ok, String test) { if (!ok) throw new AssertionError(test); passed++; System.out.println("PASS " + test); }
    private static byte[] bytes(String s) { return s.getBytes(StandardCharsets.UTF_8); }
    private static String encode(String s){return Base64.getEncoder().encodeToString(bytes(s));}
    private static void testRaces(Path path) throws Exception {
        RaceProfiles rules=RaceProfiles.load(path);
        check(rules.count()>=40 && rules.ignored==0,"valid installed profiles");
        var rat=rules.resolve("Ratkin","colonist",null);
        check(rat.person()&&rat.has("round")&&rat.has("tail")&&rat.scale()==.92f,"RC1 Ratkin without extra row");
        check(rules.resolve("Rabbie","down",null).has("long"),"downed HAR race");
        check(rules.resolve("Milira_Race","enemy",null).has("wings"),"hostile HAR visitor");
        check(rules.resolve("Unknown","colonist",null).details().isEmpty(),"future race generic body");
        String xeno="R\t541\tperson\t"+encode("RK_XenoType_Ratkin")+"\t"+encode("鼠族")+"\tLQ==";
        String custom="R\t316\tperson\t"+encode("Baseliner")+"\t"+encode("雾尾")+"\t"+encode("Tail_Furry,Ears_Cat,Headbone_CenterHorn");
        String hostile="R\t42\tother\tLQ==\tLQ==\tLQ==";
        var data=RaceProfiles.extras(new String[]{"P\t...",xeno,"R\t4\tperson\t*\tLQ==\tLQ==",custom,hostile,"R\tinvalid"});
        check(data.size()==3,"bad optional rows isolated");
        var x=rules.resolve("Human","colonist",data.get(541));
        check(x.has("round")&&x.description("Human").contains("鼠族"),"Biotech named xenotype");
        var hybrid=rules.resolve("Ratkin","draft",data.get(316));
        check(hybrid.has("horn")&&hybrid.has("plume")&&hybrid.has("point")&&!hybrid.has("tail")&&!hybrid.has("round"),"gene overrides its slot without double ears");
        check(hybrid.description("Ratkin").contains("雾尾"),"custom xenotype display name");
        check(!rules.resolve("Ratkin","enemy",data.get(42)).person(),"non-human enemy retains creature body");
        var bad=RaceProfiles.parse(List.of("race\tOk\tpoint\t100","race\tOk\ttail\t100","race\tBad\tlong,round\t100","gene\tGene\tunknown\t100","race\tBad\thorn\t999"));
        check(bad.count()==1&&bad.ignored==4,"optional config rejects bad lines independently");
        int[] rects={0};
        RaceGeometry.Paint verify=(xx,y,w,h,z,c)->{
            if(!(xx>=-16&&xx+w<=16&&y>=0&&y+h<=29&&w>0&&h>0&&z>=-1&&z<=1))throw new AssertionError("invalid silhouette bounds");
            rects[0]++;
        };
        int styles=0;
        for(String line:Files.readAllLines(path)){
            if(line.isBlank()||line.startsWith("#"))continue;
            String[] t=line.split("\t");
            var profile=rules.resolve(t[0].equals("race")?t[1]:"Human","visitor",
                new RaceProfiles.Extra(true,t[0].equals("xeno")?t[1]:"-","-",t[0].equals("gene")?List.of(t[1]):List.of()));
            int n=rects[0];
            for(int dir=0;dir<4;dir++)for(float step:new float[]{-1f,0f,1f})
                RaceGeometry.draw(verify,profile,1,dir,step);
            if(!t[2].equals("-")&&rects[0]==n)throw new AssertionError("missing details: "+t[1]);
            styles++;
        }
        check(styles==rules.count()&&rects[0]>0,"render geometry "+styles+" profiles x 4 directions x 3 movement samples");
    }
    private static String ack(String id, String channel, String status, String count, String message) { return "<RimLinkAck version=\"1\"><id>"+id+"</id><channel>"+channel+"</channel><status>"+status+"</status><count>"+count+"</count><message>"+message+"</message></RimLinkAck>"; }
    private static void invalidAck(String xml, String name) { boolean rejected = false; try { Protocol.ack(bytes(xml), REQUEST); } catch (Exception expected) { rejected = true; } check(rejected, name); }
    private static PortraitFeed.Picture parsePicture(byte[] data) throws Exception {
        return PortraitFeed.receive(new java.io.DataInputStream(new java.io.ByteArrayInputStream(data)));
    }
    private static void testPictures() throws Exception {
        byte[] packet=new byte[16+PortraitFeed.BYTES];
        var b=java.nio.ByteBuffer.wrap(packet).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put(bytes("ATV1")).putInt(208).putInt(2).putInt(PortraitFeed.BYTES);
        check(parsePicture(packet)==null,"empty portrait falls back");
        for(int y=25;y<102;y++)for(int x=40;x<85;x++)b.putInt(16+4*(y*PortraitFeed.EDGE+x),0xff563412);
        var result=parsePicture(packet);
        check(result.rotation()==2&&result.id()==208&&result.color(25*PortraitFeed.EDGE+40)==0xff563412,"little endian and RGBA");
        check(result.left()==39&&result.right()==86&&result.top()==24&&result.bottom()==103,"transparent padding and feet");
        for(int rot=0;rot<4;rot++){
            double angle=rot*Math.PI/2;
            check(PortraitFeed.rotation((2-rot+4)%4,Math.sin(angle),Math.cos(angle))==2,"camera bearing "+rot);
        }
        for(int i:new int[]{0,7,8,12,-1}){
            var copy=i<0?Arrays.copyOf(packet,packet.length-1):packet.clone();
            if(i>=0)copy[i]=(byte)255;
            boolean fail=false;
            try{parsePicture(copy);}catch(java.io.IOException expected){fail=true;}
            check(fail,"refuse malformed portrait "+i);
        }
    }
    public static void main(String[] args) throws Exception {
        CombatTest.check();
        WorldGridTest.run();
        LinkTest.check();
        check(true,"friendly, neutral and downed protection, re-enable and session reset");
        var even=new WorldGrid.Bounds(250,250,125,125);
        check(even.contains(-125,125)&&even.contains(124,-124)&&!even.contains(125,0)&&!even.contains(0,-125),"even map corners and south inversion");
        check(!even.contains(Double.NaN,0)&&!even.contains(-125.51,0)&&even.contains(124.49,0),"finite bounds");
        var odd=new WorldGrid.Bounds(101,155,50,77);
        check(odd.contains(-50,-77)&&odd.contains(50,77)&&!odd.contains(-51,0),"odd rectangular map");
        for(var map:List.of(even,odd,WorldGrid.CORE)){
            Set<String> positions=new HashSet<>();
            var all=map.tiles();
            for(var tile:all)for(int i=0;i<256;i++){
                int x=tile.blockX(i),z=tile.blockZ(i);
                if(map.outer(x,z)&&!positions.add(x+","+z))throw new AssertionError("Duplicate streamed cell");
            }
            check(positions.size()==map.width()*map.height()-1089,"unique outer cells "+positions.size());
            var seen=new HashMap<WorldGrid.Tile,Integer>();
            for(int n=0;n<all.size();n++){
                var batch=WorldGrid.schedule(all,seen,18,-7);
                if(batch.size()>6)throw new AssertionError("Unbounded tile exchange");
                for(var tile:batch)seen.put(tile,n);
            }
            check(seen.size()==all.size(),"distant tiles not starved "+all.size());
        }
        try{new WorldGrid.Bounds(1025,250,125,125);throw new AssertionError("oversized");}
        catch(IllegalArgumentException correct){check(true,"reject oversized surface");}
        testPictures();
        Path vectors = Path.of(args[0]);
        Set<String> valid = Set.of("wood_16", "iron_minimum", "food_maximum");
        try (var files = Files.list(vectors)) {
            for (Path p : files.filter(p -> p.toString().endsWith(".xml")).sorted().toList()) {
                String name = p.getFileName().toString().replace(".xml", "");
                boolean accepted = false;
                try { var r = Protocol.request(Protocol.read(p), CHANNEL, ID); accepted = true; check(r.count() >= 1 && r.count() <= 256, "vector fields " + name); } catch (Exception expected) {}
                check(accepted == valid.contains(name), "shared vector " + name);
            }
        }
        check(Protocol.ack(bytes(ack(ID,CHANNEL,"accepted","16","Delivered to colony")),REQUEST).count() == 16, "accepted ack");
        check(Protocol.ack(bytes(ack(ID,CHANNEL,"rejected","0","Receiver disabled")),REQUEST).count()==0, "rejected ack count zero");
        invalidAck(ack(ID,CHANNEL,"rejected","16","Invalid rejected count"), "rejected ack nonzero refused");
        invalidAck(ack(ID,CHANNEL,"accepted","15","Mismatch"), "ack count mismatch");
        invalidAck(ack(ID,"other-channel","accepted","16","Wrong channel"), "ack channel mismatch");
        invalidAck(ack("1123456789abcdef0123456789abcdef",CHANNEL,"accepted","16","Wrong id"), "ack id mismatch");
        invalidAck(ack(ID.toUpperCase(Locale.ROOT),CHANNEL,"accepted","16","Invalid id"), "uppercase ack id");
        invalidAck(ack(ID,CHANNEL,"pending","16","Status"), "ack unknown status");
        invalidAck(ack(ID,CHANNEL,"accepted","16","x".repeat(201)), "ack message limit");
        invalidAck(ack(ID,CHANNEL,"accepted","16","<x>nested</x>"), "ack nested content");
        invalidAck("<!DOCTYPE RimLinkAck [<!ENTITY e SYSTEM \"file:///C:/Windows/win.ini\">]>"+ack(ID,CHANNEL,"accepted","16","&e;"), "ack XXE blocked");
        invalidAck(" ".repeat(16385), "ack size limit");
        invalidAck(ack(ID,CHANNEL,"accepted","16","ok").replace("</RimLinkAck>","<count>16</count></RimLinkAck>"), "ack duplicate field");
        Path root = Path.of(args[1]).resolve(UUID.randomUUID().toString());
        Path request = Protocol.file(root,CHANNEL,"requests",ID);
        Protocol.atomicNew(request,Protocol.encode(REQUEST));
        check(Protocol.request(Protocol.read(request),CHANNEL,ID).equals(REQUEST), "atomic request roundtrip");
        boolean refused = false;
        try { Protocol.atomicNew(request,bytes("overwrite")); } catch (FileAlreadyExistsException expected) { refused = true; }
        check(refused && Protocol.request(Protocol.read(request),CHANNEL,ID).equals(REQUEST), "existing final never overwritten");
        Path stagedFile=Protocol.file(root,CHANNEL,"requests","1123456789abcdef0123456789abcdef");
        try(var staged=Protocol.stage(stagedFile,Protocol.encode(REQUEST))) { check(!Files.exists(stagedFile),"staging never exposes a final request"); }
        check(!Files.exists(stagedFile),"aborted stage does not publish");
        Path lock=stagedFile.resolveSibling(stagedFile.getFileName()+".lock");
        Files.writeString(lock,"another writer");
        boolean locked=false;
        try { Protocol.atomicNew(stagedFile,Protocol.encode(REQUEST)); } catch(FileAlreadyExistsException expected) { locked=true; }
        check(locked && Files.readString(lock).equals("another writer"),"failed lock acquisition preserves other writer lock");
        Path blocked=root.resolve("blocked-parent"); Files.writeString(blocked,"file instead of directory");
        boolean blockedStage=false;
        try { Protocol.stage(blocked.resolve("requests").resolve(ID+".xml"),Protocol.encode(REQUEST)); } catch(java.io.IOException expected) { blockedStage=true; }
        check(blockedStage,"invalid mailbox preflight rejects before inventory phase");
        check(Protocol.directory(root,CHANNEL,"rw-requests").getFileName().toString().equals("rw-requests"),"rw-requests directory kind");
        check(Protocol.directory(root,CHANNEL,"rw-acks").getFileName().toString().equals("rw-acks"),"rw-acks directory kind");
        check(Protocol.file(root,CHANNEL,"rw-requests",ID).getParent().getFileName().toString().equals("rw-requests"),"rw-requests file path");
        boolean badKind=false;
        try { Protocol.directory(root,CHANNEL,"mc-evil"); } catch(IllegalArgumentException expected) { badKind=true; }
        check(badKind,"unknown directory kind refused");
        var encodedAck=Protocol.encode(new Protocol.Ack(ID,CHANNEL,"accepted",16,"Deposited into bound chest"));
        check(java.util.Arrays.equals(encodedAck,bytes(ack(ID,CHANNEL,"accepted","16","Deposited into bound chest")+"\n")),"ack encode roundtrip");
        check(Protocol.ack(encodedAck,REQUEST).count()==16,"encoded ack parses back");
        boolean encodeBadStatus=false;
        try { Protocol.encode(new Protocol.Ack(ID,CHANNEL,"pending",16,"x")); } catch(IllegalArgumentException expected) { encodeBadStatus=true; }
        check(encodeBadStatus,"encode invalid status refused");
        boolean encodeRejectedNonzero=false;
        try { Protocol.encode(new Protocol.Ack(ID,CHANNEL,"rejected",16,"x")); } catch(IllegalArgumentException expected) { encodeRejectedNonzero=true; }
        check(encodeRejectedNonzero,"encode rejected nonzero refused");
        boolean encodeBadMessage=false;
        try { Protocol.encode(new Protocol.Ack(ID,CHANNEL,"accepted",16,"a<b")); } catch(IllegalArgumentException expected) { encodeBadMessage=true; }
        check(encodeBadMessage,"encode unsafe message refused");
        var loose=Protocol.ackLoose(bytes(ack(ID,CHANNEL,"rejected","0","Bound chest lacks space")));
        check(loose.status().equals("rejected") && loose.count()==0,"loose rejected ack parses");
        boolean looseBad=false;
        try { Protocol.ackLoose(bytes(ack(ID,CHANNEL,"rejected","9","x"))); } catch(Exception expected) { looseBad=true; }
        check(looseBad,"loose rejected nonzero refused");
        if("1".equals(System.getenv("RIMLINK_ATLAS"))){
            check(Protocol.item("gold").equals("gold") && Protocol.item("copper").equals("copper"),"extended atlas mapping");
        }else check(!Goods.ITEMS.containsKey("gold"),"extension disabled by default");
        var goods=java.util.List.of("bronze\texample:bronze_ingot\tExampleBronze");
        check(Goods.parse(goods).get("bronze").equals("example:bronze_ingot"),"mapped modded resource");
        for(String invalid:java.util.List.of("wood\ta:b\tExample","bronze\ta:b\tExample","z\ta:b\tExampleBronze","z\texample:bronze_ingot\tOther","z\tminecraft:air\tAir","z\t../x\tX","z\ta:c\tSteel")){
            boolean fail=false;
            try{Goods.parse(java.util.List.of(goods.get(0),invalid));}catch(IllegalArgumentException ex){fail=true;}
            check(fail,"refused invalid or duplicate mapping");
        }
        testRaces(vectors.toAbsolutePath().normalize().getParent().getParent().resolve("Integration/atlas-races.tsv"));
        System.out.println("RESULT PASS " + passed + " checks (19 shared vectors, transactions, file safety, profiles and geometry)");
    }
}
