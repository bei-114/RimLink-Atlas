package rimlink;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;

/** Only the upper blocks we actually added are eligible for cleanup after the base is removed. */
final class WorldDetails extends SavedData {
    private final Map<BlockPos,Integer> records=new HashMap<>();
    static WorldDetails get(ServerLevel l){
        return l.getDataStorage().computeIfAbsent(new SavedData.Factory<>(WorldDetails::new,WorldDetails::load,null),"rimlink_canopy");
    }
    static WorldDetails load(CompoundTag tag,HolderLookup.Provider lookup){
        var d=new WorldDetails();
        long[] a=tag.getLongArray("details");
        for(int i=0;i+1<a.length&&i<2097152;i+=2){
            BlockPos p=BlockPos.of(a[i]);
            int code=(int)a[i+1];
            if(p.getY()==150&&"TWN".indexOf(code&255)>=0)d.records.put(p,code);
        }
        return d;
    }
    @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider lookup){
        long[] a=new long[2*records.size()];int i=0;
        for(var entry:records.entrySet()){a[i++]=entry.getKey().asLong();a[i++]=entry.getValue();}
        tag.putLongArray("details",a);return tag;
    }
    private static BlockPos part(BlockPos base,int i){
        if(i<2)return base.above(i+1);
        return i==11?base.above(4):base.offset((i-2)%3-1,3,(i-2)/3-1);
    }
    private static BlockState desired(char type,int i){
        if(type=='W')return Blocks.COBBLESTONE.defaultBlockState();
        if(type=='N')return Blocks.ANDESITE.defaultBlockState();
        return i<2?Blocks.OAK_LOG.defaultBlockState():Blocks.OAK_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT,true);
    }
    void decorate(ServerLevel l,BlockPos p,char type){
        if("TWN".indexOf(type)<0||records.containsKey(p)||!l.canSeeSky(p.above()))return;
        int count=type=='T'?12:type=='N'?2:1,mask=type;
        for(int i=0;i<count;i++){
            BlockPos at=part(p,i);
            if(at.getX()>>4!=p.getX()>>4||at.getZ()>>4!=p.getZ()>>4)continue;
            if(!l.isEmptyBlock(at)||!l.getEntities(null,new AABB(at)).isEmpty()){
                if(i<2)break;
                continue;
            }
            if(l.setBlock(at,desired(type,i),2))mask|=1<<(8+i);
        }
        if(mask!=type){records.put(p,mask);setDirty();}
    }
    void reconcile(ServerLevel l,BlockPos p,char current){
        Integer mask=records.get(p);
        if(mask==null||current==(mask&255))return;
        records.remove(p);setDirty();
        for(int i=11;i>=0;i--){
            if((mask&(1<<(8+i)))==0)continue;
            BlockPos at=part(p,i);
            if(l.hasChunkAt(at)&&l.getBlockState(at)==desired((char)(mask&255),i))l.setBlock(at,Blocks.AIR.defaultBlockState(),2);
        }
    }
}
