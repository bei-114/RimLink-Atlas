using System;
using System.Reflection;
using System.IO;
using System.Collections.Generic;
using System.Text;
using System.Runtime.CompilerServices;
using Verse;
using RimWorld;
using MinecraftRimLink;
public class SampleLoot:Thing{
 public static ThingDef sampleDef;
 public string note="before";
 public override Thing SplitOff(int count){
    if(count==stackCount)return this;
    var part=(SampleLoot)RuntimeHelpers.GetUninitializedObject(typeof(SampleLoot));
    part.ForceSetStateToUnspawned();part.stackCount=count;part.def=def;
    part.thingIDNumber=thingIDNumber+stackCount;part.note=note;stackCount-=count;
    return part;
 }
 public override string LabelNoCount {get {return "星尘";}}
 public override void ExposeData(){
    if(Scribe.mode==LoadSaveMode.LoadingVars)def=sampleDef;
    Scribe_Values.Look(ref note,"customNote","",false);
    Scribe_Values.Look(ref thingIDNumber,"thingIndex",0,false);
    Scribe_Values.Look(ref stackCount,"quantity",0,false);
 }
}
class LootTest {
 const string Peer="aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa",Vault="bbbbbbbbbbbbbbbbbbbbbbbbbbbbbbbb";
 const long Now=1900000000000L;
 static int total;
 static void Check(bool ok,string reason){if(!ok)throw new Exception("FAIL "+reason);total++;}
 static object Parse(string row){return Call("ParseLoot",row,Peer,Vault,Now);}
 static object Run(object target,string method,params object[] args){return target.GetType().GetMethod(method,flags).Invoke(target,args);}
 static void Set(object target,string name,object value){target.GetType().GetField(name,flags).SetValue(target,value);}
 static object Get(object target,string name){return target.GetType().GetField(name,flags).GetValue(target);}
 const BindingFlags flags=BindingFlags.Instance|BindingFlags.Public|BindingFlags.NonPublic|BindingFlags.Static;
 static Type atlas=typeof(AtlasParcel).Assembly.GetType("MinecraftRimLink.Atlas",true);
 static object Call(string method,params object[] args){return atlas.GetMethod(method,flags).Invoke(null,args);}
 static T Blank<T>(){return (T)RuntimeHelpers.GetUninitializedObject(typeof(T));}
 static int Main(string[] args){
 try{
 // Only the test CLR has this empty map registry, preferences and custom item assembly.
 var game=Blank<Game>();
 typeof(Game).GetField("maps",flags).SetValue(game,new System.Collections.Generic.List<Map>());
 typeof(Current).GetField("gameInt",flags).SetValue(null,game);
 typeof(Prefs).GetField("data",flags).SetValue(null,Blank<PrefsData>());
 var mod=Blank<ModContentPack>();
 mod.assemblies=Blank<ModAssemblyHandler>();
 typeof(ModAssemblyHandler).GetField("loadedAssemblies",flags).SetValue(mod.assemblies,new System.Collections.Generic.List<Assembly>{typeof(SampleLoot).Assembly,typeof(AtlasParcel).Assembly});
 LoadedModManager.RunningModsListForReading.Add(mod);
 var box=new AtlasParcel();
 var t=Blank<SampleLoot>();
 t.ForceSetStateToUnspawned();
 t.thingIDNumber=318;t.stackCount=8;t.note="persisted";
 t.def=Blank<ThingDef>();t.def.defName="TestMod_Dust";t.def.category=ThingCategory.Item;
 t.def.stackLimit=40;t.def.alwaysHaulable=true;t.def.thingClass=typeof(SampleLoot);SampleLoot.sampleDef=t.def;
 var bridge=Activator.CreateInstance(atlas,true);
 Set(bridge,"fightPeer",Peer);Set(bridge,"vaultId",Vault);
 string dir=args[1],ticket=new string('0',31)+"1";
 string[] rows=File.ReadAllLines(Path.Combine(dir,"orders.txt"));
 Check(rows.Length==7,"actions");
 foreach(string row in rows){
    var cmd=Parse(row);
    Check(cmd!=null,"input");
    Check(row.EndsWith((string)Get(cmd,"row")),"exact binding");
    Check(Parse(row.Replace(Peer,Vault))==null,"wrong peer");
    Check(Parse(row.Replace(Vault,Peer))==null,"wrong vault");
    Check(Parse(row.Replace(Now.ToString(),(Now-6501).ToString()))==null,"late");
    Check(Parse(row.Replace(Now.ToString(),(Now+1001).ToString()))==null,"future");
    Check(Parse(row+"\tmore")==null,"extra columns");
    var a=row.Split('\t');
    Check(Parse(row.Replace(a[4],"../"))==null,"bad nonce");
    a[6]=a[6]=="TAKE"?"PUT":"TAKE";
    Check(Parse(String.Join("\t",a))==null,"wrong storage direction");
 }
 for(int mask=0;mask<128;mask++){
    bool allowed=(bool)Call("WildGame",(mask&1)!=0,(mask&2)!=0,(mask&4)!=0,(mask&8)!=0,
        (mask&16)!=0,(mask&32)!=0,(mask&64)!=0);
    Check(allowed==(mask==53),"wild game eligibility "+mask);
 }
 var ground=(string)Call("ItemRow",t,"G",0,0,2,"-",false);
 Check(rows[0].EndsWith("\t"+ground),"Java and CLR preview identity");
 var empty=Activator.CreateInstance(atlas.GetNestedType("NearbyLoot",flags),true);
 var live=rows[0].Replace(Now.ToString(),DateTimeOffset.UtcNow.ToUnixTimeMilliseconds().ToString());
 var reject=(string)Run(bridge,"ProcessLoot",null,live,empty);
 Check(reject.Contains("\tno\t"),"missing target");
 Check(reject==(string)Run(bridge,"ProcessLoot",null,live,empty),"duplicate request");
 Check(""==(string)Run(bridge,"ProcessLoot",null,live.Replace("\t318\t","\t654\t"),empty),"reused nonce");
 var match=Activator.CreateInstance(atlas.GetNestedType("FindItem",flags),true);
 Set(match,"row",ground);Set(match,"item",t);
 var finds=(System.Collections.IList)Get(empty,"finds");finds.Add(match);
 Check(Run(empty,"Exact",ground)==match,"selected");
 Check(Run(empty,"Exact",ground.Replace("\t8\t","\t9\t"))==null,"quantity");
 Check(Run(empty,"Exact",ground.Replace("\t318\t","\t319\t"))==null,"new identity");
 finds.Add(match);Check(Run(empty,"Exact",ground)==null,"ambiguous");
 var pawn=Blank<Pawn>();pawn.health=Blank<Pawn_HealthTracker>();
 Set(pawn.health,"healthState",PawnHealthState.Down);
 Check(pawn.Downed&&!(bool)Call("LootableCorpse",pawn),"downed cannot be looted");
 Set(pawn.health,"healthState",PawnHealthState.Dead);
 Check(pawn.Dead&&(bool)Call("LootableCorpse",pawn),"dead");
 Check((bool)Call("ItemAvailable",t),"mod item");
 t.questTags=new List<string>{"protected"};Check(!(bool)Call("ItemAvailable",t),"quest");
 t.questTags=null;t.stackCount=0;Check(!(bool)Call("ItemAvailable",t),"empty");t.stackCount=8;
 var product=Blank<SampleLoot>();
 product.ForceSetStateToUnspawned();product.stackCount=87;product.def=t.def;product.thingIDNumber=500;
 var batches=new List<AtlasParcel>();
 Check(!(bool)Call("StageYield",product,2,batches)&&product.stackCount==87&&batches.Count==0,"no partial staging");
 Check((bool)Call("StageYield",product,3,batches)&&batches.Count==3,"harvest split");
 Check(batches[0].GetDirectlyHeldThings()[0].stackCount==40&&batches[1].GetDirectlyHeldThings()[0].stackCount==40&&
    batches[2].GetDirectlyHeldThings()[0].stackCount==7,"native stack limits");
 Check(!(bool)Call("StageYield",product,4,batches),"cannot restage owned product");
 Check((string)Get(batches[0],"ticket")!=(string)Get(batches[1],"ticket"),"unique product identities");
 var other=new AtlasParcel();
 Check((bool)Run(box,"Store",t),"take from ground after despawn");
 Check((bool)Run(other,"Store",t),"transfer real held stack");
 Check(box.GetDirectlyHeldThings().Count==0&&other.GetDirectlyHeldThings()[0]==t,"no duplicate");
 Check(!(bool)Run(other,"Store",t),"already held");
 Set(other,"ticket",ticket);
 ((List<AtlasParcel>)Get(bridge,"parcels")).Add(other);
 string path=Path.Combine(dir,"roundtrip.xml");
 Scribe.saver.InitSaving(path,"save");
 Run(bridge,"ExposeLoot");Scribe.saver.FinalizeSaving();
 var reload=Activator.CreateInstance(atlas,true);
 Scribe.loader.InitLoading(path);
 Run(reload,"ExposeLoot");Scribe.loader.FinalizeLoading();
 Check((string)Get(reload,"vaultId")==Vault,"persistent vault");
 var parcels=(List<AtlasParcel>)Get(reload,"parcels");
 Check(parcels.Count==1&&ticket==(string)Get(parcels[0],"ticket"),"persistent ticket");
 var copy=(SampleLoot)Run(parcels[0],"Original");
 Check(copy!=null&&copy.note=="persisted"&&copy.stackCount==8&&copy.thingIDNumber==318,"persisted mod data");
 Check(copy.holdingOwner==parcels[0].GetDirectlyHeldThings(),"loaded ownership");
 var contents=(string)Call("ItemRow",copy,"V",0,0,0,ticket,false);
 string header="LF\t1\t"+Peer+"\t"+Vault;
 string accepted=(string)Call("LootReceipt",ticket,"ok","已携出原物品");
 var utf8=new UTF8Encoding(false);
 File.WriteAllText(Path.Combine(dir,"held.txt"),header+"\t1\t0\nLI\t"+contents+"\n"+accepted,utf8);
 File.WriteAllText(Path.Combine(dir,"empty.txt"),header+"\t0\t0\n"+Call("LootReceipt",rows[4].Split('\t')[4],"ok","原件已放回"),utf8);
 Check(parcels[0].GetDirectlyHeldThings().Remove(copy),"release");
 Check(Run(parcels[0],"Original")==null&&copy.holdingOwner==null,"used once");
 Console.WriteLine("PASS CLR requests, real ThingOwner transfers and Scribe reload "+total+" checks");
 return 0;
 }catch(Exception e){Console.WriteLine(e);return 2;}
 }
}
