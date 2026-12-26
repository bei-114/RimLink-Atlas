"""Exercise loot offers, original ownership, Scribe persistence and receipts without opening either game."""
from pathlib import Path
import os,shutil,subprocess,sys,tempfile

root=Path(__file__).resolve().parents[1]
jdk=Path(sys.argv[1] if len(sys.argv)>1 else r'D:\Android\jdk21')
game=Path(os.environ.get("RIMWORLD_GAME_PATH",r"C:\Program Files (x86)\Steam\steamapps\common\RimWorld"))
jar=root/"Minecraft/build/libs/rimlink-1.0.0-rc8.jar"
csc=Path(os.environ["WINDIR"])/"Microsoft.NET/Framework64/v4.0.30319/csc.exe"

def run(cmd):
    p=subprocess.run(cmd,capture_output=True,cwd=root,timeout=45)
    if p.stdout:print(p.stdout.decode("utf8","replace").strip())
    if p.returncode:raise RuntimeError(p.stderr.decode("utf8","replace")[-2000:])

with tempfile.TemporaryDirectory(prefix="Atlas-loot-") as name:
    lab=Path(name)
    tests=lab/"Tests"
    dll=lab/"Assemblies/MinecraftRimLink.dll"
    tests.mkdir()
    dll.parent.mkdir()
    shutil.copyfile(root/"RimWorld/Assemblies/MinecraftRimLink.dll",dll)
    shutil.copyfile(root/"RimWorld/Tests/run_testload.py",tests/"run_testload.py")
    refs=["System.Private.Xml","System.Xml.ReaderWriter","System.Xml.XmlDocument","System.Private.CoreLib","System.Runtime","System.Collections","System.Console","System.IO.FileSystem","Assembly-CSharp","UnityStubs"]
    run([csc,"/nologo","/noconfig","/nostdlib+","/target:exe","/platform:x64","/codepage:65001",
        "/out:"+str(tests/"TestLoad.dll"),"/reference:"+str(dll),*("/reference:"+str(game/(ref+".dll")) for ref in refs),
        root/"RimWorld/Tests/LootTest.cs"])
    run([jdk/"bin/javac.exe","-J-Xmx96m","-encoding","UTF-8","--release","21","-classpath",jar,"-d",lab,
         root/"Minecraft/src/test/java/rimlink/LootTest.java"])
    java=[jdk/"bin/java.exe","-Xmx48m","-classpath",os.pathsep.join([str(jar),name]),"rimlink.LootTest"]
    run(java+["send",lab])
    run([sys.executable,tests/"run_testload.py",lab])
    run(java+["receive",lab])
