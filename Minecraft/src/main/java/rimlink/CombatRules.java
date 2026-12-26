package rimlink;

import java.util.HashMap;
import java.util.Map;

/** Player damage only. Each required bit needs a local request and an echo from the same colony. */
record CombatRules(boolean enabled, int open, String peer, int echoed, boolean downSupported) {
    static final int DOWN=4;
    static final CombatRules DEFAULT=new CombatRules(false,0,"",0,false);
    enum Side {
        FRIEND(1,"友方"), NEUTRAL(2,"中立"), HOSTILE(0,"敌对"), LOCKED(0,"受保护"),
        DOWN_FRIEND(DOWN|1,"倒地友方"), DOWN_NEUTRAL(DOWN|2,"倒地中立"), DOWN_HOSTILE(DOWN,"倒地敌人");
        final int bit;
        final String label;
        Side(int bit,String label){this.bit=bit;this.label=label;}
        boolean down(){return (bit&DOWN)!=0;}
    }
    CombatRules {
        if(open<0||open>(downSupported?7:3)||(echoed&~open)!=0||(!enabled&&open!=0)||peer.isEmpty()&&(open!=0||downSupported))
            throw new IllegalArgumentException("Invalid combat settings");
    }
    boolean allows(Side side){
        return enabled && side!=Side.LOCKED && (open&echoed&side.bit)==side.bit;
    }
    String blocked(Side side){
        if(!enabled)return "跨界战斗已关闭";
        if(side==Side.LOCKED)return "目标状态或阵营无法确认，无法攻击";
        int missing=side.bit&~open;
        if(missing!=0){
            String group=(missing&DOWN)!=0?(missing==5?"倒地和友方":missing==6?"倒地和中立":"倒地"):
                (missing&1)!=0?"友方":"中立";
            return group+"保护已开启，可在 V → 战斗设置中调整";
        }
        return "等待 RimWorld 确认战斗设置";
    }
    String status(int bit){return (open&bit)==0?"已开启":(echoed&bit)==0?"等待确认":"已关闭";}
    String summary(){
        return "友方保护"+((open&1)==0?"开":"关")+"  中立保护"+((open&2)==0?"开":"关")
            +"  倒地保护"+((open&DOWN)==0?"开":"关")+(open==echoed?"":" · 等待确认");
    }
    CombatRules combat(boolean on){
        return enabled==on?this:new CombatRules(on,0,peer,0,downSupported);
    }
    CombatRules protect(String scope,String value){
        int mask=switch(scope){
            case "ally","friendly" -> 1;
            case "neutral" -> 2;
            case "down","downed" -> DOWN;
            case "all" -> downSupported?7:3;
            default -> throw new IllegalArgumentException("protect ally|neutral|down|all on|off");
        };
        if(!value.equals("on")&&!value.equals("off"))throw new IllegalArgumentException("protect ally|neutral|down|all on|off");
        if(value.equals("off")){
            if(!enabled)throw new IllegalStateException("请先开启跨界战斗");
            if(peer.isEmpty())throw new IllegalStateException("请连接支持独立保护设置的 RimWorld 端");
            if(mask==DOWN&&!downSupported)throw new IllegalStateException("更新 RimWorld 端后才能关闭倒地保护");
        }
        int next=value.equals("on")?open&~mask:open|mask;
        return new CombatRules(enabled,next,peer,echoed&next,downSupported);
    }
    String row(boolean active){
        if(peer.isEmpty())return "";
        int bits=enabled&&active?open:0;
        // Keep J/1 identical for clients with the two older protection switches.
        return "J\t1\t"+peer+"\t"+(bits&3)+"\n"+(downSupported?"JD\t1\t"+peer+"\t"+((bits&DOWN)==0?0:1)+"\n":"");
    }
    CombatRules receive(String[] lines){
        String token="",downPeer="";int accepted=0;
        for(String line:lines){
            boolean down=line.startsWith("JD\t");
            if(!down&&!line.startsWith("J\t"))continue;
            String[] a=line.split("\t",-1);
            if(a.length!=4||!a[1].equals("1")||!a[2].matches("[0-9a-f]{32}")||!a[3].matches(down?"[01]":"[0-3]"))
                return DEFAULT;
            if(down){
                if(!downPeer.isEmpty())return DEFAULT;
                downPeer=a[2];accepted|=(a[3].charAt(0)-'0')*DOWN;
            }else{
                if(!token.isEmpty())return DEFAULT;
                token=a[2];accepted|=a[3].charAt(0)-'0';
            }
        }
        boolean supported=!downPeer.isEmpty();
        if(supported&&!downPeer.equals(token))return DEFAULT;
        if(!peer.equals(token))return new CombatRules(false,0,token,0,supported);
        int next=supported?open:open&3;
        return new CombatRules(enabled,next,peer,accepted&next,supported);
    }
    static Map<Integer,Side> sides(String[] lines){
        Map<Integer,Side> result=new HashMap<>();
        for(String line:lines){
            if(!line.startsWith("A\t"))continue;
            String[] t=line.split("\t",-1);
            if(t.length<2)continue;
            try{
                int id=Integer.parseInt(t[1]);if(id<=0)continue;
                Side side=t.length!=3?Side.LOCKED:switch(t[2]){
                    case "F"->Side.FRIEND;
                    case "N"->Side.NEUTRAL;
                    case "H"->Side.HOSTILE;
                    case "f"->Side.DOWN_FRIEND;
                    case "n"->Side.DOWN_NEUTRAL;
                    case "h"->Side.DOWN_HOSTILE;
                    default->Side.LOCKED;
                };
                result.merge(id,side,(a,b)->Side.LOCKED);
            }catch(NumberFormatException ignored){}
        }
        return result;
    }
    Side side(Map<Integer,Side> sides,int id,String kind){
        if(peer.isEmpty())return kind.equals("enemy")?Side.HOSTILE:Side.LOCKED;
        Side side=sides.getOrDefault(id,Side.LOCKED);
        if(side.down()!=kind.equals("down")||side.down()&&!downSupported)return Side.LOCKED;
        return side;
    }
}
