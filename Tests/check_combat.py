"""Feed MC's wire requests into the actual RimWorld DLL, then its replies into the MC JAR."""
import os
import subprocess
import sys
from pathlib import Path
from tempfile import TemporaryDirectory

root = Path(__file__).resolve().parents[1]
jdk = Path(sys.argv[1] if len(sys.argv)>1 else r"D:\Android\jdk21")
jar = root/"Minecraft/build/libs/rimlink-1.0.0-rc8.jar"
src = root/"Minecraft/src/test/java/rimlink/CombatTest.java"
link = root/"Minecraft/src/test/java/rimlink/LinkTest.java"

def run(argv,env=None):
    proc=subprocess.run(argv,cwd=root,capture_output=True,encoding="utf-8",errors="replace",env=env)
    if proc.returncode:
        raise RuntimeError(proc.stdout[-1200:] + proc.stderr[-1200:])
    return proc.stdout.splitlines()

with TemporaryDirectory(prefix="atlas-combat-") as temp:
    run([jdk/"bin/javac.exe","-J-Xmx96m","-encoding","UTF-8","--release","21","-classpath",jar,"-d",temp,src,link])
    java=[jdk/"bin/java.exe","-Xmx48m","-classpath",os.pathsep.join([str(jar),temp]),"rimlink.CombatTest"]
    requests=run(java)
    signals=java[:-1]+["rimlink.LinkTest"]
    calls=run(signals)
    if len(requests)!=8: raise ValueError("Expected eight combat requests")
    # All tests use transient fixtures. Keep game channels and saves outside this run.
    env=dict(os.environ,ATLAS_COMBAT_VECTORS=";".join(requests),ATLAS_LINK_VECTORS=";".join(calls),RIMLINK_ATLAS="1")
    import shutil
    for config in (root/"Integration").glob("atlas-*.tsv"):
        shutil.copyfile(config,Path(temp)/config.name)
    env["MINECRAFT_RIMLINK_DIR"]=str(Path(temp)/"mailbox")
    # Build the current test harness in isolation, even on a clean ZIP extraction.
    tests=Path(temp)/"Tests"
    dll=Path(temp)/"Assemblies/MinecraftRimLink.dll"
    tests.mkdir()
    dll.parent.mkdir()
    shutil.copyfile(root/"RimWorld/Assemblies/MinecraftRimLink.dll",dll)
    shutil.copyfile(root/"RimWorld/Tests/run_testload.py",tests/"run_testload.py")
    csc=Path(os.environ["WINDIR"])/"Microsoft.NET/Framework64/v4.0.30319/csc.exe"
    game=Path(os.environ.get("RIMWORLD_GAME_PATH",r"C:\Program Files (x86)\Steam\steamapps\common\RimWorld"))
    refs=["System.Private.CoreLib","System.Runtime","System.Collections","System.IO.FileSystem",
          "System.IO.Pipes","System.Threading.Tasks","System.Private.Xml","System.Xml.ReaderWriter",
          "System.Xml.XmlDocument","UnityStubs","Assembly-CSharp","System.Console","System.Text.Json","System.Memory"]
    run([csc,"/nologo","/noconfig","/nostdlib+","/target:exe","/platform:x64","/codepage:65001",
        "/out:"+str(tests/"TestLoad.dll"),"/reference:"+str(dll),
        *("/reference:"+str(game/(ref+".dll")) for ref in refs),root/"RimWorld/Tests/TestLoad.cs"])
    lines=run([sys.executable,tests/"run_testload.py",root/"Tests/vectors"],env)
    replies=[s.split(" ",1)[1] for s in lines if s.startswith("COMBAT_ECHO ")]
    if len(replies)!=8:raise ValueError("Incomplete confirmation by RimWorld")
    print(*run(java+replies),sep="\n")
    echoes=[s.split(" ",1)[1] for s in lines if s.startswith("LINK_ECHO ")]
    if len(echoes)!=4:raise ValueError("Incomplete map responses")
    print(*run(signals+echoes),sep="\n")
