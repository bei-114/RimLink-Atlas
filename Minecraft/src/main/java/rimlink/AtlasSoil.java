package rimlink;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.*;
import net.minecraft.world.level.block.state.*;
import net.minecraftforge.common.*;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.*;

/** Opt-in persistent projections. No block items or ticking jobs. Mining yields ordinary dirt. */
final class AtlasSoil {
    private static final DeferredRegister<Block> REGISTER=DeferredRegister.create(ForgeRegistries.BLOCKS,"rimlink");
    static final RegistryObject<Block> MEADOW=REGISTER.register("colony_meadow",Meadow::new);
    static final RegistryObject<Block> RICH=REGISTER.register("colony_rich_soil",Rich::new);
    static void register(IEventBus bus){REGISTER.register(bus);}
    static boolean projected(BlockState s){return s.is(MEADOW.get())||s.is(RICH.get());}
    static Block target(char c){return c=='f'?RICH.get():MEADOW.get();}

    static final class Meadow extends Block {
        Meadow(){super(BlockBehaviour.Properties.ofFullCopy(Blocks.DIRT).sound(SoundType.GRASS).dropsLike(Blocks.DIRT));}
        @Override public BlockState getToolModifiedState(BlockState s,UseOnContext use,ToolAction action,boolean simulate){
            if(action==ToolActions.HOE_TILL&&use.getClickedFace()!=Direction.DOWN&&use.getLevel().isEmptyBlock(use.getClickedPos().above()))
                return Blocks.FARMLAND.defaultBlockState();
            return super.getToolModifiedState(s,use,action,simulate);
        }
    }
    // Unlike a vanilla farm this is the rich native terrain, even under a wall.
    // Dirt properties have no random ticks. Crops can use FarmBlock as usual.
    static final class Rich extends FarmBlock {
        Rich(){super(BlockBehaviour.Properties.ofFullCopy(Blocks.DIRT).dropsLike(Blocks.DIRT));}
        @Override protected boolean canSurvive(BlockState s,LevelReader world,BlockPos p){return true;}
    }
}
