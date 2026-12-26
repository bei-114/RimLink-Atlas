using System;
using System.Collections.Generic;
using System.IO;
using System.Globalization;
using System.Text;
using Verse;
using Verse.AI;
using RimWorld;
using UnityEngine;

namespace MinecraftRimLink
{
    // Grid origin is the center cell. Minecraft south is negative RimWorld z.
    internal sealed partial class Atlas
    {
        string Channel;
        const int R=16, N=33, Count=N*N;
        static readonly CultureInfo Inv=CultureInfo.InvariantCulture;
        static long Now {get {return DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();}}
        readonly string[] prior=new string[Count];
        readonly char[] floors=new char[Count], objects=new char[Count];
        readonly int[] owned=new int[Count];
        readonly Dictionary<string,char> aliases=new Dictionary<string,char>(StringComparer.Ordinal);
        readonly List<string> edits=new List<string>();
        readonly List<string[]> mobs=new List<string[]>();
        string session="", lastOrder="-", reply="Ready", error="", folder;
        int viewY=149;
        string preview="",name="", hand="", weather="", cells="";
        int seen, version, sent, painted, spawned, blocked, hour, playerHP, y, followers, cursor, editsSent;
        long last, lastStrike;
        float dx,dz,yaw;
        bool active, climate;
        int Index(int x,int z){return (z+R)*N+x+R;}
        IntVec3 Pos(Map m,int i){return new IntVec3(m.Center.x+i%N-R,0,m.Center.z-(i/N-R));}
        IntVec3 PlayerCell(Map m){return new IntVec3(m.Center.x+(int)Math.Floor(dx+.5f),0,m.Center.z-(int)Math.Floor(dz+.5f));}
        static int Num(string n){return Int32.Parse(n,Inv);}
        static string Enc(string value){return Convert.ToBase64String(Encoding.UTF8.GetBytes(String.IsNullOrEmpty(value)?"-":value));}
        static string Dec(string value){return Encoding.UTF8.GetString(Convert.FromBase64String(value)).Replace("<","").Replace(">","");}
        static float Real(string s){float f=Single.Parse(s,Inv);if(Single.IsNaN(f)||Single.IsInfinity(f)||Math.Abs(f)>100000)throw new FormatException(); return f;}
        static string F(float f){return f.ToString("0.00",Inv);}
        static int RGB(Color c){return ((int)(255*Math.Min(1f,Math.Max(c.r,0)))<<16) | ((int)(255*Math.Min(1f,Math.Max(c.g,0)))<<8) | (int)(255*Math.Min(1f,Math.Max(c.b,0)));}
        internal void Expose()
        {
            // Identity of generated structures is saved, so a replacement is never
            // removed just because it occupies a previously mirrored coordinate.
            ExposeWorld();
            ExposeLoot();
            string data="";
            if (Scribe.mode==LoadSaveMode.Saving)
            {
                StringBuilder text=new StringBuilder();
                for(int i=0;i<Count;i++)if(prior[i]!=null)
                    text.Append(i).Append(',').Append(owned[i]).Append(',').Append(prior[i]).Append(',').Append(floors[i]).Append(objects[i]).Append(';');
                data=text.ToString();
            }
            Scribe_Values.Look(ref data,"rimLinkAtlasGrid","",false);
            Scribe_Values.Look(ref lastOrder,"rimLinkAtlasLastOrder","-",false);
            if (Scribe.mode==LoadSaveMode.LoadingVars && !String.IsNullOrEmpty(data))
                foreach (string item in data.Split(';')) {
                    string[] row=item.Split(',');int i,id;
                    if(row.Length!=4 || !Int32.TryParse(row[0],out i)||i<0||i>=Count||!Int32.TryParse(row[1],out id)||row[2].Length!=3||row[3].Length!=2)continue;
                    owned[i]=id;prior[i]=row[2];floors[i]=row[3][0];objects[i]=row[3][1];
                }
        }
        bool Enabled(RimLinkGameComponent component)
        {
            var mod=RimLinkMod.Instance;
            string id=component.BoundChannel;
            if(id==null||id.Length!=16||!id.StartsWith("rimlink-atlas-",StringComparison.Ordinal)||id[14]<'0'||id[14]>'9'||id[15]<'0'||id[15]>'9')return false;
            if(mod==null||!mod.Settings.Enabled||mod.Settings.Channel!=id||Environment.GetEnvironmentVariable("RIMLINK_ATLAS")!="1")return false;
            if(Channel!=null&&Channel!=id)return false;
            Channel=id;
            string dir=Environment.GetEnvironmentVariable("RIMLINK_ATLAS_DATA");
            return !String.IsNullOrEmpty(dir) && String.Equals(Path.GetFullPath(dir).TrimEnd('\\','/'),Path.GetFullPath(GenFilePaths.SaveDataFolderPath).TrimEnd('\\','/'),StringComparison.OrdinalIgnoreCase);
        }
        internal void Tick(RimLinkGameComponent component)
        {
            try {
                if(!Enabled(component)){active=false;return;}
                Map map=component.ChooseMap();
                if(map==null)return;
                if(folder==null) {
                    string config=Path.Combine(Path.GetDirectoryName(Protocol.RootDirectory()),"atlas-defs.tsv");
                    if(File.Exists(config))foreach(string line in File.ReadAllLines(config)){
                        if(line.StartsWith("#")||String.IsNullOrWhiteSpace(line))continue;
                        string[] pair=line.Split('\t');
                        if(pair.Length!=2 || pair[1].Length!=1 || !"gsbrpwdf~WDTCL".Contains(pair[1]))throw new InvalidDataException("Invalid atlas-defs.tsv");
                        aliases[pair[0]]=pair[1][0];
                    }
                    LoadVisualGenes();
                    folder=Path.Combine(Protocol.ChannelDirectory(Channel),"atlas");
                }
                string path=Path.Combine(folder,"mc.frame");
                if(!File.Exists(path))return;
                string[] rows;
                using(var file=new FileStream(path,FileMode.Open,FileAccess.Read,FileShare.ReadWrite|FileShare.Delete)) {
                    if(file.Length>98304)return;
                    using(var reader=new StreamReader(file,Encoding.UTF8))rows=reader.ReadToEnd().Split('\n');
                }
                if(rows.Length<N+2)return;
                string[] h=rows[0].Split('\t');
                if(h.Length!=18||h[0]!="MC1"||Math.Abs(Now-Int64.Parse(h[1],Inv))>5000)return;
                Guid token;
                if(!Guid.TryParseExact(h[2],"D",out token))return;
                if(session!=h[2]){
                    lootHistory.Clear();lootRows="";ResetFights();ResetClimate();ResetPower();ResetRoofs();ResetLink();
                    ResetAnimals();ResetProduction();ResetPlans();session=h[2];version=Num(h[13]);seen=sent=followers=0;edits.Clear();
                    Log.Message("[Atlas] Connected map="+map.uniqueID+" size="+map.Size.x+"x"+map.Size.z+" mappings="+aliases.Count+" session="+session);
                }
                if(Num(h[3])<=seen)return;
                for(int i=1;i<=N;i++)if(rows[i].Length!=N*3)return;
                seen=Num(h[3]); last=Now;active=true;
                dx=Real(h[4]);dz=Real(h[5]);yaw=Real(h[6]);playerHP=Num(h[7]);
                hour=(Num(h[8])/1000+6)%24;weather=h[9];climate=h[14]=="1";y=Num(h[15]);
                name=Dec(h[16]);hand=Dec(h[17]);
                cells=String.Join("",rows,1,N);
                mobs.Clear();preview=cells;viewY=149;
                string views=null;
                for(int i=N+1;i<rows.Length && mobs.Count<32;i++){
                    var m=rows[i].Split('\t');if(m.Length==3 && m[0]=="S" && m[2].Length==Count*3){preview=m[2];viewY=Num(m[1]);}
                    if(m.Length==3 && m[0]=="V" && m[1]=="1")views=m[2];
                    if(m.Length==4&&m[0]=="M"&&Math.Abs(Real(m[1]))<=17&&Math.Abs(Real(m[2]))<=17)mobs.Add(m);
                }
                RequestPortraits(views);
                if(sent!=0 && Num(h[13])>=sent){edits.RemoveRange(0,editsSent);sent=0;}
                ReadWorld(map,rows);
                component.ReadChestStatus(rows);
                ReadLink(map,rows);
                ReadPlans(rows);
                ReadProduction(map,rows);
                ReadRoofs(rows);
                ReadPower(map,rows);
                try{ReadVisitors(map,rows);Meet(map);}catch(Exception ex){WarnActor("encounter",ex);}
                SyncCells(map);
                try{ReadLoot(map,rows);}catch(Exception ex){lootRows="";WarnActor("loot preview",ex);}
                try{ReadCare(map,rows);}catch(Exception ex){careRow="";WarnActor("interaction preview",ex);}
                if(Environment.GetEnvironmentVariable("RIMLINK_ATLAS_PROBE")=="1" && painted>100)Probe(map);
                ReadClimate(map,rows,Int64.Parse(h[1]));
                if(h[10]!="-"&&h[10]!=lastOrder&&Guid.TryParseExact(h[10],"D",out token)){
                    lastOrder=h[10];
                    try{reply=Order(map,h[11],Num(h[12]));}catch(Exception ex){reply="Order refused: "+ex.Message;}
                    Log.Message("[Atlas] Order "+h[11]+" #"+h[12]+" "+reply);
                }
                if(followers!=0 && Find.TickManager.TicksGame%60<15)try{Follow(map);}catch(Exception e){followers=0;WarnActor("follow",e);}
                Publish(map);
                error="";
            } catch(IOException) { /* coalesced frames, retry at next tick */ }
            catch(Exception ex) {
                if(error!=ex.Message){error=ex.Message;Log.Warning("[Atlas] Paused frame "+ex);}
            }
        }
        void Publish(Map map)
        {
            version++;
            var b=new StringBuilder();
            b.Append("RW1\t").Append(Now).Append('\t').Append(session).Append('\t').Append(version).Append('\t').Append(lastOrder)
                .Append('\t').Append(Enc(reply)).Append('\t').Append(Enc(map.weatherManager.curWeather.defName)).Append('\t').Append(GenLocalDate.HourOfDay(map)).Append('\n');
            b.Append(regions);
            AppendCombat(b);
            AppendClimate(b,map);
            AddActors(b,map);
            AppendLink(b,map);
            if(linked)b.Append(careRow);
            AppendRoofs(b,map);
            AppendPower(b,map);
            AppendProduction(b,map);
            AppendPlans(b,map);
            if(sent==0 && edits.Count>0) {sent=version; editsSent=Math.Min(64,edits.Count);}
            if(sent!=0)for(int i=0;i<editsSent;i++)b.Append(edits[i]);
            if(linked&&lootRows.Length>0)b.Append(lootRows);
            string tmp=Path.Combine(folder,"rw.next");
            File.WriteAllText(tmp,b.ToString(),new UTF8Encoding(false));
            string destination=Path.Combine(folder,"rw.frame");
            try {File.Move(tmp,destination,true);}
            catch(UnauthorizedAccessException){
                // A short-lived Windows reader can deny delete sharing on the previous frame.
                System.Threading.Thread.Sleep(1);
                File.Move(tmp,destination,true);
            }
        }
        Pawn FindPawn(Map m,int id) {
            foreach(Pawn p in m.mapPawns.AllPawnsSpawned)if(p.thingIDNumber==id)return p;
            return null;
        }
        bool Move(Map m,Pawn p,int offset) {
            if(p==null||p.drafter==null||!p.IsColonistPlayerControlled||p.DeadOrDowned||p.InMentalState||p.jobs==null)return false;
            var goal=PlayerCell(m);
            for(int k=0;k<64;k++){
                IntVec3 c=goal+GenRadial.RadialPattern[(k+offset)%64];
                if(!c.InBounds(m)||!c.Standable(m)||c.Fogged(m)||!p.CanReach(c,PathEndMode.OnCell,Danger.Some))continue;
                p.drafter.Drafted=true;
                return p.jobs.TryTakeOrderedJob(JobMaker.MakeJob(JobDefOf.Goto,c));
            }
            return false;
        }
        void Follow(Map m) {
            var p=FindPawn(m,followers);
            if(p==null||p.DeadOrDowned||!p.Drafted||p.pather==null){followers=0;return;}
            if(!p.Position.InHorDistOf(PlayerCell(m),3f) && !p.pather.Moving)Move(m,p,1);
        }
        string Order(Map m,string action,int id) {
            if(!PlayerCell(m).InBounds(m)||playerHP<1)return "Outside the active grid";
            if(action.StartsWith("plan,",StringComparison.Ordinal))return PlanOrder(m,action);
            if(action.StartsWith("animal,",StringComparison.Ordinal))return AnimalOrder(m,action,id);
            if(action.StartsWith("roof,",StringComparison.Ordinal))return RoofOrder(m,action);
            if(action.StartsWith("work,",StringComparison.Ordinal))return WorkOrder(m,action);
            if(action=="rally"){
                int done=0;followers=0;
                foreach(Pawn q in new List<Pawn>(m.mapPawns.FreeColonistsSpawned))try{if(Move(m,q,done+1))done++;}catch(Exception e){WarnActor("rally",e);}
                return "Rally: "+done+" drafted and moving";
            }
            if(action=="rescue")return RescueOrder(m,id);
            Pawn p=FindPawn(m,id);
            if(p==null||p.Dead||p.Downed&&action!="attack")return "Unit unavailable";
            if(action=="attack") {
                if(!PlayerMayHit(p))return "Target protected or combat disabled";
                if(!p.Spawned||p.Position.Fogged(m)||!GenSight.LineOfSight(p.Position,PlayerCell(m),m,true)||!p.Position.InHorDistOf(PlayerCell(m),3)||Now-lastStrike<1200||Math.Abs(y-150)>2||!hand.EndsWith("_sword"))return "Need sword, clear line of sight, range 3 and cooldown";
                lastStrike=Now;
                p.TakeDamage(new DamageInfo(DamageDefOf.Cut,8f));
                return "Melee hit #"+id;
            }
            if(!p.IsColonistPlayerControlled||p.drafter==null||p.InMentalState||(action=="guard"&&p.jobs==null))return "Cannot control this pawn";
            if(followers==id)followers=0;
            if(fighter==id){fighter=0;selectedTarget=null;}
            if(action.StartsWith("point,",StringComparison.Ordinal)){
                string[] parts=action.Split(',');
                if(parts.Length!=3)return "Invalid destination";
                var c=new IntVec3(m.Center.x+Num(parts[1]),0,m.Center.z-Num(parts[2]));
                if(!c.InBounds(m)||!c.Standable(m)||c.Fogged(m)||!c.InHorDistOf(PlayerCell(m),21)||!p.CanReach(c,PathEndMode.OnCell,Danger.Some))return "No path";
                p.drafter.Drafted=true;
                return p.jobs.TryTakeOrderedJob(JobMaker.MakeJob(JobDefOf.Goto,c))?"Move accepted":"Move refused";
            }else if(action=="move"||action=="follow"){
                if(!Move(m,p,action=="follow"?1:0))return "No path";
                if(action=="follow")followers=id;
            } else if(action=="draft"||action=="release"||action=="guard") {
                p.drafter.Drafted=action!="release";
                if(action=="guard" && p.jobs!=null)p.jobs.TryTakeOrderedJob(JobMaker.MakeJob(JobDefOf.Goto,p.Position));
            } else return "Unknown action";
            return action+" #"+id+" OK";
        }
    }
}
