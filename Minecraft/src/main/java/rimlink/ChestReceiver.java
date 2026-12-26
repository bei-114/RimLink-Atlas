package rimlink;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.entity.ChestBlockEntity;

/** Deposits RimWorld supply requests into one bound chest. Mirrors the RimWorld receiver's marker/ledger discipline. */
public final class ChestReceiver {
    // No permanent reference to a chest or level. A replacement at the same coordinates
    // must not inherit the previous receiver's automatic replenishment permission.
    private static java.lang.ref.WeakReference<ChestBlockEntity> observed=new java.lang.ref.WeakReference<>(null);
    private static String binding="";
    private DirectoryStream<Path> stream;
    private Iterator<Path> files;
    private Path activeDirectory;
    private final Set<String> warned = new HashSet<>();
    public void close() {
        if (stream != null) try { stream.close(); } catch (Exception ignored) {}
        stream = null;
        files = null;
    }
    private static void notifyPlayers(MinecraftServer server, String text) {
        server.getPlayerList().broadcastSystemMessage(net.minecraft.network.chat.Component.literal("[RimLink] " + text),false);
    }
    public static ItemStack stackFor(String item, int amount) {
        return switch (item) { case "wood" -> new ItemStack(Items.OAK_LOG, amount); case "iron" -> new ItemStack(Items.IRON_INGOT, amount); case "food" -> new ItemStack(Items.WHEAT, amount);
            default -> {
                var key=net.minecraft.resources.ResourceLocation.parse(Goods.ITEMS.get(item));
                var mapped=net.minecraft.core.registries.BuiltInRegistries.ITEM.getOptional(key).orElseThrow(()->new IllegalArgumentException("Missing mod item "+key));
                ItemStack stack=new ItemStack(mapped,amount);
                if(stack.isEmpty()||stack.getMaxStackSize()<=1)throw new IllegalArgumentException("Not a commodity");
                yield stack;
            } };
    }
    public static String bind(CommandSourceStack source) throws Exception {
        MinecraftServer server = source.getServer();
        if (source.getLevel() != server.overworld()) throw new IllegalArgumentException("Bind the receiving chest while standing in the overworld");
        ChestBlockEntity chest = ChestTransfer.target(source);
        ReceiveData data = ReceiveData.get(server);
        if (TransferData.get(server).channel.isEmpty()) throw new IllegalArgumentException("Set /rimlink channel first");
        BlockPos pos = chest.getBlockPos();
        observed.clear();
        data.chestDim = server.overworld().dimension().location().toString();
        data.chestX = pos.getX(); data.chestY = pos.getY(); data.chestZ = pos.getZ();
        data.durableSave(server);
        return "Receiving chest bound at " + pos.toShortString() + " in " + data.chestDim + ". RimWorld rw-requests for the world channel will deposit here.";
    }
    public static String unbind(CommandSourceStack source) throws Exception {
        MinecraftServer server = source.getServer();
        ReceiveData data = ReceiveData.get(server);
        if (!data.chestBound()) return "No receiving chest is bound in this world.";
        data.chestDim = "";
        observed.clear();
        data.durableSave(server);
        return "Receiving chest unbound. The receive journal is kept; existing receipts still suppress repeats.";
    }
    private static ChestBlockEntity readyChest(ServerLevel world, BlockPos pos) {
        var state = world.getBlockState(pos);
        if (!state.is(net.minecraft.world.level.block.Blocks.CHEST)
                || state.getValue(net.minecraft.world.level.block.ChestBlock.TYPE) != net.minecraft.world.level.block.state.properties.ChestType.SINGLE
                || !(world.getBlockEntity(pos) instanceof ChestBlockEntity chest)
                || chest.getLootTable() != null || ChestBlockEntity.getOpenCount(world,pos) != 0) return null;
        return chest;
    }
    static ChestBlockEntity boundSingle(ServerLevel world,BlockPos pos){
        var journal=ReceiveData.get(world.getServer());
        return journal.chestBound()&&pos.equals(journal.chestPos())&&world.hasChunkAt(pos)?readyChest(world,pos):null;
    }
    /** Preview only. No chunk loads, inventory writes or slot reservations. */
    static void appendStatus(StringBuilder out,ServerLevel level) {
        try{
            var data=ReceiveData.get(level.getServer());
            BlockPos pos=data.chestBound()?data.chestPos():BlockPos.ZERO;
            boolean loaded=data.chestBound()&&level.hasChunkAt(pos);
            var chest=loaded?readyChest(level,pos):null;
            String status=!data.chestBound()?"unbound":!loaded?"unloaded":chest==null?"busy":
                data.entries.size()>=256?"full":"ready";
            Map<String,Integer> counts=new LinkedHashMap<>();
            String slots=Goods.chestRow(status,pos.getX(),pos.getY(),pos.getZ(),name->capacity(chest,name,counts));
            String stock="";
            TransferData exports=TransferData.get(level.getServer());
            if(status.equals("ready")&&!exports.unresolved()){
                if(observed.get()!=chest){
                    observed=new java.lang.ref.WeakReference<>(chest);
                    binding=UUID.randomUUID().toString().replace("-","");
                }
                stock=DepotStock.row(binding,exports.entries.size(),counts);
            }else observed.clear();
            out.append(slots).append(stock);
        }catch(RuntimeException error){observed.clear();out.append("I\t1\tbusy\t0\t0\t0\t-\n");}
    }
    public void tick(MinecraftServer server) {
        try {
            ReceiveData data = ReceiveData.get(server);
            String channel = TransferData.get(server).channel;
            var world = server.overworld();
            if (!data.chestBound() || channel.isEmpty() || !world.hasChunkAt(data.chestPos())) { close(); return; }
            var pos = data.chestPos();
            ChestBlockEntity chest = readyChest(world,pos);
            if(chest == null) { close(); return; }
            Path requests = Protocol.directory(Protocol.root(), channel, "rw-requests");
            if (!requests.equals(activeDirectory)) { close(); activeDirectory = requests; }
            if (stream == null) {
                if (!Files.isDirectory(requests)) return;
                stream = Files.newDirectoryStream(requests, "*.xml");
                files = stream.iterator();
            }
            for (int examined = 0; examined < 128; examined++) {
                if (!files.hasNext()) { close(); return; }
                Path path = files.next();
                String name = path.getFileName().toString();
                if (!name.matches("[0-9a-f]{32}[.]xml")) continue;
                String id = name.substring(0,32);
                Path ack = Protocol.file(Protocol.root(),channel,"rw-acks",id);
                if (Files.exists(ack,LinkOption.NOFOLLOW_LINKS)) continue;
                try { process(server,data,chest,channel,id,path,ack); }
                catch (Exception e) {
                    if (warned.add(id)) notifyPlayers(server,"Incoming blocked id="+id+" "+e.getMessage()+". Inspect before retry.");
                }
                // At most one world flush per pass. Keep the cursor across ticks.
                return;
            }
        } catch (Exception e) {
            close();
            if (warned.add("scan")) notifyPlayers(server,"Receiver scan error: "+e);
        }
    }
    private static void process(MinecraftServer server, ReceiveData data, ChestBlockEntity chest, String channel, String id, Path path, Path ackPath) throws Exception {
        ReceiveData.Entry journal = data.entries.get(id);
        Path marker = Protocol.directory(Protocol.root(), channel, "mc-receiver-state").resolve(id + ".inflight");
        if (journal == null && Files.exists(marker, LinkOption.NOFOLLOW_LINKS))
            throw new IllegalStateException("Unresolved in-flight marker");
        byte[] bytes = Protocol.read(path);
        Protocol.Request request;
        try { request = Protocol.request(bytes, channel, id); }
        catch (Exception error) {
            if (journal != null) throw error;
            reject(server,data,null,id,channel,"Invalid request: "+error.getMessage());
            return;
        }
        if (journal != null) {
            if (!journal.request.equals(request)) throw new IllegalStateException("Conflicting payload");
            publishAck(request, journal.state, journal.origin);
            return;
        }
        if (data.entries.size() >= 256) throw new IllegalStateException("Receive journal full");
        int capacity;
        try { capacity=capacity(chest,request.item()); }
        catch(IllegalArgumentException error) {reject(server,data,request,id,channel,error.getMessage());return;}
        if (capacity < request.count()) {
            reject(server, data, request, id, channel, "Bound chest lacks space: capacity=" + capacity + " requested=" + request.count());
            return;
        }
        Protocol.atomicNew(marker, Protocol.encode(request));
        deposit(server, data, chest, channel, id, request, ackPath);
    }
    private static void deposit(MinecraftServer server, ReceiveData data, ChestBlockEntity chest, String channel, String id, Protocol.Request request, Path ackPath) throws Exception {
        try (Protocol.Staged staged = Protocol.stage(ackPath, Protocol.encode(new Protocol.Ack(id, channel, "accepted", request.count(), "Deposited into bound chest")))) {
            String origin = "chest " + chest.getBlockPos().toShortString();
            List<ItemStack> snapshots = new ArrayList<>();
            for (int i = 0; i < chest.getContainerSize(); i++) snapshots.add(chest.getItem(i).copy());
            int before = chest.countItem(stackFor(request.item(), 1).getItem());
            try {
                insert(chest, request);
                int after = chest.countItem(stackFor(request.item(), 1).getItem());
                if (after != before + request.count()) throw new IllegalStateException("Insert verification failed before=" + before + " after=" + after);
                chest.setChanged();
                data.entries.put(id, new ReceiveData.Entry(request, "accepted", origin));
            } catch (Exception insertError) {
                for (int i=0;i<snapshots.size();i++) chest.setItem(i,snapshots.get(i));
                chest.setChanged();
                throw new IllegalStateException("Insert uncertain. No receipt issued",insertError);
            }
            try { data.durableSave(server); }
            catch (Exception error) {
                // Keep the marker. Do not infer a safe refund from an in-memory rollback.
                data.entries.remove(id);
                data.setDirty();
                throw error;
            }
            staged.publish();
            notifyPlayers(server,"RECEIVED "+request.item()+" x"+request.count()+" at "+origin+" id="+id);
        }
    }
    /** Writes a rejected acknowledgement; the RimWorld sender refunds its own items when it reads it. */
    private static void reject(MinecraftServer server, ReceiveData data, Protocol.Request request, String id, String channel, String message) {
        try {
            if (request != null) {
                data.entries.put(request.id(), new ReceiveData.Entry(request, "rejected", message));
                try { data.durableSave(server); } catch (Exception journalError) { System.out.println("[RimLink] RECEIVE JOURNAL SAVE FAILED id=" + id + " " + journalError); }
            }
            byte[] bytes = Protocol.encode(new Protocol.Ack(id, channel, "rejected", 0, safeMessage(message)));
            Protocol.atomicNew(Protocol.file(Protocol.root(), channel, "rw-acks", id), bytes);
            notifyPlayers(server,"REJECTED id=" + id + " " + message);
        } catch (Exception e) { System.out.println("[RimLink] REJECT WRITE FAILED id=" + id + " " + e); }
    }
    private static String safeMessage(String message) {
        String clean = message == null ? "" : message.replaceAll("[<>&\\p{Cntrl}]", " ");
        return clean.codePointCount(0, clean.length()) > 180 ? clean.substring(0, 180) : clean;
    }
    private static void publishAck(Protocol.Request request, String state, String message) throws Exception {
        Path ackPath = Protocol.file(Protocol.root(), request.channel(), "rw-acks", request.id());
        byte[] bytes = state.equals("accepted")
            ? Protocol.encode(new Protocol.Ack(request.id(), request.channel(), "accepted", request.count(), "Deposited into bound chest"))
            : Protocol.encode(new Protocol.Ack(request.id(), request.channel(), "rejected", 0, safeMessage(message)));
        Protocol.atomicNew(ackPath, bytes);
    }
    private static int capacity(ChestBlockEntity chest, String item) {
        return capacity(chest,item,null);
    }
    private static int capacity(ChestBlockEntity chest,String item,Map<String,Integer> counts){
        ItemStack sample = stackFor(item, 1);
        int capacity = 0, present = 0;
        for (int i = 0; i < chest.getContainerSize(); i++) {
            ItemStack stack = chest.getItem(i);
            if (stack.isEmpty()) capacity += sample.getMaxStackSize();
            else if (ItemStack.isSameItemSameComponents(stack, sample)) {
                capacity += sample.getMaxStackSize() - stack.getCount();
                present += stack.getCount();
            }
        }
        if(counts!=null)counts.put(item,present);
        return capacity;
    }
    private static void insert(ChestBlockEntity chest, Protocol.Request request) {
        ItemStack sample = stackFor(request.item(), 1);
        int remaining = request.count();
        for (int pass = 0; pass < 2 && remaining > 0; pass++) {
            for (int i = 0; i < chest.getContainerSize() && remaining > 0; i++) {
                ItemStack stack = chest.getItem(i);
                if (pass == 0 && ItemStack.isSameItemSameComponents(stack, sample) && stack.getCount() < sample.getMaxStackSize()) {
                    int n = Math.min(remaining, sample.getMaxStackSize() - stack.getCount());
                    stack.grow(n); remaining -= n;
                } else if (pass == 1 && stack.isEmpty()) {
                    int n = Math.min(remaining, sample.getMaxStackSize());
                    chest.setItem(i, stackFor(request.item(), n));
                    remaining -= n;
                }
            }
        }
        if (remaining > 0) throw new IllegalStateException("Insertion left " + remaining + " items unplaced");
    }
}
