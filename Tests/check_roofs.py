"""Verify O rows, coverage boundaries, stale orders, and the Java/C# roof state alphabet."""
from pathlib import Path
import os
import shutil
import subprocess
import sys

root = Path(__file__).resolve().parents[1]
jdk = Path(sys.argv[1] if len(sys.argv) > 1 else r"D:\Android\jdk21")
game = Path(os.environ.get("RIMWORLD_GAME_PATH", r"C:\Program Files (x86)\Steam\steamapps\common\RimWorld"))
jar = root / "Minecraft/build/libs/rimlink-1.0.0-rc8.jar"
dll = root / "RimWorld/Assemblies/MinecraftRimLink.dll"
csc = Path(os.environ["WINDIR"]) / "Microsoft.NET/Framework64/v4.0.30319/csc.exe"
build = root / "Integration/rc7checks/roofs/fixture"
cs = r"""
using System;
using System.Reflection;
public static class RoofCheck {
    const string token="0123456789abcdef0123456789abcdef";
    static Type atlas;
    static object Call(string name,params object[] a) {
        return atlas.GetMethod(name,BindingFlags.NonPublic|BindingFlags.Static).Invoke(null,a);
    }
    static void Check(bool ok){if(!ok)throw new Exception("Unexpected roof rule");}
    static char Code(bool built,bool natural,bool thick,bool blocked,bool pending,bool ours){
        return (char)Call("RoofCode",built,natural,thick,blocked,pending,ours);
    }
    public static void Main(string[] args){
        atlas=Assembly.LoadFrom(args[0]).GetType("MinecraftRimLink.Atlas",true);
        string row="O\t1\t"+token;
        Check((bool)Call("RoofRequest",new string[]{row},token));
        foreach(string[] bad in new[]{new string[]{row,row},new string[]{row+"!"},new string[]{"O\t2\t"+token},new string[0]})
            Check(!(bool)Call("RoofRequest",bad,token));
        Check(!(bool)Call("RoofRequest",new string[]{row},token.Replace('0','f')));
        string[] a=new string[]{"roof","0","0","build",token,"10000"};
        Check((bool)Call("RoofArgs",a,token,10000L));
        a[3]="cancel";
        Check((bool)Call("RoofArgs",a,token,16000L));
        Check(!(bool)Call("RoofArgs",a,token,16001L));
        Check(!(bool)Call("RoofArgs",a,token,8999L));
        Check(!(bool)Call("RoofArgs",a,token.Replace('0','f'),10000L));
        a[3]="remove";Check(!(bool)Call("RoofArgs",a,token,10000L));
        Check((bool)Call("RoofRange",-24,24,0,0));
        Check(!(bool)Call("RoofRange",25,0,0,0));
        Check(!(bool)Call("RoofRange",Int32.MinValue,0,0,0));
        char[] data=new string('-',2401).ToCharArray();
        data[0]=Code(true,false,false,false,false,false);
        data[48]=Code(true,true,false,false,false,false);
        data[2352]=Code(true,true,true,true,true,true);
        data[2400]=Code(false,false,false,true,true,true);
        data[1200]=Code(false,false,false,false,true,true);
        data[1201]=Code(false,false,false,false,true,false);
        data[1202]='.';
        Console.WriteLine("O\t1\t"+token+"\t-15\t11\t"+new string(data));
    }
}
"""
java = r"""
package rimlink;
import java.nio.file.*;
import rimlink.AtlasRoofs.Survey;

public class RoofCheck {
    static void check(boolean ok){if(!ok)throw new AssertionError("Roof frame mismatch");}
    public static void main(String[] args)throws Exception{
        String peer="0123456789abcdef0123456789abcdef";
        var world=new WorldGrid.Bounds(250,250,125,125);
        String row=Files.readString(Path.of(args[0]));
        var grid=Survey.parse(new String[]{row},peer,world,10000);
        check(grid!=null&&grid.fresh(13000)&&!grid.fresh(13001));
        check(grid.at(-39,-13)=='C'&&grid.at(9,-13)=='R'&&grid.at(-39,35)=='H'&&grid.at(9,35)=='n');
        check(grid.at(-15,11)=='p'&&grid.at(-14,11)=='b'&&grid.at(-13,11)=='.'&&grid.at(-12,11)=='-');
        check(grid.at(-40,-13)=='.'&&grid.at(10,35)=='.'&&grid.at(Integer.MAX_VALUE,0)=='.');
        for(String invalid:new String[]{row+"!",row.replace('H','!'),row.replace("-15","-126"),row.substring(0,row.length()-1)})
            check(Survey.parse(new String[]{invalid},peer,world,10000)==null);
        check(Survey.parse(new String[]{row,row},peer,world,10000)==null);
        check(Survey.parse(new String[]{row},peer.replace('f','0'),world,10000)==null);
        System.out.println("PASS CLR -> Java roofs: 49x49, 8 states, corner orientation, bounds, expired requests, duplicates and reset");
    }
}
"""

def run(argv):
    env = dict(os.environ, MINECRAFT_RIMLINK_DIR=str(build / "mailbox"))
    p = subprocess.run(argv, cwd=build, env=env, capture_output=True, encoding="utf8", errors="replace")
    if p.returncode:
        raise RuntimeError((p.stdout + p.stderr)[-1800:])
    return p.stdout.splitlines()

def verify(classpath, assembly):
    tests, assemblies = build / "Tests", build / "Assemblies"
    tests.mkdir(parents=True, exist_ok=True)
    assemblies.mkdir(exist_ok=True)
    shutil.copyfile(root / "RimWorld/Tests/run_testload.py", tests / "run_testload.py")
    shutil.copyfile(assembly, assemblies / "MinecraftRimLink.dll")
    (tests / "RoofCheck.cs").write_text(cs, encoding="utf8")
    (tests / "RoofCheck.java").write_text(java, encoding="utf8")
    run([csc,"/nologo","/noconfig","/nostdlib+","/target:exe","/platform:x64","/codepage:65001",
         "/out:"+str(tests/"TestLoad.dll"), *("/reference:"+str(game/r) for r in
          ("System.Private.CoreLib.dll","System.Runtime.dll","System.Console.dll")), tests/"RoofCheck.cs"])
    rows = [s for s in run([sys.executable, tests/"run_testload.py"]) if s.startswith("O\t")]
    if len(rows)!=1:
        raise ValueError("No roof reply from the DLL")
    sample = tests / "sample.txt"
    sample.write_text(rows[0], encoding="utf8")
    run([jdk/"bin/javac.exe","-J-Xmx96m","-encoding","UTF-8","--release","21",
         "-classpath",str(classpath),"-d",tests,tests/"RoofCheck.java"])
    print(*run([jdk/"bin/java.exe","-Xmx48m","-classpath",os.pathsep.join([str(classpath),str(tests)]),
                "rimlink.RoofCheck",sample]),sep="\n")

if __name__=="__main__":
    verify(jar,dll)
