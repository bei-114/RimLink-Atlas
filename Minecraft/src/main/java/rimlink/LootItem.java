package rimlink;

import java.util.ArrayList;
import net.minecraft.ChatFormatting;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.CustomModelData;
import net.minecraft.world.item.component.ItemLore;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.*;
import static rimlink.LootWire.*;

/** A distinct item type, never a vanilla ingredient or weapon. One stack is one numbered original. */
final class LootItem {
    private static final DeferredRegister<Item> REGISTER=DeferredRegister.create(ForgeRegistries.ITEMS,"rimlink");
    private static final RegistryObject<Item> PARCEL=REGISTER.register("colony_loot",()->new Item(new Item.Properties().stacksTo(1)));
    static void register(IEventBus bus){REGISTER.register(bus);}
    static boolean is(ItemStack stack){return !stack.isEmpty()&&stack.is(PARCEL.get());}
    static ItemStack icon(Entry e){
        var item=new ItemStack(PARCEL.get());
        item.set(DataComponents.CUSTOM_MODEL_DATA,new CustomModelData(e.icon()));
        return item;
    }
    static ItemStack carried(Snapshot view,Entry e,String channel){
        if(!e.carried()||!e.equals(view.parcel(e.ticket())))throw new IllegalArgumentException("Missing original");
        ItemStack item=icon(e);
        var tag=new CompoundTag();
        tag.putString("channel",channel);
        tag.putString("vault",view.vault());
        tag.putString("ticket",e.ticket());
        tag.putInt("thingIDNumber",e.id());
        tag.putString("defName",e.def());
        tag.putString("stuff",e.stuff());
        tag.putInt("stackCount",e.count());
        tag.putInt("quality",e.quality());
        tag.putInt("integrity",e.hp());
        item.set(DataComponents.CUSTOM_DATA,CustomData.of(tag));
        item.set(DataComponents.CUSTOM_NAME,Component.literal("【环世界】"+e.name()).withStyle(ChatFormatting.AQUA));
        var lore=new ArrayList<Component>();
        if(!e.detail().isBlank())lore.add(Component.literal(e.detail().strip()).withStyle(ChatFormatting.YELLOW));
        lore.add(Component.literal(clean(e.def())+(e.stuff().equals("-")?"":" · "+clean(e.stuff()))).withStyle(ChatFormatting.GRAY));
        lore.add(Component.literal("原件 #"+e.id()+"  /  "+e.ticket().substring(0,8)).withStyle(ChatFormatting.DARK_AQUA));
        lore.add(Component.literal("主手右键放回殖民地 · 整组携带").withStyle(ChatFormatting.GREEN));
        item.set(DataComponents.LORE,new ItemLore(lore));
        return item;
    }
    static String ticket(ItemStack stack,String vault){
        if(!is(stack))return "";
        var custom=stack.get(DataComponents.CUSTOM_DATA);
        if(custom==null)return "";
        var tag=custom.copyTag();
        var key=tag.getString("ticket");
        return valid(key)&&vault.equals(tag.getString("vault"))?key:"";
    }
    static boolean matches(ItemStack stack,String vault,Entry e){
        if(!e.carried()||!e.ticket().equals(ticket(stack,vault)))return false;
        var tag=stack.get(DataComponents.CUSTOM_DATA).copyTag();
        return tag.getInt("thingIDNumber")==e.id()&&tag.getString("defName").equals(e.def())&&
            tag.getString("stuff").equals(e.stuff())&&tag.getInt("stackCount")==e.count();
    }
}
