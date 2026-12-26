using System;
using System.IO;
using System.Text;
using System.Reflection;
using System.Collections.Generic;
using System.Runtime.CompilerServices;
using Verse;
using RimWorld;

static class CareTest {
    const BindingFlags flags=BindingFlags.Instance|BindingFlags.Public|BindingFlags.Static|BindingFlags.NonPublic;
    const string Peer="123456789abcdef0123456789abcdef0";
    const long Now=1900000000000L;
    static Type atlas;
    static object bridge;
    static int checks;
    static void Check(bool value,string why){
        if(!value)throw new Exception("FAIL "+why);
        checks++;
    }
    static object Run(string name,params object[] args){return atlas.GetMethod(name,flags).Invoke(bridge,args);}
    static object Parse(string row){return Run("ParseContact",row,Peer,Now,true);}
    static T Blank<T>() {return (T)RuntimeHelpers.GetUninitializedObject(typeof(T));}
    // Fake only the wound's game callbacks. Production selection, budgets, nutrition and dispatch run in the DLL.
    sealed class Wound:Hediff_Injury {
        public float points,blood;
        public bool bandaged;
        public override bool Visible{get{return true;}}
        public override float Severity{get{return points;}set{points=value;}}
        public override float BleedRate{get{return blood;}}
        public override bool TendableNow(bool ignoreTimer){return !bandaged;}
        public override void Tended(float amount,float max,int batch){
            bandaged=true;
            foreach(var c in comps)if(c is HediffComp_TendDuration)((HediffComp_TendDuration)c).tendTicksLeft=500;
        }
        public override void Heal(float amount){points=Math.Max(0,points-amount);}
    }
    sealed class Food:Need_Food {
        public Food(Pawn p):base(p){}
        public float value;
        public override float MaxLevel{get{return 2;}}
        public override float CurLevel{get{return value;}set{this.value=value;}}
    }
    sealed class BloodLoss:Hediff {
        float remaining;
        public override float Severity{get{return remaining;}set{remaining=value;}}
    }
    sealed class Crop:Plant {
        public float amount;
        public override float Growth{get{return amount;}set{amount=value;}}
    }
    static Wound Injury(float amount,float blood,bool scar){
        var w=Blank<Wound>();w.points=amount;w.blood=blood;
        w.def=Blank<HediffDef>();w.comps=new List<HediffComp>();
        var c=Blank<HediffComp_TendDuration>();c.parent=w;w.comps.Add(c);
        if(scar){
            var s=Blank<HediffComp_GetsPermanent>();s.parent=w;
            s.GetType().GetField("isPermanentInt",flags).SetValue(s,true);w.comps.Add(s);
        }
        return w;
    }
    static void Effects(){
        var p=Blank<Pawn>();p.health=Blank<Pawn_HealthTracker>();p.health.hediffSet=Blank<HediffSet>();
        var list=p.health.hediffSet.hediffs=new List<Hediff>();
        var scar=Injury(9,1,true);var minor=Injury(10,0,false);var major=Injury(7,.5f,false);
        list.Add(scar);list.Add(minor);list.Add(major);
        Check(p.Dead&&!(bool)Run("Treat",p,"WRAP",null),"dead target");
        typeof(Pawn_HealthTracker).GetField("healthState",flags).SetValue(p.health,PawnHealthState.Down);
        Check(p.Downed&&!p.Dead,"fixture downed");
        bool wrapped=(bool)Run("Treat",p,"WRAP",null);
        Check(wrapped&&major.bandaged&&!minor.bandaged&&!scar.bandaged,"bandage bleeding first");
        Check((bool)Run("Treat",p,"GOLD",null)&&major.points==0&&minor.points==5&&scar.points==9,"golden apple budget or permanent injury");
        list.Clear();list.Add(scar);
        Check(!(bool)Run("Treat",p,"GOLD",null)&&scar.points==9,"unnecessary treatment");
        list.Add(Blank<BloodLoss>());
        BloodLoss bleeding=(BloodLoss)list[list.Count-1];
        bleeding.def=HediffDefOf.BloodLoss;bleeding.Severity=.60f;
        Check((bool)Run("Treat",p,"GOLD",null)&&Math.Abs(bleeding.Severity-.45f)<.0001f,"blood loss relief");
        list.Remove(bleeding);
        var deep=Injury(50,.8f,false);list.Add(deep);
        Check((bool)Run("Treat",p,"ROYAL",null)&&deep.points==20,"enchanted apple budget");
        Check((bool)Run("Treat",p,"MECH",null)&&deep.points==10,"mechanical repair");
        list.Clear();
        for(int i=0;i<8;i++)list.Add(Injury(1,0,false));
        Check((bool)Run("Treat",p,"GOLD",null),"multi-wound treatment");
        int healed=0;foreach(var wound in list)if(wound.Severity==0)healed++;
        Check(healed==3,"golden apple target cap");
        p.needs=Blank<Pawn_NeedsTracker>();
        var food=Blank<Food>();p.needs.food=food;
        Check((bool)Run("ApplyContact",p,"BREAD",null)&&Math.Abs(food.value-.64f)<.0001f,"food scale");
        food.value=1.90f;
        Check((bool)Run("ApplyContact",p,"APPLE",null)&&food.value==2,"food clamp");
        Check(!(bool)Run("ApplyContact",p,"MEAT",null),"already full");
        var crop=Blank<Crop>();crop.amount=.65f;
        Check((bool)Run("ApplyContact",crop,"GROW",null)&&Math.Abs(crop.amount-.85f)<.0001f,"bone meal");
        Check((bool)Run("ApplyContact",crop,"GROW",null)&&crop.amount==1,"mature crop");
    }
    static void Preview(string lab,bool tile){
        string row="CV\t1\t"+Peer+(tile?"\tT\t0\t8\t-12":"\tP\t98\t0\t0");
        var f=Run("ParseContact",row,Peer,Now,false);
        Check(f!=null,"focus");
        var type=atlas.GetNestedType("CareView",flags);
        object v=Activator.CreateInstance(type,true);
        type.GetField("id").SetValue(v,98);
        type.GetField("kind").SetValue(v,tile?"plant":"human");
        type.GetField("name").SetValue(v,tile?"玉米":"伤员");
        type.GetField("flags").SetValue(v,tile?256:4099);
        type.GetField("hp").SetValue(v,54);
        type.GetField("wounds").SetValue(v,3);
        type.GetField("bleed").SetValue(v,18);
        string response=(string)type.GetMethod("Row",flags).Invoke(v,new[]{f});
        File.WriteAllText(Path.Combine(lab,tile?"tile.row":"pawn.row"),response,new UTF8Encoding(false));
    }
    static int Main(string[] args){
        try{
            atlas=Assembly.LoadFrom(args[0]).GetType("MinecraftRimLink.Atlas",true);
            bridge=Activator.CreateInstance(atlas,true);
            string lab=args[1];
            int n=0;
            foreach(string file in Directory.GetFiles(lab,"*.offer")){
                string row=File.ReadAllText(file);
                string[] a=row.Split('\t');
                Check(Parse(row)!=null,"valid action "+a[7]);
                Check(Parse(row.Replace(Peer,new string('f',32)))==null,"foreign peer");
                Check(Parse(row.Replace(Now.ToString(),(Now-6501).ToString()))==null,"late request");
                Check(Parse(row.Replace(Now.ToString(),(Now+1001).ToString()))==null,"future request");
                Check(Parse(row.Replace(a[8],"../unknown"))==null,"unsafe nonce");
                Check(Parse(row.Replace(a[7],"OTHER"))==null,"unknown action");
                Check(Parse(row+"\tmore")==null,"extra payload");
                Check(!(bool)Run("ClaimContact",lab,a[8],row+"!"),"wrong offer");
                Check((bool)Run("ClaimContact",lab,a[8],row),"claim");
                Check(!(bool)Run("ClaimContact",lab,a[8],row),"duplicate claim");
                Run("FinishContact",lab,a[8],row,a[7]=="BERRY"?"no":"ok","确认"+a[7]);
                Check(!(bool)Run("ClaimContact",lab,a[8],row),"replayed claim");
                n++;
            }
            Check(n==17,"number of actions "+n);
            foreach(string file in Directory.GetFiles(lab,"*.cancel")){
                string row=File.ReadAllText(file);
                Check(!(bool)Run("ClaimContact",lab,row.Split('\t')[8],row),"late claim after cancellation");
            }
            Preview(lab,false);Preview(lab,true);
            Check((int)Run("CareOptions",false,true,true,true,true,false,true,true,true,28)==639,"human");
            Check((int)Run("CareOptions",true,false,true,true,true,true,true,true,false,28)==1024,"mech");
            Check((int)Run("CareOptions",false,true,false,true,true,true,true,true,true,28)==512,"hostile");
            Check((int)Run("CareOptions",false,true,true,false,false,false,false,false,false,0)==0,"healthy");
            Check((int)Run("CareOptions",false,true,true,false,false,true,false,false,false,0)==1,"blood loss");
            Check(!(bool)Run("ContactAllowed",2047,"T","GOLD")&&!(bool)Run("ContactAllowed",2047,"P","GROW"),"target kind mismatch");
            Console.WriteLine("PASS request and eligibility checks "+checks);
            Effects();
            Console.WriteLine("PASS care, food and growth fixtures. Total CLR checks "+checks);
            return 0;
        }catch(Exception e){Console.WriteLine(e.ToString());return 1;}
    }
}
