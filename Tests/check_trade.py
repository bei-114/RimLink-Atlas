"""Cross-check the installed bridge artifacts with a disposable mailbox and synthetic chest counts.
No Minecraft or RimWorld process, save or normal channel is opened.
"""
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

JAVA = r"""
package rimlink;
import java.nio.file.*;
import java.util.*;
public class TradeCheck {
    public static void main(String[] args) throws Exception {
        Path dir=Protocol.root();
        List<String> names=new ArrayList<>(List.of("wood","iron","food"));
        names.addAll(Goods.ITEMS.keySet());
        String ch="trade-test";
        if(args.length==0){
            Files.write(dir.resolve("names"),names);
            Files.writeString(dir.resolve("rows"),
                Goods.chestRow("ready",17,150,-7,s->switch(s){
                    case "wood" -> 27; case "iron" -> 0; case "food" -> throw new IllegalArgumentException(); default -> 65536; })+
                Goods.chestRow("unbound",0,0,0,s->{throw new AssertionError();})+
                Goods.chestRow("unloaded",17,150,-7,s->{throw new AssertionError();})+
                Goods.chestRow("busy",17,150,-7,s->{throw new AssertionError();})+
                Goods.chestRow("full",17,150,-7,s->{throw new AssertionError();}));
        }
        for(int i=0;i<names.size();i++){
            String name=names.get(i),id="%032x".formatted(i+1);
            var request=new Protocol.Request(id,ch,name,i+1);
            if(args.length==0)Protocol.atomicNew(dir.resolve(id+".xml"),Protocol.encode(request));
            else {
                var ack=Protocol.ack(Protocol.read(dir.resolve("acks/"+id+".xml")),request);
                if(!ack.status().equals("accepted"))throw new AssertionError(name);
                var back=Protocol.request(Protocol.read(dir.resolve("return/"+id+".xml")),ch,id);
                if(!back.equals(request))throw new AssertionError(name);
            }
        }
        if(args.length>0)System.out.println("PASS MC -> RW -> MC requests + receipts for "+names.size()+" aliases");
    }
}
"""

CS = r"""
using System;
using System.Reflection;
using System.Collections.Generic;
using System.IO;
using MinecraftRimLink;
class TradeCheck {
    static MethodInfo Method(Type type,string name){
        return type.GetMethod(name,BindingFlags.Instance|BindingFlags.Static|BindingFlags.NonPublic);
    }
    static void Check(bool ok, string label){
        if(!ok) throw new Exception(label);
    }
    static int Main(){
        try{
            var asm=typeof(Protocol).Assembly;
            var chest=asm.GetType("MinecraftRimLink.ChestStatus");
            var transfer=asm.GetType("MinecraftRimLink.DepotTransfer");
            var read=Method(chest,"Read");
            var validate=Method(transfer,"Validate");
            var dir=Protocol.RootDirectory();
            var rows=File.ReadAllLines(Path.Combine(dir,"rows"));
            var names=File.ReadAllLines(Path.Combine(dir,"names"));
            var stock=new Dictionary<string,int>();
            for(int i=0;i<names.Length;i++){
                string id=(i+1).ToString("x32"), channel="trade-test";
                var request=Protocol.ReadRequest(Path.Combine(dir,id+".xml"),id,channel);
                Check(request.Item==names[i] && request.Count==i+1,"payload");
                Protocol.WriteAck(Path.Combine(dir,"acks"),id,channel,true,request.Count,"OK");
                string target;
                var stage=Protocol.StageRwRequest(Path.Combine(dir,"return"),request,out target);
                Protocol.PublishStaged(stage,target);
                stock[names[i]]=512;
            }
            stock["wood"]=26;
            var live=read.Invoke(null,new object[]{new string[]{rows[0]}});
            var room=Method(chest,"Room");
            Check((int)room.Invoke(live,new object[]{"wood"})==27,"real count");
            Check((int)room.Invoke(live,new object[]{"copper"})==256,"per-transfer limit");
            validate.Invoke(null,new object[]{stock,live,"wood",26});
            validate.Invoke(null,new object[]{stock,live,"copper",256});
            validate.Invoke(null,new object[]{stock,null,"wood",1});
            int rejected=0;
            Action<object,string,int> reject=delegate(object box,string name,int count){
                try {validate.Invoke(null,new object[]{stock,box,name,count});}
                catch(TargetInvocationException ex){
                    if(!(ex.InnerException is InvalidOperationException))throw;
                    rejected++;return;
                }
                throw new Exception("Did not reject "+name+" x"+count);
            };
            reject(live,"wood",27);
            stock["wood"]=30;
            reject(live,"wood",28);
            reject(live,"iron",1);
            reject(live,"food",1);
            reject(live,"unknown",1);
            reject(live,"wood",0);
            reject(null,"wood",31);
            reject(null,"copper",257);
            for(int i=1;i<rows.Length;i++){
                var box=read.Invoke(null,new object[]{new string[]{rows[i]}});
                Check(box!=null,"unavailable status");
                reject(box,"wood",1);
            }
            Check(read.Invoke(null,new object[]{rows})==null,"duplicate frame");
            foreach(string bad in new[]{"wood:1,wood:2","wood:257","wood:-1","wood:","bad"}){
                var test=new string[]{"I\t1\tready\t1\t2\t3\t"+bad};
                Check(read.Invoke(null,new object[]{test})==null,"invalid count or alias");
            }
            Console.WriteLine("PASS shipment planning and preview, "+rejected+" blocked requests");
            return 0;
        }catch(Exception ex){Console.WriteLine(ex);return 1;}
    }
}
"""

with tempfile.TemporaryDirectory(prefix="atlas-trade-") as temp:
    folder = Path(temp)
    mailbox = folder / "mailbox"
    mailbox.mkdir()
    tests = folder / "Tests"
    tests.mkdir()
    assemblies = folder / "Assemblies"
    assemblies.mkdir()
    shutil.copy(dll, assemblies)
    shutil.copy(root / "RimWorld/Tests/run_testload.py", tests)
    shutil.copy(root / "Integration/atlas-goods.tsv", folder)
    env = dict(os.environ, RIMLINK_ATLAS="1", MINECRAFT_RIMLINK_DIR=str(mailbox))

    def run(*args):
        subprocess.run(args, cwd=folder, env=env, check=True)

    (folder / "TradeCheck.java").write_text(JAVA,encoding="utf-8")
    run(jdk / "bin/javac.exe", "-J-Xmx96m", "-encoding", "UTF-8", "--release", "21",
        "-classpath", jar, "-d", folder, "TradeCheck.java")
    java = [jdk / "bin/java.exe", "-Xmx48m", "-classpath", os.pathsep.join([str(jar), temp]), "rimlink.TradeCheck"]
    run(*java)
    declared = [row.split("\t")[0] for row in (folder / "atlas-goods.tsv").read_text("utf8").splitlines()
                if row.strip() and not row.startswith("#")]
    if (mailbox / "names").read_text("utf8").splitlines() != ["wood","iron","food"] + declared:
        raise ValueError("Some configured commodities were skipped")
    (folder / "TradeCheck.cs").write_text(CS, encoding="utf-8")
    libs = ["System.Private.CoreLib.dll","System.Runtime.dll","System.Collections.dll","System.Console.dll",
            "System.IO.FileSystem.dll","Assembly-CSharp.dll","UnityStubs.dll"]
    run(csc, "/nologo", "/noconfig", "/nostdlib+", "/target:exe", "/platform:x64",
        "/out:Tests/TestLoad.dll", "/reference:Assemblies/MinecraftRimLink.dll",
        *("/reference:"+str(game / lib) for lib in libs), "TradeCheck.cs")
    run(sys.executable, tests / "run_testload.py")
    run(*java, "check")
