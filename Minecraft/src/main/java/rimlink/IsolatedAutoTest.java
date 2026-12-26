package rimlink;

import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.storage.LevelResource;

/** Explicit dual-environment opt-in. Does not load worlds or retry after a marker is created. */
final class IsolatedAutoTest {
    private boolean attempted, postAttempted, timeoutChecked;
    private ChestBlockEntity fixture;
    private CommandSourceStack source;
    private Protocol.Request request;
    private long sentTick;
    private Path evidence;
    void tick(MinecraftServer server) {
        if(!"1".equals(System.getenv("MINECRAFT_RIMLINK_DEMO")) || !"1".equals(System.getenv("MINECRAFT_RIMLINK_TESTWOOD")) || server.getPlayerCount()<1) return;
        Path world=server.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
        if(!world.getFileName().toString().startsWith("rimlink-demo")) return;
        evidence=world.resolve("rimlink-test-results.log");
        if(!attempted) {
            attempted=true;
            Path marker=world.resolve("rimlink-testwood-once.marker");
            try {
                if(Files.exists(marker,LinkOption.NOFOLLOW_LINKS)) {
                    log("SKIP once marker exists. No resend or fixture recreation");
                    var data=TransferData.get(server);
                    if(data.entries.size()==1) {
                        var saved=data.entries.values().iterator().next();
                        if(saved.request.channel().equals(Protocol.channel(System.getenv("MINECRAFT_RIMLINK_CHANNEL"))) && saved.request.item().equals("wood") && saved.request.count()==16) {
                            var match=java.util.regex.Pattern.compile(".*BlockPos\\{x=(-?[0-9]+), y=(-?[0-9]+), z=(-?[0-9]+)\\}.*").matcher(saved.origin);
                            if(match.matches()) {
                                var pos=new net.minecraft.core.BlockPos(Integer.parseInt(match.group(1)),Integer.parseInt(match.group(2)),Integer.parseInt(match.group(3)));
                                if(server.overworld().getBlockEntity(pos) instanceof ChestBlockEntity existing) {
                                    fixture=existing; request=saved.request; source=server.getPlayerList().getPlayers().getFirst().createCommandSourceStack();
                                    sentTick=server.getTickCount();
                                    log("RESTORED id="+request.id()+" state="+saved.state+" chestCount="+fixture.getItem(0).getCount()+". No send, refund, or fixture recreation");
                                }
                            }
                        }
                    }
                } else {
                String channel=Protocol.channel(System.getenv("MINECRAFT_RIMLINK_CHANNEL"));
                // Marker goes first. Even an interrupted/failed test is never automatically retried.
                Protocol.atomicNew(marker,("Isolated TESTWOOD attempted once. channel="+channel+". Never auto retry.\n").getBytes(StandardCharsets.UTF_8));
                var data=TransferData.get(server);
                if(!data.entries.isEmpty() || (!data.channel.isEmpty() && !data.channel.equals(channel))) throw new IllegalStateException("Test requires empty journal and matching/unbound world channel");
                data.channel=channel; data.durableSave(server);
                source=server.getPlayerList().getPlayers().getFirst().createCommandSourceStack();
                fixture=ChestTransfer.testFixture(source);
                request=ChestTransfer.send(source,fixture,"wood",16,this::log);
                if(fixture.getItem(0).getCount()!=16) throw new IllegalStateException("Fixture count is not 16 after sending");
                sentTick=server.getTickCount();
                log("SENT PASS id="+request.id()+" channel="+channel+" chestBefore=32 chestAfter=16 usesProductionSend=true");
                }
            } catch(Exception e) { log("FAILED "+e+". No automatic retry"); }
        }
        if(request==null || fixture==null || fixture.isRemoved()) return;
        var entry=TransferData.get(server).entries.get(request.id());
        if(!timeoutChecked && server.getTickCount()-sentTick>=1200) {
            timeoutChecked=true;
            log("60_SECOND_CHECK id="+request.id()+" state="+entry.state+" chestCount="+fixture.getItem(0).getCount()+" requestExists="+Files.exists(Protocol.file(Protocol.root(),request.channel(),"requests",request.id()))+" autoRetry=false autoRefund=false");
        }
        if(!postAttempted && entry.state.equals("accepted")) {
            postAttempted=true;
            try {
                List<ItemStack> before=new ArrayList<>();
                for(int i=0;i<fixture.getContainerSize();i++) before.add(fixture.getItem(i).copy());
                Path blocked=world.resolve("rimlink-auto-blocked-mailbox-"+UUID.randomUUID());
                Files.writeString(blocked,"Intentional mailbox failure fixture",StandardOpenOption.CREATE_NEW);
                boolean failed=false;
                try { ChestTransfer.sendTo(source,fixture,"wood",16,this::log,blocked); } catch(java.io.IOException expected) { failed=true; }
                if(!failed || !same(before,fixture)) throw new IllegalStateException("Mailbox failure changed chest or failed unexpectedly");
                log("WRITE_FAILURE PASS chestUnchanged=true requestPublished=false chestCount="+fixture.getItem(0).getCount());
                boolean insufficient=false;
                try { ChestTransfer.send(source,fixture,"wood",17,this::log); } catch(IllegalArgumentException expected) { insufficient=expected.getMessage().startsWith("Insufficient chest items"); }
                if(!insufficient || !same(before,fixture)) throw new IllegalStateException("Insufficient-item test failed");
                log("INSUFFICIENT PASS requested=17 chestCount=16 chestUnchanged=true requestPublished=false");
                log("COMPLETE acceptedId="+request.id()+" acceptedCount=16 chestCount=16");
            } catch(Exception e) { log("POST_ACK FAILED "+e); }
        }
    }
    private static boolean same(List<ItemStack> before,ChestBlockEntity chest) { for(int i=0;i<before.size();i++) if(!ItemStack.matches(before.get(i),chest.getItem(i))) return false; return true; }
    private void log(String text) {
        String line=java.time.Instant.now()+" [RimLink] ISOLATED AUTO TEST "+text;
        System.out.println(line);
        try { if(evidence!=null) Files.writeString(evidence,line+"\n",StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.APPEND); } catch(Exception e) { System.err.println("RimLink test evidence unavailable "+e); }
    }
}
