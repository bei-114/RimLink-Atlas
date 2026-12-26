package rimlink;

import java.util.*;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.*;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.phys.AABB;
import net.minecraft.network.chat.Component;

/** Server thread only except for the published id snapshot and mode flag. */
final class Encounters {
    static final Map<Integer,AtlasBody> bodies=new HashMap<>();
    static volatile Map<Integer,Integer> ids=Map.of();
    static volatile CombatRules rules=CombatRules.DEFAULT;
    private static int serial,lastReply;
    private static final ArrayDeque<Hit> outgoing=new ArrayDeque<>();
    private record Hit(int seq,long at,int target,String from,int amount,boolean shot){}
    static void clear(){
        for(var b:bodies.values())if(!b.isRemoved())b.discard();
        bodies.clear();ids=Map.of();outgoing.clear();
    }
    static void reset(){clear();rules=CombatRules.DEFAULT;serial=lastReply=0;}
    static void configure(CombatRules next){
        var prior=rules;
        if(!prior.peer().equals(next.peer())||!next.enabled()&&prior.enabled()){
            outgoing.clear();
            if(!prior.peer().equals(next.peer()))lastReply=0;
        }
        if(prior.open()!=next.open()||prior.enabled()!=next.enabled()||!prior.peer().equals(next.peer())){
            outgoing.removeIf(h->h.from.equals("player"));
            if("attack".equals(Atlas.verb)){Atlas.order=Atlas.verb="-";Atlas.arg=0;}
        }
        rules=next;
    }
    static boolean live(){
        var f=Atlas.frame;
        return Atlas.active&&Atlas.visible&&f!=null&&System.currentTimeMillis()-f.stamp()<2800;
    }
    static void update(ServerLevel l,ServerPlayer p){
        if(!live()||!p.isAlive()||Math.abs(p.getY()-150)>8){clear();return;}
        Set<Integer> seen=new HashSet<>();
        Map<Integer,Integer> active=new HashMap<>();
        for(var a:Atlas.frame.actors()){
            double x=a.x()+17.5,z=a.z()-7.5,y=150.02;
            if(!WorldSurface.bounds.contains(a.x(),a.z())||Math.hypot(x-p.getX(),z-p.getZ())>36||seen.size()>=48)continue;
            var pos=BlockPos.containing(x,y,z);
            if(!l.hasChunkAt(pos)||l.getBlockState(pos.below()).isAir())continue;
            if(l.getBlockState(pos).isCollisionShapeFullBlock(l,pos))y++;
            EntityType<AtlasBody> type=(!a.look().person()||a.kind().equals("down")?AtlasBody.SMALL:AtlasBody.PERSON).get();
            var b=bodies.get(a.id());
            if(b==null||b.isRemoved()||b.getType()!=type){
                if(b!=null)b.discard();
                b=new AtlasBody(type,l);b.pawn=a;
                b.moveTo(x,y,z,0,0);
                if(!l.addFreshEntity(b))continue;
                bodies.put(a.id(),b);
            }
            b.pawn=a;
            b.setPos(x,y,z);
            b.setHealth(Math.max(1,b.getMaxHealth()*Math.clamp(a.hp(),0,100)/100f));
            seen.add(a.id());active.put(b.getId(),a.id());
        }
        bodies.entrySet().removeIf(e->{
            if(seen.contains(e.getKey()))return false;
            e.getValue().discard();return true;
        });
        ids=Map.copyOf(active);
    }
    static boolean hit(AtlasBody b,DamageSource source,float amount){
        if(b.level().isClientSide||b.pawn==null||!live()||!Float.isFinite(amount)||amount<=0)return false;
        if(!(source.getEntity() instanceof LivingEntity attacker)||attacker instanceof AtlasBody||!attacker.isAlive())return false;
        if(attacker instanceof ServerPlayer player){
            if(!rules.allows(b.pawn.side())){
                player.displayClientMessage(Component.literal(rules.blocked(b.pawn.side())),true);
                return false;
            }
        }else if(!rules.enabled()||!(attacker instanceof Mob)||b.pawn.kind().equals("down"))return false;
        boolean shot=source.getDirectEntity()!=attacker;
        long now=System.currentTimeMillis();
        if(now-b.lastHit<650||outgoing.size()>=24||attacker.distanceTo(b)>(shot?26:5)||!attacker.hasLineOfSight(b))return false;
        b.lastHit=now;
        int damage=Math.clamp(Math.round(amount*1.65f),1,16);
        String from=attacker instanceof ServerPlayer?"player":attacker.getUUID().toString();
        outgoing.add(new Hit(++serial,now,b.pawn.id(),from,damage,shot));
        b.level().broadcastEntityEvent(b,(byte)2);
        System.out.println("[Atlas] Incoming pawn hit #"+b.pawn.id()+" power="+damage);
        return true;
    }
    static void publish(StringBuilder out,ServerLevel level,ServerPlayer p){
        boolean enabled=rules.enabled()&&live()&&p.isAlive()&&Math.abs(p.getY()-150)<=5;
        out.append("B\t1\t").append(enabled?1:0).append('\t').append(lastReply).append('\n');
        out.append(rules.row(enabled));
        if(!enabled)outgoing.clear();
        if(Math.abs(p.getY()-150)>8)return;
        var mobs=level.getEntitiesOfClass(Mob.class,new AABB(p.getX()-38,147,p.getZ()-38,p.getX()+38,155,p.getZ()+38),
            m->!(m instanceof AtlasBody)&&m.isAlive()&&WorldSurface.bounds.contains(m.getX()-17.5,m.getZ()+7.5));
        mobs.sort(Comparator.comparingDouble(p::distanceToSqr));
        Set<UUID> present=new HashSet<>();
        for(Mob m:mobs){
            if(present.size()>=48)break;
            present.add(m.getUUID());
            boolean hostile=m instanceof Enemy;
            char role=hostile?'H':m instanceof Animal?'A':'N';
            out.append("M\t").append(m.getX()-17.5).append('\t').append(m.getZ()+7.5).append('\t').append(role)
                .append('\t').append(m.getUUID()).append('\t').append(Math.clamp((int)(100*m.getHealth()/m.getMaxHealth()),0,100))
                .append('\t').append(Atlas.encode(BuiltInRegistries.ENTITY_TYPE.getKey(m.getType()).getPath())).append('\n');
            if(m.getTarget() instanceof AtlasBody target&&(!enabled||target.pawn==null||target.pawn.kind().equals("down")))m.setTarget(null);
            if(!enabled||!hostile||m.getTarget()!=null&&m.getTarget().isAlive()||m.isNoAi())continue;
            AtlasBody best=null;
            double distance=10*10;
            for(var b:bodies.values()){
                if(!Set.of("draft","colonist","animal").contains(b.pawn.kind()))continue;
                double d=m.distanceToSqr(b);
                if(d<distance&&m.canAttack(b)&&m.hasLineOfSight(b)){best=b;distance=d;}
            }
            if(best!=null)m.setTarget(best);
        }
        long now=System.currentTimeMillis();
        outgoing.removeIf(h->{
            var body=bodies.get(h.target);
            if(now-h.at>2400||body==null)return true;
            return h.from.equals("player")?!rules.allows(body.pawn.side()):body.pawn.kind().equals("down");
        });
        for(Hit h:outgoing)out.append("H\t").append(h.seq).append('\t').append(h.at).append('\t').append(h.target)
            .append('\t').append(h.from).append('\t').append(h.amount).append('\t').append(h.shot?1:0).append('\n');
    }
    static void ack(int n){outgoing.removeIf(h->h.seq<=n);}
    static void strike(ServerLevel l,ServerPlayer player,String[] fields){
        if(fields.length!=7||!rules.enabled()||!live()||!player.isAlive())return;
        try {
            int n=Integer.parseInt(fields[1]);
            if(n<=lastReply)return;
            lastReply=n;
            if(Math.abs(System.currentTimeMillis()-Long.parseLong(fields[2]))>2400)return;
            AtlasBody from=bodies.get(Integer.parseInt(fields[3]));
            if(from==null||from.isRemoved()||from.pawn.kind().equals("down"))return;
            boolean hostile=from.pawn.kind().equals("enemy");
            Entity victim=fields[4].equals("player")?player:l.getEntity(UUID.fromString(fields[4]));
            if(!(victim instanceof LivingEntity v)||v instanceof AtlasBody||!v.isAlive()||!(v instanceof Mob||v==player))return;
            if(hostile?!(v==player||v instanceof Animal):!(v instanceof Enemy))return;
            boolean ranged=fields[6].equals("1")&&from.pawn.armed();
            if(from.distanceTo(v)>(ranged?15:3.6)||!from.hasLineOfSight(v)||Math.abs(v.getY()-150)>4)return;
            int amount=Math.clamp(Integer.parseInt(fields[5]),1,6);
            if(v.hurt(l.damageSources().mobAttack(from),amount)){
                if(v instanceof Mob mob&&mob instanceof Enemy&&mob.isAlive()&&mob.canAttack(from))mob.setTarget(from);
                from.swing(net.minecraft.world.InteractionHand.MAIN_HAND,true);
                System.out.println("[Atlas] Colony hit from #"+from.pawn.id()+" power="+amount+" remaining="+v.getHealth());
            }
        }catch(IllegalArgumentException ignored){}
    }
}
