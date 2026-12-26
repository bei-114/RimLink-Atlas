package rimlink;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import java.nio.file.*;
import java.util.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

@Mod("rimlink")
public final class RimLinkMod {
    private String channel;
    private ChestReceiver receiver = new ChestReceiver();
    private final Map<String,Protocol.Request> pending = new LinkedHashMap<>();
    private final Set<String> badAcks = new HashSet<>();
    private MinecraftServer currentServer;
    private IsolatedAutoTest autoTest=new IsolatedAutoTest();
    private String latest = "No request yet";
    public RimLinkMod(net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext context) { AtlasBody.register(context.getModEventBus()); AtlasSoil.register(context.getModEventBus()); LootItem.register(context.getModEventBus()); MinecraftForge.EVENT_BUS.register(this); System.out.println("[RimLink] Loaded chest-transfer build 1.0.0-rc8 (PCL handoff); automatic fixture requires dual test environment opt-in"); }
    @SubscribeEvent public void commands(RegisterCommandsEvent event) {
        Atlas.commands(event);
        event.getDispatcher().register(Commands.literal("rimlink").requires(s -> s.hasPermission(2))
            .executes(c -> status(c.getSource()))
            .then(Commands.literal("channel").then(Commands.argument("channel", StringArgumentType.word()).executes(c -> bind(c.getSource(), StringArgumentType.getString(c, "channel")))))
            .then(Commands.literal("status").executes(c -> status(c.getSource())))
            .then(Commands.literal("demo").then(Commands.argument("item", StringArgumentType.word()).then(Commands.argument("count", IntegerArgumentType.integer(1, 256)).executes(c -> demo(c.getSource(), StringArgumentType.getString(c, "item"), IntegerArgumentType.getInteger(c, "count"))))))
            .then(Commands.literal("testwood").executes(c -> testwood(c.getSource())))
            .then(Commands.literal("testfail").executes(c -> testfail(c.getSource())))
            .then(Commands.literal("bindchest").executes(c -> bindchest(c.getSource())))
            .then(Commands.literal("unbindchest").executes(c -> unbindchest(c.getSource())))
            .then(Commands.literal("send").then(Commands.argument("item", StringArgumentType.word()).then(Commands.argument("count", IntegerArgumentType.integer(1, 256)).executes(c -> {
                try {
                    var source=c.getSource(); var chest=ChestTransfer.target(source);
                    Protocol.Request request=ChestTransfer.send(source,chest,StringArgumentType.getString(c,"item"),IntegerArgumentType.getInteger(c,"count"),s->{ latest=s; System.out.println("[RimLink] "+s); });
                    reply(source,"Transfer staged and chest debited. id="+request.id()+" channel="+request.channel()+" item="+request.item()+" count="+request.count()+". No timeout retry/refund. See /rimlink status."); return 1;
                } catch(Exception e) { c.getSource().sendFailure(Component.literal("Transfer refused/uncertain: "+e.getMessage())); System.out.println("[RimLink] SEND ERROR "+e); return 0; }
            })))));
    }
    private int bind(CommandSourceStack source, String value) {
        try {
            Protocol.channel(value);
            if (currentServer != null && TransferData.get(currentServer).unresolved()) throw new IllegalStateException("Resolve/audit pending transfer records before changing channel");
            if (!value.equals(channel) && ReceiveData.get(source.getServer()).chestBound()) throw new IllegalStateException("First /rimlink unbindchest before changing channel");
            channel = value;
            if (currentServer != null) { var data=TransferData.get(currentServer); data.channel=value; data.setDirty(); data.durableSave(currentServer); }
            reply(source, "Channel set to " + channel + " in this world's SavedData. /rimlink send consumes logs/planks, iron ingots or wheat from the faced single chest. /rimlink demo is free administrator test supplies.");
            return 1;
        } catch (Exception e) { source.sendFailure(Component.literal(e.getMessage())); return 0; }
    }
    private int demo(CommandSourceStack source, String item, int count) {
        try {
            if (channel == null) throw new IllegalStateException("First set /rimlink channel <channel> explicitly");
            if (pending.size() >= 32) throw new IllegalStateException("32 pending requests. Inspect RimWorld and /rimlink status first");
            var request = new Protocol.Request(UUID.randomUUID().toString().replace("-", ""), channel, Protocol.item(item), count);
            Protocol.atomicNew(Protocol.file(Protocol.root(), channel, "requests", request.id()), Protocol.encode(request));
            pending.put(request.id(), request);
            latest = "ADMIN DEMO SENT id=" + request.id() + " channel=" + channel + " item=" + item + " count=" + count + " chestConsumed=0";
            reply(source, latest);
            return 1;
        } catch (Exception e) { source.sendFailure(Component.literal("Demo request failed. No inventory changed. " + e.getMessage())); System.out.println("[RimLink] ERROR " + e); return 0; }
    }
    private int bindchest(CommandSourceStack source) {
        try { reply(source, ChestReceiver.bind(source)); return 1; }
        catch (Exception e) { source.sendFailure(Component.literal("Bind failed: " + e.getMessage())); System.out.println("[RimLink] BINDCHEST FAILED " + e); return 0; }
    }
    private int unbindchest(CommandSourceStack source) {
        try { reply(source, ChestReceiver.unbind(source)); return 1; }
        catch (Exception e) { source.sendFailure(Component.literal("Unbind failed: " + e.getMessage())); System.out.println("[RimLink] UNBINDCHEST FAILED " + e); return 0; }
    }
    private int status(CommandSourceStack source) {
        int unresolved=0;
        String receiveInfo="";
        try {
            if(currentServer!=null) unresolved=(int)TransferData.get(currentServer).entries.values().stream().filter(e->Set.of("reserved","published","uncertain","rejected").contains(e.state)).count();
            ReceiveData receive=ReceiveData.get(currentServer);
            receiveInfo=receive.chestBound() ? " receiveChest="+receive.chestPos().toShortString()+" receiveJournal="+receive.entries.size() : " receiveChest=UNBOUND";
        } catch(Exception ignored) {}
        reply(source, "RimLink v1.0.0-rc8. channel=" + (channel == null ? "UNBOUND" : channel) + " demoPending=" + pending.size() + " unresolvedTransfers="+unresolved+"."+receiveInfo+" "+ latest + ". Mappings: wood logs/planks -> WoodLog; iron ingots -> Steel; wheat -> RawCorn. No timeout retry/refund. rejected/uncertain needs manual audit.");
        if(currentServer!=null) {
            var inbound=new ArrayList<>(ReceiveData.get(currentServer).entries.values());
            for(var e:inbound.subList(Math.max(0,inbound.size()-2),inbound.size())) reply(source,"RECEIVE "+e.request.item()+" x"+e.request.count()+" "+e.state+" id="+e.request.id());
            var records=new ArrayList<>(TransferData.get(currentServer).entries.values());
            for(var e:records.subList(Math.max(0,records.size()-5),records.size())) reply(source,"JOURNAL id="+e.request.id()+" channel="+e.request.channel()+" state="+e.state+" item="+e.request.item()+" count="+e.request.count()+" origin="+e.origin);
        }
        return 1;
    }
    private int testwood(CommandSourceStack source) {
        try {
            if (!"1".equals(System.getenv("MINECRAFT_RIMLINK_DEMO"))) throw new IllegalStateException("This fixture command requires MINECRAFT_RIMLINK_DEMO=1");
            String world=currentServer.getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize().getFileName().toString();
            if(!world.startsWith("rimlink-demo")) throw new IllegalStateException("Fixture creation is restricted to a new world named rimlink-demo*");
            if(channel==null) throw new IllegalStateException("First run /rimlink channel <channel>");
            var chest=ChestTransfer.testFixture(source);
            int before=chest.getItem(0).getCount();
            var req=ChestTransfer.send(source,chest,"wood",16,s->{latest=s;System.out.println("[RimLink] "+s);});
            int after=chest.getItem(0).getCount();
            if(before!=32 || after!=16) throw new IllegalStateException("Fixture verification failed before="+before+" after="+after);
            reply(source,"ISOLATED TEST fixture verified chest oak_log before=32 after=16 request="+req.id()+". No automatic retry/refund.");
            return 1;
        } catch(Exception e) { source.sendFailure(Component.literal("ISOLATED TEST FAILED: "+e.getMessage())); System.out.println("[RimLink] TESTWOOD FAILED "+e); return 0; }
    }
    private int testfail(CommandSourceStack source) {
        try {
            if (!"1".equals(System.getenv("MINECRAFT_RIMLINK_DEMO"))) throw new IllegalStateException("Requires MINECRAFT_RIMLINK_DEMO=1");
            Path world=source.getServer().getWorldPath(LevelResource.ROOT).toAbsolutePath().normalize();
            if(!world.getFileName().toString().startsWith("rimlink-demo")) throw new IllegalStateException("Requires rimlink-demo* test world");
            var chest=ChestTransfer.target(source);
            var snapshots=new ArrayList<net.minecraft.world.item.ItemStack>();
            for(int i=0;i<chest.getContainerSize();i++) snapshots.add(chest.getItem(i).copy());
            Path blocked=world.resolve("rimlink-blocked-mailbox-"+UUID.randomUUID());
            Files.writeString(blocked,"Intentional isolated test fixture. File blocks mailbox directory creation.",StandardOpenOption.CREATE_NEW);
            boolean failed=false;
            try { ChestTransfer.sendTo(source,chest,"wood",16,System.out::println,blocked); } catch(java.io.IOException expected) { failed=true; }
            boolean unchanged=true;
            for(int i=0;i<chest.getContainerSize();i++) if(!net.minecraft.world.item.ItemStack.matches(snapshots.get(i),chest.getItem(i))) unchanged=false;
            if(!failed || !unchanged) throw new IllegalStateException("Expected IO failure and unchanged chest. failed="+failed+" unchanged="+unchanged);
            reply(source,"ISOLATED TEST mailbox-write-failure PASS chestUnchanged=true requestPublished=false noInventoryDeduction=true"); return 1;
        } catch(Exception e) { source.sendFailure(Component.literal("TESTFAIL FAILED: "+e.getMessage())); System.out.println("[RimLink] TESTFAIL FAILED "+e); return 0; }
    }
    private static void reply(CommandSourceStack source, String text) { source.sendSuccess(() -> Component.literal("[RimLink] " + text), false); System.out.println("[RimLink] " + text); }
    @SubscribeEvent public void tick(TickEvent.ServerTickEvent event) {
        if (event.phase != TickEvent.Phase.END) return;
        MinecraftServer server = event.getServer();
        if (currentServer != server) { AtlasLaunch.clear(); currentServer = server; channel = null; pending.clear(); badAcks.clear(); latest = "No request yet"; autoTest=new IsolatedAutoTest(); }
        if (channel == null) { try { String saved=TransferData.get(server).channel; if(!saved.isEmpty()) channel=saved; } catch(Exception e) { System.out.println("[RimLink] SAVED DATA ERROR "+e); } }
        Atlas.tick(server);
        if (server.getTickCount() % 40 != 0) return;
        autoTest.tick(server);
        receiver.tick(server);
        for (var iterator = pending.entrySet().iterator(); iterator.hasNext();) {
            var entry = iterator.next();
            var request = entry.getValue();
            Path file = Protocol.file(Protocol.root(), request.channel(), "acks", request.id());
            if (!Files.exists(file)) continue;
            try {
                var ack = Protocol.ack(Protocol.read(file), request);
                latest = "ADMIN DEMO ACK id=" + ack.id() + " channel=" + ack.channel() + " status=" + ack.status() + " count=" + ack.count() + " message=" + ack.message();
                reply(server.createCommandSourceStack(), latest);
                server.getPlayerList().broadcastSystemMessage(Component.literal("[RimLink] " + latest), false);
                iterator.remove(); badAcks.remove(request.id());
                try { var data=TransferData.get(server); var transfer=data.entries.get(request.id()); if(transfer!=null) { transfer.state=ack.status(); data.durableSave(server); } } catch(Exception persistError) { System.out.println("[RimLink] ACK STATE UNCERTAIN id="+request.id()+" "+persistError); }
            } catch (Exception e) { if (badAcks.add(request.id())) System.out.println("[RimLink] Ignored invalid acknowledgement " + request.id() + " " + e.getMessage()); }
        }
        try {
            var data=TransferData.get(server);
            for(var e:data.entries.values()) {
                if(e.state.equals("reserved")) {
                    var path=Protocol.file(Protocol.root(),e.request.channel(),"requests",e.request.id());
                    if(!Files.exists(path)) continue;
                    if(!Protocol.request(Protocol.read(path),e.request.channel(),e.request.id()).equals(e.request)) continue;
                    e.state="published"; data.durableSave(server);
                }
                if(!e.state.equals("published")) continue;
                Path ackFile=Protocol.file(Protocol.root(),e.request.channel(),"acks",e.request.id());
                if(!Files.exists(ackFile,LinkOption.NOFOLLOW_LINKS)) continue;
                var ack=Protocol.ack(Protocol.read(ackFile),e.request);
                e.state=ack.status(); data.durableSave(server);
                String summary="TRANSFER ACK "+e.request.item()+" id="+ack.id()+" status="+ack.status()+" count="+ack.count()+" message="+ack.message()+". NO automatic chest refund.";
                latest=summary; reply(server.createCommandSourceStack(),summary);
                server.getPlayerList().broadcastSystemMessage(Component.literal("[RimLink] "+summary),false);
                break;
            }
        } catch(Exception e) { System.out.println("[RimLink] ACK SCAN ERROR "+e); }
        // Only the isolated test setting can create a fixture, and only after an explicit command.
        if ("1".equals(System.getenv("MINECRAFT_RIMLINK_DEMO")) && server.getPlayerCount()>0 && server.getTickCount()%1200==0) System.out.println("[RimLink] TEST MODE active; auto fixture additionally requires MINECRAFT_RIMLINK_TESTWOOD=1");
    }
    @SubscribeEvent public void stopped(ServerStoppedEvent event) { Atlas.reset(); AtlasLaunch.clear(); receiver.close(); receiver = new ChestReceiver(); currentServer = null; channel = null; pending.clear(); badAcks.clear(); }
}
