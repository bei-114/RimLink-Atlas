"""Exercise real MC production frames and colony recipe guards in a temporary mailbox."""
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile

root = Path(__file__).resolve().parents[1]
jar = root / "Minecraft/build/libs/rimlink-1.0.0-rc8.jar"
dll = root / "RimWorld/Assemblies/MinecraftRimLink.dll"
jdk = Path(sys.argv[1] if len(sys.argv) > 1 else r"D:\Android\jdk21")
game = Path(os.environ.get("RIMWORLD_GAME_PATH", r"C:\Program Files (x86)\Steam\steamapps\common\RimWorld"))
csc = Path(os.environ["WINDIR"]) / "Microsoft.NET/Framework64/v4.0.30319/csc.exe"
java = r"""
package rimlink;
import java.nio.file.*;
import java.util.*;
public class ProductionCheck{
    static final String peer="0123456789abcdef0123456789abcdef",grant="ff23456789abcdef0123456789abcdef";
    static int checks;
    static void check(boolean b,String tag){if(!b)throw new AssertionError(tag);checks++;}
    static String frame(){
        var b=new StringBuilder();AtlasProduction.publish(b);return b.toString();
    }
    public static void main(String[] args)throws Exception{
        var dir=Protocol.root();
        String head="PROD\t1\t"+peer+"\t"+grant+"\t0\tLQ==\tTWlsbA==\t1\t2\t1\t24";
        String recipe="RECIPE\t1\tUmljZQ==\tRm9vZA==\t4";
        String bill="BILL\t1\tUmljZQ==\t5\twait\t1";
        long now=System.currentTimeMillis();
        if(args.length>0){
            AtlasProduction.receive(Files.readAllLines(dir.resolve("reply")).toArray(String[]::new),peer);
            var b=AtlasProduction.board;
            check(b!=null&&b.active(now+500)&&b.ack()==2&&b.remaining()==19,"RW ack and quota");
            check(b.result().equals("撤回成功"),"Unicode receipt");
            AtlasProduction.receive(Files.readAllLines(dir.resolve("revoke")).toArray(String[]::new),peer);
            check(!AtlasProduction.board.active(now+500),"revoke");
            AtlasProduction.submit(grant,1,1);
            check(AtlasProduction.pending==null,"no reuse after revoke");
            System.out.println("PASS RW -> MC production, "+checks+" checks");return;
        }
        for(String bad:new String[]{head,recipe,"BILL\t0\tLQ==\t1\twait\t1",bill.replace("wait","busy"),
             bill.replace("wait","other"),bill.replace("\t5\t","\t-1\t"),"RECIPE\t2\tLQ==\tLQ==\t0"})
            check(AtlasProduction.parse(new String[]{head,recipe,bad},peer,now)==null,"bad field");
        check(AtlasProduction.parse(new String[]{head,recipe},grant,now)==null,"foreign peer");
        AtlasProduction.receive(new String[]{head,recipe},peer);
        var b=AtlasProduction.board;
        check(b.find(1).output()==4&&b.name().equals("Mill")&&b.x()==18&&b.z()==-6,"offer");
        check(!b.active(b.readAt()+5001),"expiry");
        String sync=frame();
        for(int n:new int[]{0,-1,6}){
            AtlasProduction.submit(grant,1,n);check(AtlasProduction.pending==null,"invalid amount/local cancellation");
        }
        AtlasProduction.submit(peer,1,1);check(AtlasProduction.pending==null,"wrong grant");
        AtlasProduction.submit(grant,2,1);check(AtlasProduction.pending==null,"wrong slot");
        AtlasProduction.submit(grant,1,5);
        String add=frame();
        AtlasProduction.submit(grant,1,1);check(frame().equals(add),"single pending request");
        String accepted=head.replace("\t0\tLQ==","\t1\tLQ==").replace("\t24","\t19");
        AtlasProduction.receive(new String[]{accepted,recipe,bill},peer);
        check(AtlasProduction.pending==null&&AtlasProduction.board.canCancel(1),"valid cancellation");
        AtlasProduction.receive(new String[]{head,recipe},peer);
        check(AtlasProduction.board.ack()==1,"stale ack");
        AtlasProduction.submit(grant,1,0);
        String cancel=frame();
        Files.writeString(dir.resolve("requests"),sync+add+cancel);
        AtlasProduction.receive(new String[]{accepted.replace(grant,peer),recipe},peer);
        check(AtlasProduction.pending==null,"grant changed");
        AtlasProduction.reset();check(frame().isEmpty(),"reset");
        System.out.println("PASS MC production requests, "+checks+" checks");
    }
}
"""
cs = r"""
using System;
using System.Reflection;
using System.IO;
using MinecraftRimLink;
using Verse;
using RimWorld;
class ProductionCheck{
    const BindingFlags flags=BindingFlags.Public|BindingFlags.NonPublic|BindingFlags.Instance|BindingFlags.Static;
    const string peer="0123456789abcdef0123456789abcdef",grant="ff23456789abcdef0123456789abcdef";
    static Type atlas=typeof(Protocol).Assembly.GetType("MinecraftRimLink.Atlas",true);
    static int checks;
    static void Check(bool ok,string label){if(!ok)throw new Exception(label);checks++;}
    static int Request(string row,int ack,long now,int slot,int amount){
        var args=new object[]{row.Split('\n'),peer,grant,ack,now,0,0};
        int code=(int)atlas.GetMethod("ProductionRequest",flags).Invoke(null,args);
        if(code>0)Check((int)args[5]==slot&&(int)args[6]==amount,"payload");
        return code;
    }
    static bool Plain(RecipeDef r){
        return (bool)atlas.GetMethod("PlainRecipe",flags).Invoke(null,new object[]{r});
    }
    static void Queue(){
        var bridge=Activator.CreateInstance(atlas,true);
        var bench=new Building_WorkTable();
        var stack=bench.BillStack;
        atlas.GetField("prodBench",flags).SetValue(bridge,bench);
        atlas.GetField("prodUsed",flags).SetValue(bridge,24);
        var r=new RecipeDef{defName="AtlasCookMeal"};
        var original=new Bill_Production{recipe=r,repeatCount=3};
        var mine=new Bill_Production{recipe=r,repeatCount=3,repeatMode=BillRepeatModeDefOf.RepeatCount};
        stack.AddBill(original);stack.AddBill(mine);
        var owned=atlas.GetField("prodOwned",flags).GetValue(bridge);
        var type=atlas.GetNestedType("IssuedBill",BindingFlags.NonPublic);
        var entry=Activator.CreateInstance(type,true);
        type.GetField("bill",flags).SetValue(entry,mine);
        type.GetField("recipe",flags).SetValue(entry,r);
        type.GetField("iterations",flags).SetValue(entry,3);
        owned.GetType().GetMethod("Add").Invoke(owned,new object[]{1,entry});
        var withdraw=atlas.GetMethod("WithdrawProduction",flags);
        var running=Activator.CreateInstance(withdraw.GetParameters()[0].ParameterType);
        Action<int> cancel=id=>withdraw.Invoke(bridge,new object[]{running,id});
        cancel(2);Check(stack.Count==2,"no such receipt");
        running.GetType().GetMethod("Add").Invoke(running,new object[]{mine});
        cancel(1);Check(stack.Count==2,"busy bill");
        running.GetType().GetMethod("Clear").Invoke(running,null);
        mine.repeatCount=2;cancel(1);Check(stack.Count==2,"partly completed bill");
        mine.repeatCount=3;mine.suspended=true;cancel(1);Check(stack.Count==2,"suspended bill");
        mine.suspended=false;cancel(1);Check(stack.Count==1&&stack[0]==original,"only own pending bill");
        cancel(1);Check(stack.Count==1,"already withdrawn");
        var status=(string)atlas.GetMethod("ApplyProduction",flags).Invoke(bridge,new object[]{null,1,1});
        Check(status.Contains("剩余次数不足"),"no quota refund");
    }
    static void Recipes(){
        var ingredient=new ThingDef{defName="AtlasGrain",category=ThingCategory.Item,stackLimit=75};
        var food=new ThingDef{defName="AtlasMeal",category=ThingCategory.Item,stackLimit=10};
        RecipeDef r=new RecipeDef{defName="AtlasCookMeal"};
        var n=new IngredientCount();
        n.SetBaseCount(0.5f);n.filter.SetAllow(ingredient,true);
        r.ingredients.Add(n);
        r.fixedIngredientFilter.SetAllow(ingredient,true);
        r.products.Add(new ThingDefCountClass(food,1));
        Check(Plain(r),"standard mod recipe");
        r.workerClass=typeof(ProductionCheck);Check(!Plain(r),"custom worker");r.workerClass=typeof(RecipeWorker);
        r.addsHediff=new HediffDef();Check(!Plain(r),"medical");r.addsHediff=null;
        r.ignoreIngredientCountTakeEntireStacks=true;Check(!Plain(r),"entire stack");r.ignoreIngredientCountTakeEntireStacks=false;
        ingredient.stackLimit=1;Check(!Plain(r),"unique item");ingredient.stackLimit=75;
        r.products[0].count=257;Check(!Plain(r),"excessive output");r.products[0].count=1;
        r.ingredients.Clear();Check(!Plain(r),"no free products");
    }
    static int Main(){
        try{
            string dir=Protocol.RootDirectory();
            var rows=File.ReadAllLines(Path.Combine(dir,"requests"));
            string add=rows[1],cancel=rows[2];
            long now=Int64.Parse(add.Split('\t')[8]);
            Check(Request(rows[0],0,now,0,0)==0,"sync");
            Check(Request(add,0,now,1,5)==1,"add");
            Check(Request(add,1,now,1,5)==0,"replay");
            Check(Request(cancel,1,now,1,0)==2,"cancel");
            Check(Request(cancel,2,now,1,0)==0,"cancel replay");
            Check(Request(add,0,now+5001,0,0)<0&&Request(add,0,now-501,0,0)<0,"expiry");
            foreach(string bad in new[]{add+"\n"+add,add.Replace(peer,grant),add.Replace(grant,"-"),add.Replace("add","spawn"),
                add.Replace("add\t1","add\t33"),add.Replace("add\t1","add\tCookMealSimple"),add.Replace("\t5\t","\t6\t"),
                add.Replace("\t5\t","\t0\t"),cancel.Replace("cancel\t1","cancel\t0"),cancel.Replace("\t0\t","\t1\t")})
                Check(Request(bad,0,now,0,0)<0,"bad request");
            var bridge=Activator.CreateInstance(atlas,true);
            Action<string,object> set=(name,value)=>atlas.GetField(name,flags).SetValue(bridge,value);
            Func<string> header=()=>(string)atlas.GetMethod("ProductionHeader",flags).Invoke(bridge,new object[]{null});
            set("fightPeer",peer);set("prodGrant",grant);set("prodAck",2);set("prodUsed",5);set("prodStatus","撤回成功");
            File.WriteAllText(Path.Combine(dir,"reply"),header());
            atlas.GetMethod("ResetProduction",flags).Invoke(bridge,null);
            File.WriteAllText(Path.Combine(dir,"revoke"),header());
            Recipes();Queue();
            Console.WriteLine("PASS MC -> RW production, "+checks+" checks");
            return 0;
        }catch(Exception ex){Console.WriteLine(ex);return 1;}
    }
}
"""
with tempfile.TemporaryDirectory(prefix='atlas-production-') as temp:
    folder=Path(temp)
    for name in ('mailbox','Tests','Assemblies'):
        (folder/name).mkdir()
    shutil.copy(dll,folder/'Assemblies')
    shutil.copy(root/'RimWorld/Tests/run_testload.py',folder/'Tests')
    env=dict(os.environ,RIMLINK_ATLAS='1',MINECRAFT_RIMLINK_DIR=str(folder/'mailbox'))

    def run(*cmd):
        subprocess.run(cmd,cwd=folder,env=env,check=True)

    (folder/'ProductionCheck.java').write_text(java,encoding='utf-8')
    run(jdk/'bin/javac.exe','-J-Xmx96m','-encoding','UTF-8','--release','21',
        '-classpath',jar,'-d',folder,'ProductionCheck.java')
    run(jdk/'bin/java.exe','-Xmx48m','-classpath',os.pathsep.join((str(jar),temp)),'rimlink.ProductionCheck')
    (folder/'ProductionCheck.cs').write_text(cs,encoding='utf-8')
    refs=('System.Private.CoreLib.dll','System.Runtime.dll','System.Collections.dll',
          'System.Console.dll','System.IO.FileSystem.dll','Assembly-CSharp.dll','UnityStubs.dll')
    run(csc,'/nologo','/noconfig','/nostdlib+','/target:exe','/platform:x64','/codepage:65001',
        '/out:Tests/TestLoad.dll','/reference:Assemblies/MinecraftRimLink.dll',
        *('/reference:'+str(game/ref) for ref in refs),'ProductionCheck.cs')
    run(sys.executable,folder/'Tests/run_testload.py')

    run(jdk/'bin/java.exe','-Xmx48m','-classpath',os.pathsep.join((str(jar),temp)),'rimlink.ProductionCheck','read')
