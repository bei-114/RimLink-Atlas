"""Use the actual bridge libraries for blueprint messages. No game, save, or gameplay mailbox."""
from pathlib import Path
import base64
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
build = root / "Integration/rc8plans/fixture"
java = r"""
package rimlink;
import java.nio.file.*;
import java.util.*;
import rimlink.AtlasPlans.Query;
import rimlink.AtlasPlans.Report;
public class PlanCheck {
    static void check(boolean ok){if(!ok)throw new AssertionError("Unexpected construction report");}
    public static void main(String[] args)throws Exception{
        String token="0123456789abcdef0123456789abcdef";
        var output=new ArrayList<String>();
        var replies=args.length>0?Files.readAllLines(Path.of(args[0])):null;
        int n=0;
        for(int kind=0;kind<8;kind++)for(int turn=0;turn<(Query.rotates(kind)?4:1);turn++){
            var q=new Query(token,String.format("%032x",n+1),-3,7,kind,turn);
            if(replies==null){
                output.add(q.row().stripTrailing()+"|"+q.order(0,12000)+"|"+q.order(723,12000));
            }else{
                for(int mode=0;mode<6;mode++){
                    String row=replies.get(n*6+mode);
                    var r=Report.parse(new String[]{row},q,12000);
                    check(r!=null&&r.fresh(15000)&&!r.fresh(15001));
                    check(r.permits(0)==(mode==0)&&r.permits(723)==(mode==1)&&!r.permits(724));
                    check(r.info().equals("测试 "+mode)&&r.cost().equals("木材 ×5"));
                    check(Report.parse(new String[]{row,row},q,12000)==null);
                    check(Report.parse(new String[]{row.replace(token,"bad")},q,12000)==null);
                    check(Report.parse(new String[]{row.replace(q.key(),"bad")},q,12000)==null);
                    check(Report.parse(new String[]{row+"!"},q,12000)==null);
                }
            }
            n++;
        }
        check(n==17);
        if(replies==null)output.forEach(System.out::println);
        else System.out.println("PASS MC -> CLR -> MC blueprint previews: 8 choices, 17 footprints, 102 status replies, stale and malformed orders");
    }
}
"""
cs = r"""
using System;
using System.Reflection;
using System.Text;
using Verse;
public static class PlanCheck {
    const string peer="0123456789abcdef0123456789abcdef";
    const BindingFlags all=BindingFlags.NonPublic|BindingFlags.Public|BindingFlags.Instance|BindingFlags.Static;
    static Type t;
    static object Call(string name,params object[] a){return t.GetMethod(name,all).Invoke(null,a);}
    static void Check(bool ok){if(!ok)throw new Exception("Construction validation failure");}
    static void Set(object o,string name,object v){o.GetType().GetField(name,all).SetValue(o,v);}
    static int Field(object o,string name){return (int)o.GetType().GetField(name,all).GetValue(o);}
    static bool Valid(string text,object query,long stamp){
        return (bool)Call("ValidPlanOperation",text,query,stamp,0);
    }
    public static void Main(string[] args){
        t=Assembly.LoadFrom(args[0]).GetType("MinecraftRimLink.Atlas",true);
        Type report=t.GetNestedType("PlanReport",all);
        var rows=Encoding.UTF8.GetString(Convert.FromBase64String(Environment.GetEnvironmentVariable("ATLAS_PLAN_TEST"))).Split('\n');
        Check(rows.Length==17);
        foreach(string input in rows){
            var parts=input.Split('|');
            object q=Call("ParsePlan",new[]{parts[0]},peer);
            Check(q!=null);
            Check(Call("ParsePlan",new[]{parts[0],parts[0]},peer)==null);
            Check(Call("ParsePlan",new[]{parts[0]+"!"},peer)==null);
            Check(Call("ParsePlan",new[]{parts[0].Replace("\t-3\t","\t2147483647\t")},peer)==null);
            Check(Call("ParsePlan",new[]{parts[0]},peer.Replace('0','f'))==null);
            Check(Valid(parts[1],q,12000L)&&Valid(parts[2],q,18000L));
            Check(!Valid(parts[1],q,18001L)&&!Valid(parts[1],q,10999L));
            Check(!Valid(parts[1].Replace(",-3,",",3,"),q,12000L));
            Check(!Valid(parts[2].Replace(",723,",",-1,"),q,12000L));
            Check(!Valid(parts[1].Replace("plan,","remove,"),q,12000L));
            int kind=Field(q,"kind"),turn=Field(q,"turn"),sx=kind>=6?3:1,sz=kind==4?2:1;
            Check((bool)Call("PlanDimensions",kind,sx,sz)&&!(bool)Call("PlanDimensions",kind,4,4));
            var rect=GenAdj.OccupiedRect(new IntVec3(0,0,0),new Rot4(turn),sx,sz);
            string[] states={"ready","mine","queued","frame","built","blocked"};
            for(int mode=0;mode<states.Length;mode++){
                string state=states[mode];int id=mode==1?723:0;
                Check((bool)Call("SamePlan",0,state,id)==(mode==0));
                Check((bool)Call("SamePlan",723,state,id)==(mode==1));
                Check(!(bool)Call("SamePlan",724,state,id));
                var o=Activator.CreateInstance(report,true);
                Set(o,"minX",rect.minX);Set(o,"maxX",rect.maxX);Set(o,"minZ",-rect.maxZ);Set(o,"maxZ",-rect.minZ);
                Set(o,"state",state);Set(o,"id",id);Set(o,"info","测试 "+mode);Set(o,"cost","木材 ×5");
                Set(o,"progress",mode==4?100:mode==3?45:0);
                string text=(string)report.GetMethod("Row",all).Invoke(o,new[]{q});
                Console.WriteLine("PLAN "+Convert.ToBase64String(Encoding.UTF8.GetBytes(text.TrimEnd('\n'))));
            }
        }
        Check((bool)Call("PlanInRange",-12,16)&&!(bool)Call("PlanInRange",12,17)&&!(bool)Call("PlanInRange",Int32.MinValue,0));
    }
}
"""

def run(argv, **extra):
    env = dict(os.environ, MINECRAFT_RIMLINK_DIR=str(build / "mailbox"), **extra)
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
    (tests / "PlanCheck.cs").write_text(cs, encoding="utf8")
    (tests / "PlanCheck.java").write_text(java, encoding="utf8")
    run([jdk/"bin/javac.exe","-J-Xmx96m","-encoding","UTF-8","--release","21",
         "-classpath",str(classpath),"-d",tests,tests/"PlanCheck.java"])
    client = [jdk/"bin/java.exe","-Xmx48m","-classpath",os.pathsep.join([str(classpath),str(tests)]),"rimlink.PlanCheck"]
    data = base64.b64encode("\n".join(run(client)).encode()).decode()
    run([csc,"/nologo","/noconfig","/nostdlib+","/target:exe","/platform:x64","/codepage:65001",
         "/out:"+str(tests/"TestLoad.dll"), *("/reference:"+str(game/r) for r in
          ("System.Private.CoreLib.dll","System.Runtime.dll","System.Console.dll","Assembly-CSharp.dll","UnityStubs.dll")),
         tests/"PlanCheck.cs"])
    replies = [base64.b64decode(s[5:]).decode() for s in run(
        [sys.executable, tests/"run_testload.py"], ATLAS_PLAN_TEST=data) if s.startswith("PLAN ")]
    if len(replies)!=102:
        raise ValueError("Missing blueprint reports")
    sample = tests / "sample.txt"
    sample.write_text("\n".join(replies), encoding="utf8")
    print(*run(client+[sample]),sep="\n")

if __name__=="__main__":
    verify(jar,dll)
