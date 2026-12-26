"""Check generated MC stock frames and the real colony restock policy in a disposable directory."""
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
public class RestockCheck {
    public static void main(String[] args)throws Exception{
        var items=new LinkedHashMap<String,Integer>();
        items.put("wood",53);items.put("food",0);items.put("iron",100);
        String id="0123456789abcdef0123456789abcdef";
        Files.writeString(Protocol.root().resolve("rows"),
          Goods.chestRow("ready",17,150,-7,s->27)+
          DepotStock.row(id,2,items)+
          DepotStock.row(id,3,items)+
          DepotStock.row(id.replace("0","f"),2,items));
    }
}
"""
cs = r"""
using System;
using System.Reflection;
using System.IO;
using MinecraftRimLink;
class RestockCheck{
    const BindingFlags flags=BindingFlags.Public|BindingFlags.NonPublic|BindingFlags.Instance|BindingFlags.Static;
    const long time=1780000000123;
    static int checks;
    static Type planType,stockType;
    static string[] rows;
    static object chest;
    static void Check(bool ok,string label){if(!ok)throw new Exception(label);checks++;}
    static object Call(object o,string method,params object[] inputs){
        return o.GetType().GetMethod(method,flags).Invoke(o,inputs);
    }
    static object Sample(string stock,int frame,long now){
        string head="MC1\t"+now+"\t01234567-89ab-cdef-0123-456789abcdef\t"+frame+new String('\t',14);
        string[] input=stock.Contains("\n")?new[]{head,rows[0],stock.Split('\n')[0],stock.Split('\n')[1]}:new[]{head,rows[0],stock};
        return stockType.GetMethod("Read",flags).Invoke(null,new object[]{input,chest,now});
    }
    static int Main(){
        try {
            rows=File.ReadAllLines(Path.Combine(Protocol.RootDirectory(),"rows"));
            Assembly asm=typeof(Protocol).Assembly;
            planType=asm.GetType("MinecraftRimLink.RestockPlan",true);
            stockType=asm.GetType("MinecraftRimLink.DepotStock",true);
            chest=asm.GetType("MinecraftRimLink.ChestStatus",true).GetMethod("Read",flags).Invoke(null,new object[]{rows});
            var sample=Sample(rows[1],1,time);
            Check(sample!=null,"Java row did not parse");
            string key=(string)stockType.GetField("Binding",flags).GetValue(sample);
            Check((int)Call(sample,"Count","wood")==53,"chest quantity");
            Check((int)Call(sample,"Count","food")==0,"zero slot");
            Check((int)Call(sample,"Count","other")==-1,"missing item");
            foreach(string bad in new[]{rows[1]+"\n"+rows[1],rows[1]+",wood:3",rows[1].Replace("wood:53","wood:-1"),
                rows[1].Replace("wood:53","wood:65536"),rows[1].Replace("STOCK\t1","STOCK\t2"),"-",
                rows[1].Replace("0123456789abcdef0123456789abcdef","invalid"),rows[1].Replace("\t2\t","\t-1\t")})
                Check(Sample(bad,2,time)==null,"malformed stock");
            var plan=Activator.CreateInstance(planType,flags,null,new object[]{"wood",key,64,32,16,18,time,1},null);
            Func<int,int,int,int> amount=(src,dest,space)=>(int)Call(plan,"Amount",src,dest,space);
            Check(amount(55,53,90)==11,"target");
            Check(amount(55,10,256)==16,"single cap");
            Check(amount(35,10,256)==3,"source reserve");
            Check(amount(55,10,4)==4,"room");
            Check(amount(55,-1,256)==0,"missing stock");
            Check(amount(55,64,256)==0,"already supplied");
            Check(amount(0,1,256)==0,"empty depot");
            Func<int,long,int,bool> send=(frame,ms,row)=>(bool)Call(plan,"MaySend",Sample(rows[row],frame,time+ms),time+ms);
            Check(!send(2,4999,1)&&send(2,5000,1),"initial delay");
            Check(!send(1,5000,1),"old frame");
            Check(!send(2,5000,2),"reverse shipment");
            Check(!send(2,5000,3),"replaced chest");
            Check(!(bool)Call(plan,"MaySend",Sample(rows[1],2,time),time+5001),"stale inventory");
            Call(plan,"Published",16,time+5000);
            Check(!send(3,65000,1),"never repeat while pending");
            Check(amount(90,0,200)==2,"quota");
            Call(plan,"Accepted",3);
            Check(!send(3,65000,1),"new observation required");
            Check(!send(4,64999,1)&&send(4,65000,1),"rate limit");
            Check(!send(5,1200000,1),"session expiry");
            Call(plan,"Published",2,time+65000);
            Call(plan,"Accepted",5);
            Check(!send(6,125000,1)&&amount(90,0,150)==0,"quota exhausted");
            Console.WriteLine("PASS MC -> RW restock policy, "+checks+" checks");
            return 0;
        }catch(Exception ex){Console.WriteLine(ex);return 1;}
    }
}
"""
with tempfile.TemporaryDirectory(prefix='atlas-restock-') as temp:
    folder=Path(temp)
    for name in ('mailbox','Tests','Assemblies'):
        (folder/name).mkdir()
    shutil.copy(dll,folder/'Assemblies')
    shutil.copy(root/'RimWorld/Tests/run_testload.py',folder/'Tests')
    env=dict(os.environ,RIMLINK_ATLAS='1',MINECRAFT_RIMLINK_DIR=str(folder/'mailbox'))

    def run(*cmd):
        subprocess.run(cmd,cwd=folder,env=env,check=True)

    (folder/'RestockCheck.java').write_text(java,encoding='utf-8')
    run(jdk/'bin/javac.exe','-J-Xmx96m','-encoding','UTF-8','--release','21',
        '-classpath',jar,'-d',folder,'RestockCheck.java')
    run(jdk/'bin/java.exe','-Xmx48m','-classpath',os.pathsep.join((str(jar),temp)),'rimlink.RestockCheck')
    (folder/'RestockCheck.cs').write_text(cs,encoding='utf-8')
    refs=('System.Private.CoreLib.dll','System.Runtime.dll','System.Collections.dll',
          'System.Console.dll','System.IO.FileSystem.dll','Assembly-CSharp.dll','UnityStubs.dll')
    run(csc,'/nologo','/noconfig','/nostdlib+','/target:exe','/platform:x64','/codepage:65001',
        '/out:Tests/TestLoad.dll','/reference:Assemblies/MinecraftRimLink.dll',
        *('/reference:'+str(game/ref) for ref in refs),'RestockCheck.cs')
    run(sys.executable,folder/'Tests/run_testload.py')
