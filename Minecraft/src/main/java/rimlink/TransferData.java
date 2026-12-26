package rimlink;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

/** World-local reservations. Never automatically republishes or refunds an uncertain transfer. */
public final class TransferData extends SavedData {
    public static final String NAME = "rimlink_transfers";
    public final Map<String,Entry> entries = new LinkedHashMap<>();
    public String channel = "";
    // One plain item reserved for a confirmed nearby interaction, separate from chest transfers.
    String care = "";
    public static final class Entry {
        public final Protocol.Request request;
        public String state, origin;
        public Entry(Protocol.Request request, String state, String origin) { this.request=request; this.state=state; this.origin=origin; }
    }
    public static TransferData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(new SavedData.Factory<>(TransferData::new, TransferData::load, null), NAME);
    }
    private static TransferData load(CompoundTag tag, HolderLookup.Provider provider) {
        TransferData data = new TransferData();
        data.channel = tag.getString("channel");
        data.care = tag.getString("care");
        if (!data.channel.isEmpty()) Protocol.channel(data.channel);
        ListTag list = tag.getList("entries", 10);
        if (list.size() > 256) throw new IllegalStateException("RimLink journal exceeds 256 records");
        for (int i=0; i<list.size(); i++) {
            CompoundTag t = list.getCompound(i);
            var request = new Protocol.Request(Protocol.id(t.getString("id")), Protocol.channel(t.getString("channel")), t.getString("item"), Protocol.count(Integer.toString(t.getInt("count"))));
            if(!request.item().matches("[a-z][a-z0-9_]{0,31}")) throw new IllegalStateException("Invalid saved goods alias");
            String state = t.getString("state");
            if (!Set.of("reserved","published","accepted","rejected","uncertain","failed").contains(state)) throw new IllegalStateException("Invalid journal state");
            data.entries.put(request.id(), new Entry(request, state, t.getString("origin")));
        }
        return data;
    }
    @Override public CompoundTag save(CompoundTag tag, HolderLookup.Provider provider) {
        tag.putString("channel", channel);
        if(!care.isEmpty())tag.putString("care",care);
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
        // SavedData.save logs some IO errors internally. Read back the journal before exposing the request.
        CompoundTag disk = NbtIo.readCompressed(file, NbtAccounter.create(2 * 1024 * 1024)).getCompound("data");
        if (!disk.equals(save(new CompoundTag(), server.registryAccess()))) throw new IOException("RimLink journal readback mismatch");
    }
    public boolean unresolved() { return entries.values().stream().anyMatch(e -> Set.of("reserved","published","uncertain","rejected").contains(e.state)); }
}
