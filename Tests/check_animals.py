"""Verify RC8 animal requests and observations using the two compiled modules and synthetic subjects."""
from contextlib import nullcontext
from pathlib import Path
from tempfile import TemporaryDirectory
import os
import shutil
import subprocess
import sys

root=Path(__file__).resolve().parents[1]
jdk=Path(sys.argv[1] if len(sys.argv)>1 else r"D:\Android\jdk21")
jar=Path(sys.argv[2] if len(sys.argv)>2 else root/"Minecraft/build/libs/rimlink-1.0.0-rc8.jar").resolve()
dll=Path(sys.argv[3] if len(sys.argv)>3 else root/"RimWorld/Assemblies/MinecraftRimLink.dll").resolve()
game=Path(os.environ.get("RIMWORLD_GAME_PATH",r"C:\Program Files (x86)\Steam\steamapps\common\RimWorld"))
csc=Path(os.environ["WINDIR"])/"Microsoft.NET/Framework64/v4.0.30319/csc.exe"

JAVA=r"""
package rimlink;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import rimlink.AtlasAnimals.Animal;
public class AnimalCheck {
    static final String peer="eeddaa5522110099eeddaa5522110099";
    static final String[] ops={"tame","cancel","maintain","guard","rescue","haul"};
    static void check(boolean ok){if(!ok)throw new AssertionError("Unexpected animal state");}
    public static void main(String[] args){
        if(args.length==0){
            for(String op:ops)System.out.println(Base64.getEncoder().encodeToString(Animal.request(peer,op,1750000000000L).getBytes(StandardCharsets.UTF_8)));
            return;
        }
        check(args.length==13);
        for(int i=0;i<args.length;i++){
            String row=new String(Base64.getDecoder().decode(args[i]),StandardCharsets.UTF_8).stripTrailing();
            var a=Animal.parse(new String[]{row},peer).get(i+1);
            check(a!=null&&a.food()==76&&a.wild()==32&&a.skill()==4&&a.risk()==12);
            check(a.menu().equals("果蔬、植物、饲料"));
            check(!a.allows("attack")&&!a.allows("slaughter")&&!a.allows("hunt"));
            for(String op:ops){
                boolean ok=i==0&&op.equals("tame")||i==1&&op.equals("cancel")||
                    i==2&&Animal.actions.contains(op)||i==12&&op.equals("haul");
                check(a.allows(op)==ok);
            }
            if(i==12)check(a.progress(0).equals("维持中")&&a.progress(1).equals("待训练")&&
                a.progress(2).equals("不适用")&&a.progress(3).equals("可申请"));
            check(Animal.parse(new String[]{row,row},peer).isEmpty());
            check(Animal.parse(new String[]{row.replace(peer,"old")},peer).isEmpty());
            check(Animal.parse(new String[]{row+"\t1"},peer).isEmpty());
            check(Animal.parse(new String[]{row.replace("\t76\t","\t101\t")},peer).isEmpty());
        }
        System.out.println("PASS JAR -> CLR -> JAR animal orders, 13 snapshots, food, training, protected targets, duplicate and stale data");
    }
}
"""

CS=r"""
using System;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Text;
using System.Collections.Generic;
using Verse;
using RimWorld;
public class Check {
    static Type t;
    static object Invoke(string name,params object[] args){return t.GetMethod(name,BindingFlags.NonPublic|BindingFlags.Static).Invoke(null,args);}
    static void Require(bool value){if(!value)throw new Exception("Bad animal rule");}
    const string peer="eeddaa5522110099eeddaa5522110099";
    static readonly string[] ops={"tame","cancel","maintain","guard","rescue","haul"};
    static bool IsRequest(string request,long now){return (bool)Invoke("AnimalAction",request,peer,now,null);}
    static TrainableDef Skill(string name){
        var d=(TrainableDef)RuntimeHelpers.GetUninitializedObject(typeof(TrainableDef));d.defName=name;
        d.prerequisites=new List<TrainableDef>();return d;
    }
    public static void Main(string[] args){
        t=Assembly.LoadFrom(args[0]).GetType("MinecraftRimLink.Atlas",true);
        const long time=1750000000000L;
        string[] requests=Environment.GetEnvironmentVariable("ATLAS_ANIMAL_TEST").Split(';');
        Require(requests.Length==ops.Length);
        for(int i=0;i<requests.Length;i++){
            string text=Encoding.UTF8.GetString(Convert.FromBase64String(requests[i]));
            object[] inputs={text,peer,time,null};
            Require((bool)Invoke("AnimalAction",inputs)&&(string)inputs[3]==ops[i]);
            Require(!IsRequest(text,time+5001)&&!IsRequest(text,time-501));
            Require(!IsRequest(text.Replace(peer,"wrong"),time)&&!IsRequest(text+",x",time));
            Require(!IsRequest(text.Replace(ops[i],"hunt"),time));
        }
        char[] team="WWCWWWWCVXXWC".ToCharArray();
        int[] flags={33,38,32,34,46,97,1,288,32,32,33,41,32};
        for(int i=0;i<flags.Length;i++){
            int can=i==12?11:15,wanted=i==12?3:0,learned=i==12?1:0;
            for(int n=0;n<ops.Length;n++){
                bool ok=i==0&&n==0||i==1&&n==1||i==2&&n>=2||i==12&&n==5;
                Require((bool)Invoke("AnimalAllowed",team[i],flags[i],can,wanted,ops[n])==ok);
            }
            string row=(string)Invoke("AnimalRow",peer,i+1,team[i],259,76,32,4,12,flags[i],can,wanted,learned);
            Console.WriteLine("ANIMAL "+Convert.ToBase64String(Encoding.UTF8.GetBytes(row)));
        }
        var original=(Designation)RuntimeHelpers.GetUninitializedObject(typeof(Designation));
        var replacement=(Designation)RuntimeHelpers.GetUninitializedObject(typeof(Designation));
        Require((bool)Invoke("SameTameMark",original,original,false));
        Require(!(bool)Invoke("SameTameMark",original,replacement,false));
        Require(!(bool)Invoke("SameTameMark",original,original,true));
        Require(!(bool)Invoke("SameTameMark",original,null,false));
        var haul=Skill("Haul");var guard=Skill("Obedience");
        guard.prerequisites.Add(Skill("Tameness"));haul.prerequisites.Add(guard);
        Require((bool)Invoke("KnownTraining",haul,0));
        guard.prerequisites.Add(Skill("Release"));Require(!(bool)Invoke("KnownTraining",haul,0));
        guard.prerequisites.Clear();guard.prerequisites.Add(haul);Require(!(bool)Invoke("KnownTraining",haul,0));
        foreach(var method in t.GetMethods(BindingFlags.NonPublic|BindingFlags.Instance|BindingFlags.Static|BindingFlags.DeclaredOnly)){
            if(method.Name.Contains("Animal")||method.Name=="HandlerBusy"||method.Name=="Training"||method.Name=="PruneTameMarks")
                RuntimeHelpers.PrepareMethod(method.MethodHandle);
        }
        Console.WriteLine("AN_OK");
    }
}
"""

def run(args,env=None):
    proc=subprocess.run(args,cwd=root,capture_output=True,env=env)
    if proc.returncode:raise RuntimeError((proc.stdout+proc.stderr)[-2400:].decode(errors="replace"))
    return proc.stdout.decode(errors="replace").splitlines()

with (nullcontext(sys.argv[4]) if len(sys.argv)>4 else TemporaryDirectory(prefix="atlas-animals-")) as folder:
    temp=Path(folder).resolve()
    tests=temp/"Tests"
    assemblies=temp/"Assemblies"
    tests.mkdir(parents=True,exist_ok=True)
    assemblies.mkdir(parents=True,exist_ok=True)
    shutil.copyfile(root/"RimWorld/Tests/run_testload.py",tests/"run_testload.py")
    shutil.copyfile(dll,assemblies/"MinecraftRimLink.dll")
    (tests/"AnimalCheck.cs").write_text(CS,encoding="utf8")
    (tests/"AnimalCheck.java").write_text(JAVA,encoding="utf8")
    run([jdk/"bin/javac.exe","-J-Xmx96m","-encoding","UTF-8","--release","21","-classpath",jar,"-d",temp,tests/"AnimalCheck.java"])
    java=[jdk/"bin/java.exe","-Xmx48m","-classpath",os.pathsep.join(map(str,(jar,temp))),"rimlink.AnimalCheck"]
    requests=run(java)
    if len(requests)!=6:raise ValueError("Missing MC requests")
    refs=["System.Private.CoreLib.dll","System.Runtime.dll","System.Collections.dll","System.Console.dll","Assembly-CSharp.dll","UnityStubs.dll"]
    run([csc,"/nologo","/noconfig","/nostdlib+","/target:exe","/platform:x64","/codepage:65001","/out:"+str(tests/"TestLoad.dll"),
         *("/reference:"+str(game/ref) for ref in refs),tests/"AnimalCheck.cs"])
    env=dict(os.environ,MINECRAFT_RIMLINK_DIR=str(temp/"mailbox"),ATLAS_ANIMAL_TEST=";".join(requests))
    output=run([sys.executable,tests/"run_testload.py"],env)
    replies=[line[7:] for line in output if line.startswith("ANIMAL ")]
    if len(replies)!=13 or "AN_OK" not in output:raise ValueError("Missing animal observations")
    print(*run(java+replies),sep="\n")
