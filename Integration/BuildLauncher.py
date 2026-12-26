"""Build the standalone Windows dashboard against the reviewed RC8 pair."""
import hashlib
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
OUT = ROOT.parent / "release" / "RimLink-Atlas-PCL.exe"
CSC = Path(os.environ["WINDIR"]) / "Microsoft.NET/Framework64/v4.0.30319/csc.exe"


def build(dest=OUT, test=False):
    version = "1.0.0-rc8"
    evidence = json.loads((ROOT / "Integration/Atlas/rc8-loot-check.json").read_text(encoding="utf8"))
    jar = ROOT / "Minecraft" / "build" / "libs" / ("rimlink-" + version + ".jar")
    dll = ROOT / "RimWorld" / "Assemblies" / "MinecraftRimLink.dll"
    keys = [hashlib.sha256(p.read_bytes()).hexdigest().upper() for p in (jar, dll)]
    if evidence["version"] != version or keys != [evidence["artifacts"][k] for k in ("jarSHA256", "dllSHA256")]:
        raise ValueError("Unverified mod binaries")
    dest.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="AtlasBuild-") as folder:
        src = Path(folder) / "Release.cs"
        binary = Path(folder) / dest.name
        src.write_text(f'''using System.Reflection;
[assembly:AssemblyTitle("RimLink Atlas")]
[assembly:AssemblyProduct("RimLink Atlas")]
[assembly:AssemblyFileVersion("1.0.0.8")]
[assembly:AssemblyInformationalVersion("{version}")]
namespace RimLink.AtlasLauncher {{
    internal static class Release {{
        internal const string Version="{version}", Jar="{keys[0]}", Dll="{keys[1]}";
    }}
}}''', encoding="utf8")
        cmd = [str(CSC), "/nologo", "/codepage:65001", "/optimize+", "/platform:x64", "/out:" + str(binary),
               "/reference:System.Windows.Forms.dll", "/reference:System.Drawing.dll",
               "/reference:System.IO.Compression.dll", "/reference:System.Management.dll"]
        if test:
            cmd += ["/target:exe", "/main:RimLink.AtlasLauncher.LauncherTests", str(ROOT / "Tests/LauncherTests.cs")]
        else:
            cmd += ["/target:winexe"]
        cmd += [str(src)] + [str(p) for p in sorted((ROOT / "Launcher").glob("*.cs"))]
        subprocess.run(cmd, check=True)
        shutil.copyfile(binary, dest)
    print(dest, hashlib.sha256(dest.read_bytes()).hexdigest())
    return dest


if __name__ == "__main__":
    build()
