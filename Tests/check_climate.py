"""Exercise K requests via the packaged MC JAR and RW DLL with isolated synthetic fields only."""
import os
import shutil
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory

root = Path(__file__).resolve().parents[1]
jdk = Path(sys.argv[1] if len(sys.argv) > 1 else r"D:\Android\jdk21")
game = Path(os.getenv("RIMWORLD_GAME_PATH", r"C:\Program Files (x86)\Steam\steamapps\common\RimWorld"))
csc = Path(os.environ["WINDIR"]) / "Microsoft.NET/Framework64/v4.0.30319/csc.exe"
jar = root / "Minecraft/build/libs/rimlink-1.0.0-rc8.jar"
source = root / "Minecraft/src/test/java/rimlink/ClimateTest.java"
dll = root / "RimWorld/Assemblies/MinecraftRimLink.dll"
harness = r"""
using System;
using System.Text;
using System.Reflection;

public static class TestClimate {
    static Type t;
    static object subject;
    const BindingFlags flags=BindingFlags.NonPublic|BindingFlags.Instance|BindingFlags.Static;
    static object Call(string method,params object[] args){
        return t.GetMethod(method,flags).Invoke(subject,args);
    }
    static void Set(string name,object state){t.GetField(name,flags).SetValue(subject,state);}
    static void Verify(bool ok){if(!ok)throw new Exception("Unexpected environment transition");}
    static long Now(){return DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();}
    static bool Accept(params string[] rows){
        long stamp=Now();return (bool)Call("AcceptClimate",rows,stamp,stamp);
    }
    public static void Main(string[] args){
        t=Assembly.LoadFrom(args[0]).GetType("MinecraftRimLink.Atlas",true);
        subject=Activator.CreateInstance(t,true);
        const string peer="0123456789abcdef0123456789abcdef";
        Set("fightPeer",peer);
        Set("climate",true);
        Verify(Accept("B\t1\t0\t0"));
        string[] vector=Environment.GetEnvironmentVariable("ATLAS_SKY_TEST").Split(';');
        Verify(vector.Length==7);
        int[] ticks={0,15000,30000,45000,59999,60000,75000};
        for(int i=0;i<7;i++){
            if(i==1||i==2||i==6)Call("CycleClimateWeather");
            if(i==3||i==4||i==5)Call("CycleClimateClock");
            if(i==6)Set("skyExpiry",0L);
            int phase=(int)Call("SolarPhase",ticks[i]);
            var row=new StringBuilder();
            Call("AppendSkyRow",row,phase,i%3);
            string reply=row.ToString().TrimEnd('\n');
            Console.WriteLine("SKY "+Convert.ToBase64String(Encoding.UTF8.GetBytes(reply)));
            string input=Encoding.UTF8.GetString(Convert.FromBase64String(vector[i]));
            Verify(!Accept(input,input));
            Verify(!Accept(input.Replace(peer,"wrong")));
            Verify(!Accept(input+"x"));
            Verify(!(bool)Call("AcceptClimate",new[]{input},Now()-4000L,Now()));
            Verify(Accept(input)==(i==1));
            Verify(Accept(input)==(i==1));
            Verify(!Accept("B\t1\t0\t0"));
        }
        Call("ResetClimate");
        Verify(Accept("B\t1\t0\t0"));
    }
}
"""

def run(args, env=None):
    result = subprocess.run(args, cwd=root, capture_output=True, env=env)
    if result.returncode:
        raise RuntimeError((result.stdout + result.stderr)[-1800:].decode(errors="replace"))
    return result.stdout.decode(errors="replace").splitlines()

with TemporaryDirectory(prefix="atlas-weather-") as workspace:
    temp = Path(workspace)
    tests = temp / "Tests"
    assemblies = temp / "Assemblies"
    tests.mkdir()
    assemblies.mkdir()
    shutil.copyfile(dll, assemblies / dll.name)
    shutil.copyfile(root / "RimWorld/Tests/run_testload.py", tests / "run_testload.py")
    (tests / "TestClimate.cs").write_text(harness, encoding="utf8")
    run([jdk/"bin/javac.exe", "-J-Xmx96m", "-encoding", "UTF-8", "--release", "21",
         "-classpath", jar, "-d", temp, source])
    java = [jdk/"bin/java.exe", "-Xmx48m", "-classpath", os.pathsep.join(map(str, (jar,temp))), "rimlink.ClimateTest"]
    samples = run(java)
    if len(samples) != 7:
        raise ValueError("Missing MC frame")
    refs = ["System.Private.CoreLib.dll","System.Runtime.dll","System.Console.dll"]
    run([csc, "/nologo", "/noconfig", "/nostdlib+", "/target:exe", "/platform:x64", "/codepage:65001",
         "/out:"+str(tests/"TestLoad.dll"), *("/reference:"+str(game/ref) for ref in refs), tests/"TestClimate.cs"])
    env = dict(os.environ, MINECRAFT_RIMLINK_DIR=str(temp/"mailbox"), ATLAS_SKY_TEST=";".join(samples))
    outputs = run([sys.executable, tests/"run_testload.py"], env)
    responses = [line[4:] for line in outputs if line.startswith("SKY ")]
    if len(responses) != len(samples):
        raise ValueError("Missing RimWorld sample")
    print(*run(java + responses), sep="\n")
