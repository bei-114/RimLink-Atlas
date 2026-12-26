package rimlink;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

/** World-local receive journal and bound chest. States are terminal; nothing is auto-refunded here. */
public final class ReceiveData extends SavedData {
    public static final String NAME = "rimlink_receive";
    public final Map<String,Entry> entries = new LinkedHashMap<>();
    public String chestDim = "";
    public int chestX, chestY, chestZ;
    public static final class Entry {
        public final Protocol.Request request;
        public String state, origin;
        public Entry(Protocol.Request request, String state, String origin) { this.request=request; this.state=state; this.origin=origin; }
    }
    public boolean chestBound() { return !chestDim.isEmpty(); }
    public BlockPos chestPos() { return new BlockPos(chestX, chestY, chestZ); }
    public static ReceiveData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(ReceiveData::new, ReceiveData::load, null), NAME);
    }
    private static ReceiveData load(CompoundTag tag, HolderLookup.Provider provider) {
        ReceiveData data = new ReceiveData();
        data.chestDim = tag.getString("chestDim");
        data.chestX = tag.getInt("chestX"); data.chestY = tag.getInt("chestY"); data.chestZ = tag.getInt("chestZ");
        if (!data.chestDim.isEmpty() && !Set.of("minecraft:overworld").contains(data.chestDim)) data.chestDim = "";
        ListTag list = tag.getList("entries", 10);
        if (list.size() > 256) throw new IllegalStateException("RimLink receive journal exceeds 256 records");
        for (int i=0; i<list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            var request = new Protocol.Request(Protocol.id(t.getString("id")), Protocol.channel(t.getString("channel")), t.getString("item"), Protocol.count(Integer.toString(t.getInt("count"))));
            if(!request.item().matches("[a-z][a-z0-9_]{0,31}")) throw new IllegalStateException("Invalid saved goods alias");
            String state = t.getString("state");
            if (!Set.of("accepted","rejected").contains(state)) throw new IllegalStateException("Invalid receive journal state");
            data.entries.put(request.id(), new Entry(request, state, t.getString("origin")));
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putString("chestDim", chestDim);
        tag.putInt("chestX", chestX); tag.putInt("chestY", chestY); tag.putInt("chestZ", chestZ);
        ListTag list = new ListTag();
        for (Entry e : entries.values()) {
            CompoundTag t = new CompoundTag();
            t.putString("id",e.request.id()); t.putString("channel",e.request.channel()); t.putString("item",e.request.item()); t.putInt("count",e.request.count()); t.putString("state",e.state); t.putString("origin",e.origin);
            list.add(t);
        }
        tag.put("entries",list);
        return tag;
    }
    public void durableSave(MinecraftServer server) throws IOException {
        setDirty();
        if (!server.saveEverything(true, true, true)) throw new IOException("Minecraft world flush returned false");
        server.overworld().getDataStorage().save();
        Path file = server.getWorldPath(LevelResource.ROOT).resolve("data").resolve(NAME + ".dat");
        CompoundTag disk = NbtIo.readCompressed(file, NbtAccounter.create(2 * 1024 * 1024)).getCompound("data");
        if (!disk.equals(save(new CompoundTag(), server.registryAccess()))) throw new IOException("RimLink receive journal readback mismatch");
    }
}
