"""Exercise the RC7 PWR exchange using the compiled JAR and CLR module. No game or save is opened."""
from contextlib import nullcontext
from pathlib import Path
import os
import shutil
import subprocess
import sys
from tempfile import TemporaryDirectory

root = Path(__file__).resolve().parents[1]
jdk = Path(sys.argv[1] if len(sys.argv)>1 else r"D:\Android\jdk21")
jar = Path(sys.argv[2] if len(sys.argv)>2 else root/"Minecraft/build/libs/rimlink-1.0.0-rc8.jar").resolve()
dll = Path(sys.argv[3] if len(sys.argv)>3 else root/"RimWorld/Assemblies/MinecraftRimLink.dll").resolve()
game = Path(os.environ.get("RIMWORLD_GAME_PATH",r"C:\Program Files (x86)\Steam\steamapps\common\RimWorld"))
csc = Path(os.environ["WINDIR"])/"Microsoft.NET/Framework64/v4.0.30319/csc.exe"

JAVA = r"""
package rimlink;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
public class PowerCheck {
    static final String peer="0123456789abcdef0123456789abcdef";
    static final String target="123456789abcdef0123456789abcdef0";
    static final String key="23456789abcdef0123456789abcdef01";
    static final String frame="RW1\t4000\tunused";
    static final long now=4600;
    static void check(boolean ok){if(!ok)throw new AssertionError("Unexpected power frame");}
    public static void main(String[] args){
        if(args.length==0){
            for(int i=0;i<4;i++){
                String row=AtlasPower.Wire.send(peer,target,key,i<2,i%2==1);
                System.out.println(Base64.getEncoder().encodeToString(row.stripTrailing().getBytes(StandardCharsets.UTF_8)));
            }
            return;
        }
        check(args.length==4);
        for(int i=0;i<4;i++){
            String row=new String(Base64.getDecoder().decode(args[i]),StandardCharsets.UTF_8).stripTrailing();
            String[] lines={frame,row};
            var state=AtlasPower.Wire.read(lines,peer,now);
            check(state!=null&&state.peer().equals(peer)&&state.key().equals(target)&&state.echo().equals(key));
            check(state.writable()==(i<2)&&state.on()==(i%2==1)&&state.pending()==(i==0));
            check(state.status()==i+1&&!state.description().isEmpty()&&state.label().equals("Switch"));
            check(AtlasPower.Wire.read(new String[]{frame,row,row},peer,now)==null);
            check(AtlasPower.Wire.read(new String[]{frame,row+"\tbad"},peer,now)==null);
            check(AtlasPower.Wire.read(new String[]{frame,row.replace(target,"-")},peer,now)==null);
            check(AtlasPower.Wire.read(lines,target,now)==null);
            check(AtlasPower.Wire.read(lines,peer,9000L)==null);
            check(AtlasPower.Wire.read(lines,peer,1000L)==null);
        }
        System.out.println("PASS MC -> CLR -> MC power states, input debounce, duplicate and malformed frames, old bindings, expiry and readonly devices");
    }
}
"""

CS = r"""
using System;
using System.Reflection;
using System.Text;
public class PowerCheck {
    static object input;
    static Type type;
    const string peer="0123456789abcdef0123456789abcdef";
    const string target="123456789abcdef0123456789abcdef0";
    const string key="23456789abcdef0123456789abcdef01";
    const BindingFlags flags=BindingFlags.Instance|BindingFlags.NonPublic|BindingFlags.Public;
    static object Field(string name){return type.GetField(name,flags).GetValue(input);}
    static void Check(bool ok){if(!ok)throw new Exception("Unexpected input state");}
    static bool Read(long time,bool writable,params string[] lines){
        return (bool)type.GetMethod("Read",flags).Invoke(input,new object[]{lines,peer,target,writable,time});
    }
    public static void Main(string[] args){
        type=Assembly.LoadFrom(args[0]).GetType("MinecraftRimLink.Atlas+PowerInput",true);
        input=Activator.CreateInstance(type,true);
        string[] rows=Environment.GetEnvironmentVariable("ATLAS_POWER_TEST").Split(';');
        Check(rows.Length==4);
        for(int i=0;i<rows.Length;i++)rows[i]=Encoding.UTF8.GetString(Convert.FromBase64String(rows[i]));
        // Binding a high or low input only records a baseline. Demand a stable edge.
        Check(!Read(0,true,rows[0])&&!Read(100,true,rows[1])&&!Read(599,true,rows[1]));
        Check(Read(600,true,rows[1])&&(bool)Field("last")&&!Read(1600,true,rows[1]));
        Check(!Read(1700,true,rows[0])&&!Read(1900,true,rows[1])&&!Read(3000,true,rows[1]));
        Check(!Read(3100,true,rows[0])&&Read(3700,true,rows[0])&&!(bool)Field("last"));
        Check(!Read(4000,true,rows[1])&&!Read(4700,true,rows[1].Replace(key,target)));
        Check(!Read(4800,false,rows[0])&&(string)Field("lease")=="-");
        foreach(var invalid in new[]{new string[0],new[]{rows[0],rows[1]},new[]{rows[0]+"\tbad"},
            new[]{rows[1].Replace(peer,"stale")},new[]{rows[1].Replace(target,peer)},new[]{rows[0].Replace(key,"bad")}}){
            Check(!Read(5000,true,rows[0]));
            Check(!Read(6000,true,invalid)&&(string)Field("lease")=="-");
        }
        for(int i=0;i<4;i++){
            type.GetMethod("Clear",flags).Invoke(input,null);
            Check(!Read(7000,i<2,rows[i])&&(string)Field("lease")==key);
            if(i>=2)Check(!Read(8000,true,rows[3])&&!Read(9000,true,rows[3]));
            type.GetField("status",flags).SetValue(input,i+1);
            var row=(string)type.GetMethod("Row",flags).Invoke(input,new object[]{peer,target,i<2,i%2==1,i==0,"Switch"});
            Console.WriteLine("POWER "+Convert.ToBase64String(Encoding.UTF8.GetBytes(row)));
        }
    }
}
"""

def run(argv,env=None):
    result = subprocess.run(argv,cwd=root,env=env,capture_output=True)
    if result.returncode:
        raise RuntimeError((result.stdout+result.stderr)[-1800:].decode(errors="replace"))
    return result.stdout.decode(errors="replace").splitlines()

# A build runner may supply an isolated fixtures directory to retain its own diagnostics.
with (nullcontext(sys.argv[4]) if len(sys.argv)>4 else TemporaryDirectory(prefix="atlas-power-")) as folder:
    temp=Path(folder).resolve()
    tests=temp/"Tests"
    assemblies=temp/"Assemblies"
    tests.mkdir(parents=True,exist_ok=True)
    assemblies.mkdir(parents=True,exist_ok=True)
    shutil.copyfile(root/"RimWorld/Tests/run_testload.py",tests/"run_testload.py")
    shutil.copyfile(dll,assemblies/"MinecraftRimLink.dll")
    (tests/"PowerCheck.cs").write_text(CS,encoding="utf8")
    (tests/"PowerCheck.java").write_text(JAVA,encoding="utf8")
    run([jdk/"bin/javac.exe","-J-Xmx96m","-encoding","UTF-8","--release","21","-classpath",jar,"-d",temp,tests/"PowerCheck.java"])
    java=[jdk/"bin/java.exe","-Xmx48m","-classpath",os.pathsep.join(map(str,(jar,temp))),"rimlink.PowerCheck"]
    rows=run(java)
    if len(rows)!=4: raise ValueError("Missing MC test vectors")
    refs=["System.Private.CoreLib.dll","System.Runtime.dll","System.Console.dll"]
    run([csc,"/nologo","/noconfig","/nostdlib+","/target:exe","/platform:x64","/codepage:65001","/out:"+str(tests/"TestLoad.dll"),
         *("/reference:"+str(game/ref) for ref in refs),tests/"PowerCheck.cs"])
    env=dict(os.environ,MINECRAFT_RIMLINK_DIR=str(temp/"mailbox"),ATLAS_POWER_TEST=";".join(rows))
    output=run([sys.executable,tests/"run_testload.py"],env)
    replies=[line[6:] for line in output if line.startswith("POWER ")]
    if len(replies)!=4: raise ValueError("Missing CLR responses")
    print(*run(java+replies),sep="\n")
