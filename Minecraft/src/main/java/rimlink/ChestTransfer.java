package rimlink;

import java.nio.file.*;
import java.util.*;
import java.util.function.Consumer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.item.*;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.entity.ChestBlockEntity;
import net.minecraft.world.level.block.state.properties.ChestType;
import net.minecraft.world.phys.*;

public final class ChestTransfer {
    private ChestTransfer() {}
    public static boolean matches(ItemStack stack, String item) {
        return switch(item) { case "wood" -> stack.is(ItemTags.LOGS) || stack.is(ItemTags.PLANKS); case "iron" -> stack.is(Items.IRON_INGOT); case "food" -> stack.is(Items.WHEAT); default -> !stack.isEmpty() && stack.getMaxStackSize()>1 && stack.getComponentsPatch().isEmpty() && net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(stack.getItem()).toString().equals(Goods.ITEMS.get(item)); };
    }
    public static ChestBlockEntity target(CommandSourceStack source) throws Exception {
        var hit = source.getPlayerOrException().pick(5.0, 1.0f, false);
        if (!(hit instanceof BlockHitResult block) || hit.getType() != HitResult.Type.BLOCK) throw new IllegalArgumentException("Face a single normal chest within 5 blocks");
        var state = source.getLevel().getBlockState(block.getBlockPos());
        if (!state.is(Blocks.CHEST) || state.getValue(ChestBlock.TYPE) != ChestType.SINGLE || !(source.getLevel().getBlockEntity(block.getBlockPos()) instanceof ChestBlockEntity chest)) throw new IllegalArgumentException("Only a single normal chest is supported. Double, trapped and modded chests are refused");
        if (chest.getLootTable() != null || !chest.canOpen(source.getPlayerOrException()) || ChestBlockEntity.getOpenCount(source.getLevel(),block.getBlockPos()) != 0) throw new IllegalArgumentException("Chest must be unlocked, opened before if generated, and not currently viewed");
        return chest;
    }
    public static Protocol.Request send(CommandSourceStack source, ChestBlockEntity chest, String item, int amount, Consumer<String> log) throws Exception {
        return sendTo(source,chest,item,amount,log,Protocol.root());
    }
    static Protocol.Request sendTo(CommandSourceStack source, ChestBlockEntity chest, String item, int amount, Consumer<String> log, Path mailbox) throws Exception {
        MinecraftServer server=source.getServer();
        if (Thread.currentThread()!=server.getRunningThread()) throw new IllegalStateException("Transfers require the server thread");
        Protocol.item(item); Protocol.count(Integer.toString(amount));
        TransferData data=TransferData.get(server);
        if (data.channel.isEmpty()) throw new IllegalArgumentException("First bind /rimlink channel <channel>");
        if (data.entries.size()>=256 || data.unresolved()) throw new IllegalStateException("Resolve existing transfer before sending again. Rejected/uncertain transfers require manual audit. No automatic refund or retry");
        int before=0;
        for(int slot=0;slot<chest.getContainerSize();slot++) if(matches(chest.getItem(slot),item)) before+=chest.getItem(slot).getCount();
        if(before<amount) throw new IllegalArgumentException("Insufficient " + item + " chest items. wood accepts logs/planks tags including named stacks, iron only iron ingots, food only wheat. Found " + before);
        var request=new Protocol.Request(UUID.randomUUID().toString().replace("-",""),data.channel,item,amount);
        Path target=Protocol.file(mailbox,data.channel,"requests",request.id());
        var entry=new TransferData.Entry(request,"reserved",source.getLevel().dimension().location()+" "+chest.getBlockPos()+" player="+source.getTextName());
        Map<Integer,ItemStack> snapshots=new LinkedHashMap<>();
        boolean deducted=false, published=false;
        // Mailbox preflight and complete .tmp write happen before any inventory change.
        try(Protocol.Staged staged=Protocol.stage(target,Protocol.encode(request))) {
            int remaining=amount;
            for(int slot=0;slot<chest.getContainerSize() && remaining>0;slot++) {
                ItemStack stack=chest.getItem(slot);
                if(matches(stack,item)) { snapshots.put(slot,stack.copy()); int n=Math.min(remaining,stack.getCount()); stack.shrink(n); remaining-=n; }
            }
            deducted=true; chest.setChanged(); data.entries.put(request.id(),entry);
            data.durableSave(server);
            staged.publish(); published=true;
            entry.state="published"; data.durableSave(server);
            log.accept("TRANSFER SENT id="+request.id()+" channel="+request.channel()+" item="+item+" count="+amount+" chestBefore="+before+" chestAfter="+(before-amount)+" state=published");
            return request;
        } catch(Exception e) {
            if(deducted) {
                if(!published && !Files.exists(target,LinkOption.NOFOLLOW_LINKS)) {
                    for(var slot:snapshots.entrySet()) chest.setItem(slot.getKey(),slot.getValue());
                    chest.setChanged(); entry.state="failed";
                    try { data.durableSave(server); log.accept("TRANSFER ABORTED id="+request.id()+" chestBefore="+before+" chestAfter="+before+" requestPublished=false restored=true"); }
                    catch(Exception saveError) { entry.state="uncertain"; data.setDirty(); log.accept("TRANSFER UNCERTAIN id="+request.id()+" restoredInMemory=true rollbackSaveFailed="+saveError); }
                } else { entry.state="uncertain"; data.setDirty(); log.accept("TRANSFER UNCERTAIN id="+request.id()+" requestMayExist=true NO_REFUND NO_RETRY"); }
            }
            throw e;
        }
    }
    public static ChestBlockEntity testFixture(CommandSourceStack source) throws Exception {
        var player=source.getPlayerOrException();
        BlockPos pos=player.blockPosition().offset(0,0,2);
        if(!source.getLevel().isEmptyBlock(pos)) throw new IllegalArgumentException("Test fixture position must be air two blocks south of player");
        source.getLevel().setBlockAndUpdate(pos,Blocks.CHEST.defaultBlockState());
        if(!(source.getLevel().getBlockEntity(pos) instanceof ChestBlockEntity chest)) throw new IllegalStateException("Fixture chest creation failed");
        chest.setItem(0,new ItemStack(Items.OAK_LOG,32)); chest.setChanged();
        return chest;
    }
}
