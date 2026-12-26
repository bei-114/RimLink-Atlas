package rimlink;

import net.minecraft.world.entity.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.phys.Vec3;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.eventbus.api.IEventBus;
import net.minecraftforge.registries.*;

/** A tracked living hitbox, never serialized. The running colony owns movement, health and death. */
public final class AtlasBody extends Mob {
    static final DeferredRegister<EntityType<?>> REGISTER=DeferredRegister.create(ForgeRegistries.ENTITY_TYPES,"rimlink");
    static final RegistryObject<EntityType<AtlasBody>> PERSON=body("colony_pawn",.72f,1.75f);
    static final RegistryObject<EntityType<AtlasBody>> SMALL=body("colony_creature",.86f,.96f);
    static RegistryObject<EntityType<AtlasBody>> body(String name,float w,float h){
        return REGISTER.register(name,()->EntityType.Builder.<AtlasBody>of(AtlasBody::new,MobCategory.MISC)
            .sized(w,h).noSave().noSummon().clientTrackingRange(5).updateInterval(2).build("rimlink:"+name));
    }
    static void register(IEventBus bus){
        REGISTER.register(bus);
        bus.addListener(AtlasBody::attributes);
    }
    static void attributes(EntityAttributeCreationEvent e){
        e.put(PERSON.get(),Mob.createMobAttributes().build());
        e.put(SMALL.get(),Mob.createMobAttributes().build());
    }
    Atlas.Actor pawn;
    long lastHit;
    AtlasBody(EntityType<? extends AtlasBody> type,Level level){
        super(type,level);
        setNoAi(true);setNoGravity(true);setSilent(true);setPersistenceRequired();
    }
    @Override public boolean hurt(DamageSource source,float amount){
        return Encounters.hit(this,source,amount);
    }
    @Override public boolean canBeCollidedWith(){return isAlive();}
    @Override public boolean isPushable(){return false;}
    @Override public boolean canBeLeashed(){return false;}
    @Override public boolean canUsePortal(boolean allowPassengers){return false;}
    @Override protected boolean canRide(Entity e){return false;}
    @Override protected boolean canAddPassenger(Entity e){return false;}
    @Override public void tick(){
        super.tick();
        setDeltaMovement(Vec3.ZERO);
        if(!level().isClientSide && (pawn==null||!Encounters.live()||Encounters.bodies.get(pawn.id())!=this))discard();
    }
}
