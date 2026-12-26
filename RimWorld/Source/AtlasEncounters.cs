using System;
using System.Collections.Generic;
using System.Text;
using Verse;
using Verse.AI;
using RimWorld;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        sealed class Visitor {
            public IntVec3 cell;
            public string id, label;
            public char role;
            public int hp;
            public float x,z;
        }
        readonly Dictionary<string,Visitor> visitors=new Dictionary<string,Visitor>();
        readonly Dictionary<int,long> nextSwing=new Dictionary<int,long>();
        readonly List<KeyValuePair<long,string>> attacks=new List<KeyValuePair<long,string>>();
        bool combat;
        // Bits 0/1 allow friendly/neutral targets. Bit 2 separately permits downed targets.
        // All required bits must be present in this frame. Never scribed.
        const int DownOpen=4;
        int exposed;
        string fightPeer="";
        static int ReadExposure(string[] rows,string peer,bool active){
            int result=0;
            bool found=false,downFound=false;
            foreach(string row in rows){
                bool down=row.StartsWith("JD\t",StringComparison.Ordinal);
                if(!down&&!row.StartsWith("J\t",StringComparison.Ordinal))continue;
                string[] parts=row.Split('\t');
                if((down?downFound:found)||parts.Length!=4||parts[1]!="1"||parts[2]!=peer||peer.Length!=32||
                   parts[3].Length!=1||parts[3][0]<'0'||parts[3][0]>(down?'1':'3'))return -1;
                if(down)downFound=true;else found=true;
                result|=(parts[3][0]-'0')*(down?DownOpen:1);
            }
            if(downFound&&!found)return -1;
            return active?result:0;
        }
        static bool DownSide(char side){return side=='h'||side=='f'||side=='n';}
        static bool MayHit(bool active,int open,char side){
            if(!active||open<0||open>7)return false;
            if(DownSide(side)){
                if((open&DownOpen)==0)return false;
                side=Char.ToUpperInvariant(side);
            }
            return side=='H'||(side=='F'&&(open&1)!=0)||(side=='N'&&(open&2)!=0);
        }
        static char SideFor(bool down,bool own,bool hostile,bool allied){
            char team=own?'F':hostile?'H':allied?'F':'N';
            return down?Char.ToLowerInvariant(team):team;
        }
        char PawnSide(Pawn p){
            try{
                if(p==null||p.Dead)return 'X';
                Faction player=Faction.OfPlayer;
                if(player==null)return 'X';
                var faction=p.Faction;
                bool own=faction==player||p.IsColonist;
                return SideFor(p.Downed,own,p.HostileTo(player),!own&&faction!=null&&faction.RelationKindWith(player)==FactionRelationKind.Ally);
            }catch(Exception ex){WarnActor("target relation",ex);return 'X';}
        }
        bool PlayerMayHit(Pawn p){
            return MayHit(combat,exposed,PawnSide(p));
        }
        // Use the colony's current relation, not the one displayed when the player took aim.
        bool ImpactAllowed(bool player,char side,bool ranged,IntVec3 source,IntVec3 target){
            return combat&&(player?MayHit(combat,exposed,side):!DownSide(side))&&source.InHorDistOf(target,ranged?27:6);
        }
        static string SideRow(int id,char side){
            return "A\t"+id+"\t"+side+"\n";
        }
        int lastImpact,swingSerial;
        string selectedTarget;
        int fighter;
        long nextLure,nextChase;
        void ResetFights() {
            lastImpact=swingSerial=fighter=0;selectedTarget=null;combat=false;
            fightPeer=Guid.NewGuid().ToString("N");exposed=0;
            attacks.Clear();nextSwing.Clear();visitors.Clear();
        }
        static bool FreshBlow(int serial,int previous,long tick,long now,int damage){
            return serial>previous&&tick>=now-2400&&tick<=now+500&&damage>=1&&damage<=16;
        }
        void ReadVisitors(Map map,string[] rows){
            visitors.Clear();combat=false;exposed=0;
            for(int i=N+1;i<rows.Length;i++){
                var a=rows[i].Split('\t');
                if(a.Length==4&&a[0]=="B"&&a[1]=="1"){
                    combat=stopSeen==stopId&&a[2]=="1"&&playerHP>0&&Math.Abs(y-150)<=5&&PlayerCell(map).InBounds(map);
                    int ack;
                    if(Int32.TryParse(a[3],out ack)&&ack>=swingSerial&&ack<Int32.MaxValue-1){attacks.Clear();swingSerial=ack;}
                }
                Guid id;int hp;
                if(a.Length!=7||a[0]!="M"||a[3].Length!=1||"HAN".IndexOf(a[3][0])<0||visitors.Count>=48
                    ||!Guid.TryParseExact(a[4],"D",out id)||!Int32.TryParse(a[5],out hp)||hp<0||hp>100)continue;
                try{
                    float x=Real(a[1]),z=Real(a[2]);
                    var cell=new IntVec3(map.Center.x+(int)Math.Floor(x+.5f),0,map.Center.z-(int)Math.Floor(z+.5f));
                    if(!cell.InBounds(map)||cell.Fogged(map)||!cell.InHorDistOf(PlayerCell(map),56))continue;
                    visitors[a[4]]=new Visitor{x=x,z=z,cell=cell,id=a[4],role=a[3][0],hp=hp,label=Limit(Dec(a[6]),24)};
                }catch(FormatException){}
            }
            exposed=ReadExposure(rows,fightPeer,combat);
            if(exposed<0){combat=false;exposed=0;}
            if(!combat){attacks.Clear();selectedTarget=null;fighter=0;return;}
            visitors["player"]=new Visitor{id="player",label=name,cell=PlayerCell(map),hp=playerHP,role='P',x=dx,z=dz};
            long now=Now;
            attacks.RemoveAll(k=>now-k.Key>2000);
            int n=0;
            for(int i=N+1;i<rows.Length&&n<24;i++){
                if(!rows[i].StartsWith("H\t",StringComparison.Ordinal))continue;
                n++;
                var h=rows[i].Split('\t');int serial,pawnId,power;long time;
                if(h.Length!=7||(h[6]!="0"&&h[6]!="1")||!Int32.TryParse(h[1],out serial)||!Int64.TryParse(h[2],out time)
                    ||!Int32.TryParse(h[3],out pawnId)||!Int32.TryParse(h[5],out power)||!FreshBlow(serial,lastImpact,time,now,power))continue;
                lastImpact=serial;
                Visitor attacker;
                if(!visitors.TryGetValue(h[4],out attacker))continue;
                Pawn p=FindPawn(map,pawnId);
                bool player=attacker.role=='P';
                if(p==null||p.Dead||!p.Spawned||(!player&&p.Downed)||p.Position.Fogged(map)
                    ||!ImpactAllowed(player,PawnSide(p),h[6]=="1",attacker.cell,p.Position)
                    ||!GenSight.LineOfSight(p.Position,attacker.cell,map,true))continue;
                p.TakeDamage(new DamageInfo(h[6]=="1"?DamageDefOf.Bullet:DamageDefOf.Blunt,power));
                Log.Message("[Atlas] MC hit pawn #"+pawnId+" power="+power+" seq="+serial);
            }
        }
        void Meet(Map map){
            if(!PlayerCell(map).InBounds(map)||playerHP<1||Math.Abs(y-150)>5)return;
            long now=Now;
            bool lure=hand=="minecraft:wheat"||hand=="minecraft:carrot"||hand=="minecraft:apple";
            if(!combat&&!lure)return;
            if(nextSwing.Count>512)nextSwing.Clear();
            foreach(Pawn p in new List<Pawn>(map.mapPawns.AllPawnsSpawned)){
                if(p==null||!p.Spawned||p.DeadOrDowned||p.InMentalState||p.Position.Fogged(map)||!p.Position.InHorDistOf(PlayerCell(map),38))continue;
                bool enemy=p.HostileTo(Faction.OfPlayer);
                if(lure&&now>=nextLure&&!enemy&&p.RaceProps.Animal&&p.jobs!=null&&p.Awake()
                    &&p.Position.InHorDistOf(PlayerCell(map),8)&&!p.Position.InHorDistOf(PlayerCell(map),2)
                    &&p.RaceProps.CanEverEat(ThingDef.Named("RawCorn"))&&p.pather!=null&&!p.pather.Moving
                    &&(p.CurJobDef==JobDefOf.Wait_Wander||p.CurJobDef==JobDefOf.GotoWander)
                    &&PlayerCell(map).Standable(map)&&p.CanReach(PlayerCell(map),PathEndMode.Touch,Danger.None)){
                    p.jobs.StartJob(JobMaker.MakeJob(JobDefOf.Goto,PlayerCell(map)),JobCondition.InterruptForced);
                    nextLure=now+1600;
                }
                if(!combat||attacks.Count>=24||!p.Awake()||p.IsColonyMech&&!p.Drafted||p.WorkTagIsDisabled(WorkTags.Violent))continue;
                bool ally=p.IsColonistPlayerControlled||p.Faction==Faction.OfPlayer;
                if(!enemy&&!ally)continue;
                long next;
                if(nextSwing.TryGetValue(p.thingIDNumber,out next)&&next>now)continue;
                bool gun=p.equipment!=null&&p.equipment.Primary!=null&&p.equipment.Primary.def.IsRangedWeapon;
                float distance=gun?13.5f:2.4f;
                Visitor target=null;
                foreach(Visitor v in visitors.Values){
                    if(enemy?(v.role!='P'&&v.role!='A'):v.role!='H')continue;
                    float d=p.Position.DistanceTo(v.cell);
                    if(d>distance||!GenSight.LineOfSight(p.Position,v.cell,map,true))continue;
                    target=v;distance=d;
                    if(fighter==p.thingIDNumber&&v.id==selectedTarget)break;
                }
                if(target==null){
                    Visitor chosen;
                    if(p.thingIDNumber==fighter&&selectedTarget!=null&&visitors.TryGetValue(selectedTarget,out chosen)&&p.Drafted&&now>=nextChase){
                        Approach(map,p,chosen);nextChase=now+1400;
                    }
                    continue;
                }
                int power=gun?5:p.equipment!=null&&p.equipment.Primary!=null?4:2;
                nextSwing[p.thingIDNumber]=now+(gun?1650:1200);
                string action="F\t"+(++swingSerial)+"\t"+now+"\t"+p.thingIDNumber+"\t"+target.id+"\t"+power+"\t"+(gun?1:0)+"\n";
                attacks.Add(new KeyValuePair<long,string>(now,action));
            }
        }
        void Approach(Map map,Pawn p,Visitor target){
            if(!combat||target.role!='H'||!p.IsColonistPlayerControlled||p.DeadOrDowned||p.InMentalState||p.drafter==null
                ||p.jobs==null||p.WorkTagIsDisabled(WorkTags.Violent))return;
            for(int i=1;i<=8;i++){
                IntVec3 c=target.cell+GenRadial.RadialPattern[i];
                if(!c.InBounds(map)||!c.Standable(map)||!p.CanReach(c,PathEndMode.OnCell,Danger.Some))continue;
                p.drafter.Drafted=true;
                if(p.jobs.TryTakeOrderedJob(JobMaker.MakeJob(JobDefOf.Goto,c))){
                    fighter=p.thingIDNumber;selectedTarget=target.id;nextChase=Now+1400;
                }
                return;
            }
        }
        void AppendCombat(StringBuilder b){
            b.Append("B\t").Append(lastImpact).Append('\n');
            b.Append("J\t1\t").Append(fightPeer).Append('\t').Append(combat?(exposed&3):0).Append('\n');
            b.Append("JD\t1\t").Append(fightPeer).Append('\t').Append(combat&&(exposed&DownOpen)!=0?1:0).Append('\n');
            if(combat)foreach(var attack in attacks)b.Append(attack.Value);
        }
    }
}
