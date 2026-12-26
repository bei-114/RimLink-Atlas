package rimlink;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;

import static rimlink.CombatRules.Side.*;

public final class CombatTest {
    private static final String PEER="0123456789abcdef0123456789abcdef";
    private static final String ACK="J\t1\t"+PEER+"\t";
    private static final String DOWN="JD\t1\t"+PEER+"\t";
    private static void require(boolean test,String message){
        if(!test)throw new AssertionError(message);
    }
    private static CombatRules request(int mask){
        var r=CombatRules.DEFAULT.receive(new String[]{ACK+"0",DOWN+"0"}).combat(true);
        if((mask&1)!=0)r=r.protect("ally","off");
        if((mask&2)!=0)r=r.protect("neutral","off");
        if((mask&4)!=0)r=r.protect("down","off");
        return r;
    }
    private static String[] sample(int mask){
        return new String[]{ACK+(mask&3),DOWN+(mask>>2),"A\t1\tF","A\t2\tN","A\t3\tH","A\t4\tX",
                "A\t5\tf","A\t6\tn","A\t7\th"};
    }
    private static void checkReply(int mask,String[] lines){
        var waiting=request(mask);
        require(!waiting.allows(FRIEND)&&!waiting.allows(NEUTRAL)&&!waiting.allows(DOWN_HOSTILE)
                &&!waiting.allows(DOWN_FRIEND)&&!waiting.allows(DOWN_NEUTRAL),"Opening before colony confirmation");
        var r=waiting.receive(lines);
        require(r.enabled()&&r.downSupported()&&r.open()==mask&&r.echoed()==mask,"Acknowledgment differs");
        var teams=CombatRules.sides(lines);
        require(r.side(teams,1,"animal")==FRIEND&&r.side(teams,2,"animal")==NEUTRAL,"Pet and wildlife confused");
        require(r.side(teams,1,"visitor")==FRIEND&&r.side(teams,2,"visitor")==NEUTRAL,"Visitors and allies confused");
        require(r.side(teams,3,"enemy")==HOSTILE&&r.side(teams,4,"down")==LOCKED,"Hostile or missing relation");
        require(r.side(teams,1,"down")==LOCKED&&r.side(teams,7,"enemy")==LOCKED&&r.side(teams,8,"colonist")==LOCKED,"Missing or conflicting state");
        require(r.side(teams,5,"down")==DOWN_FRIEND&&r.side(teams,6,"down")==DOWN_NEUTRAL&&r.side(teams,7,"down")==DOWN_HOSTILE,"Downed allegiance");
        boolean friendly=(mask&1)!=0,neutral=(mask&2)!=0,down=(mask&4)!=0;
        require(r.allows(FRIEND)==friendly&&r.allows(NEUTRAL)==neutral&&r.allows(HOSTILE)&&!r.allows(LOCKED),"Standing damage differs");
        require(r.allows(DOWN_FRIEND)==(friendly&&down)&&r.allows(DOWN_NEUTRAL)==(neutral&&down)
                &&r.allows(DOWN_HOSTILE)==down,"Downed protection leaked");
        var restored=r.protect("down","on").receive(lines);
        require(!restored.allows(DOWN_HOSTILE)&&!restored.allows(DOWN_FRIEND)&&!restored.allows(DOWN_NEUTRAL)
                &&restored.allows(FRIEND)==friendly&&restored.allows(NEUTRAL)==neutral,"Down-only reset");
        var safe=r.protect("all","on").receive(lines);
        require(!safe.allows(FRIEND)&&!safe.allows(NEUTRAL)&&!safe.allows(DOWN_HOSTILE)&&safe.allows(HOSTILE),"Old echo undid protection");
        var off=r.combat(false);
        require(!off.allows(HOSTILE)&&!off.allows(FRIEND)&&!off.allows(NEUTRAL)&&!off.allows(DOWN_HOSTILE)&&off.open()==0,"Master switch");
        require(!off.combat(true).receive(lines).allows(DOWN_HOSTILE)&&!off.combat(true).receive(lines).allows(FRIEND),"Re-enable allowed an old impact");
        var fresh=r.receive(new String[]{"J\t1\tffffffffffffffffffffffffffffffff\t3","JD\t1\tffffffffffffffffffffffffffffffff\t1"});
        require(!fresh.enabled()&&fresh.open()==0&&fresh.echoed()==0,"Colony reload");
        require(r.row(false).equals(ACK+"0\n"+DOWN+"0\n"),"Inactive connection grants damage");
        for(int reply=0;reply<8;reply++){
            var partial=waiting.receive(sample(reply));
            require(partial.allows(DOWN_HOSTILE)==(down&&(reply&4)!=0)
                    &&partial.allows(DOWN_FRIEND)==(down&&friendly&&(reply&5)==5)
                    &&partial.allows(DOWN_NEUTRAL)==(down&&neutral&&(reply&6)==6),"Incomplete permission echo");
        }
    }
    static void check(){
        var both=request(3).receive(sample(3));
        var justNeutral=both.protect("ally","on");
        var justFriendly=both.protect("neutral","on");
        require(justNeutral.allows(NEUTRAL)&&!justNeutral.allows(FRIEND),"Friendly switch leaked");
        require(justFriendly.allows(FRIEND)&&!justFriendly.allows(NEUTRAL),"Neutral switch leaked");
        require(!both.receive(new String[0]).enabled(),"Missing peer");
        var all=both.protect("all","off").receive(sample(7));
        require(all.allows(DOWN_FRIEND)&&all.allows(DOWN_NEUTRAL)&&all.allows(DOWN_HOSTILE),"All toggle");
        var legacy=all.receive(new String[]{ACK+"3"});
        require(!legacy.downSupported()&&legacy.open()==3&&!legacy.allows(DOWN_HOSTILE)&&legacy.allows(FRIEND)
            &&legacy.row(true).equals(ACK+"3\n")&&!legacy.receive(sample(7)).allows(DOWN_HOSTILE),"Old colony retained downed permission");
        try{legacy.protect("down","off");throw new AssertionError("Legacy opt-out");}catch(IllegalStateException expected){}
        var fallback=CombatRules.DEFAULT.combat(true);
        require(fallback.side(java.util.Map.of(),1,"animal")==LOCKED&&fallback.side(java.util.Map.of(),3,"enemy")==HOSTILE,"Old DLL fallback");
        try{fallback.protect("ally","off");throw new AssertionError("Old DLL opt-out");}
        catch(IllegalStateException expected){}
        require(both.side(CombatRules.sides(new String[]{"A\t1\tH","A\t1\tN"}),1,"enemy")==LOCKED,"Ambiguous relation");
        require(all.side(CombatRules.sides(new String[]{"A\t1\th","A\t1\tf"}),1,"down")==LOCKED,"Ambiguous downed relation");
        for(String bad:List.of("J\t2\t"+PEER+"\t3",ACK+"+3",ACK+"4","J\t1\tbad\t3",ACK+"3\tmore")){
            require(!both.receive(new String[]{bad}).enabled(),"Malformed flag");
        }
        for(String bad:List.of("JD\t2\t"+PEER+"\t1",DOWN+"+1",DOWN+"2",DOWN+"1\tmore","JD\t1\tffffffffffffffffffffffffffffffff\t1")){
            require(!all.receive(new String[]{ACK+"3",bad}).enabled(),"Malformed downed flag");
        }
        require(!both.receive(new String[]{ACK+"3",ACK+"3"}).enabled(),"Duplicate setting");
        require(!all.receive(new String[]{ACK+"3",DOWN+"1",DOWN+"1"}).enabled(),"Duplicate downed setting");
        require(!all.receive(new String[]{DOWN+"1"}).enabled(),"Orphan downed setting");
        require(both.blocked(DOWN_HOSTILE).contains("倒地")&&request(4).blocked(DOWN_FRIEND).contains("友方"),"Protection hints");
        for(int mask=0;mask<8;mask++)checkReply(mask,sample(mask));
    }
    public static void main(String[] args){
        check();
        if(args.length==0){
            for(int mask=0;mask<8;mask++)
                System.out.println(Base64.getEncoder().encodeToString(request(mask).row(true).getBytes(StandardCharsets.UTF_8)));
        }else{
            require(args.length==8,"Expected 8 replies from RimWorld");
            for(int mask=0;mask<8;mask++){
                String decoded=new String(Base64.getDecoder().decode(args[mask]),StandardCharsets.UTF_8);
                checkReply(mask,decoded.split("\n"));
                System.out.println("PASS Java -> CLR -> Java mask="+mask);
            }
        }
    }
}
