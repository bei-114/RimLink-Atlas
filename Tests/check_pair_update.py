"""Exercise the paired RC8 updater only against private, synthetic installations."""
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile

ROOT = Path(__file__).resolve().parents[1]
SCRIPT = (ROOT / 'Integration/Update-AtlasPair.ps1').read_text(encoding='utf-8-sig')
JAR = 'rimlink-1.0.0-rc8.jar'
DLL = 'MinecraftRimLink.dll'

def sha(data):
    return hashlib.sha256(data).hexdigest().upper()

def main():
    with tempfile.TemporaryDirectory(prefix="Atlas update [test] ") as name:
        lab = Path(name)
        integration = lab / "Integration"
        (integration / 'Atlas').mkdir(parents=True)
        pcl, game = lab / 'PCL', lab / 'RimWorld'
        jar = pcl / '.minecraft/versions/RimLinkAtlas/mods' / JAR
        mod = game / 'Mods/MinecraftRimLinkDemo'
        dll = mod / 'Assemblies' / DLL
        incoming = lab / 'Minecraft/build/libs' / JAR
        lib = lab / 'RimWorld/Assemblies' / DLL
        script = integration / 'Update-AtlasPair.ps1'
        for f in [incoming, lib, jar, dll]:
            f.parent.mkdir(parents=True, exist_ok=True)
        (mod / '.rimlink-demo-owned').touch()
        old = (b'old-jar', b'old-dll')
        new = (b'new-jar', b'new-dll')
        for pair, data in [((jar,dll),old), ((incoming,lib),new)]:
            for f, contents in zip(pair, data):
                f.write_bytes(contents)
        (integration / 'Atlas/rc8-loot-check.json').write_text(json.dumps({"artifacts":{
            "jarSHA256":sha(new[0]), "dllSHA256":sha(new[1]),
            "previousRC8Jars":[sha(old[0])], "previousRC8Dlls":[sha(old[1])],
        }}),encoding='utf8')
        def run(ok, verify=False, busy=False, locked=False):
            # Mock only the process list in the sandbox. An actual file handle denies DLL replacement.
            fake = "function Get-Process { return " + ("[pscustomobject]@{ProcessName='RimWorld'}" if busy else "$null") + " }\n"
            if locked:
                fake += "$lock = [IO.File]::Open((Join-Path $RimWorldDirectory 'Mods\\MinecraftRimLinkDemo\\Assemblies\\MinecraftRimLink.dll'),[IO.FileMode]::Open,[IO.FileAccess]::Read,[IO.FileShare]::Read)\n"
            text = SCRIPT.replace("function Assert-AtlasGamesClosed",fake+"function Assert-AtlasGamesClosed",1)
            assert text!=SCRIPT
            script.write_text(text,encoding='utf-8-sig')
            cmd=['powershell.exe','-NoProfile','-ExecutionPolicy','Bypass','-File',script,'-PclDirectory',pcl,'-RimWorldDirectory',game]
            if verify: cmd.append('-CheckOnly')
            result=subprocess.run(cmd,capture_output=True,timeout=20)
            assert (result.returncode==0)==ok,(result.stdout,result.stderr)
            assert not list(lab.rglob('*.tmp'))
            return jar.read_bytes(),dll.read_bytes()
        assert run(True, verify=True)==old
        assert run(False, busy=True)==old
        dll.write_bytes(b"custom")
        assert run(False)==(old[0],b"custom")
        dll.write_bytes(old[1])
        lib.write_bytes(b"bad")
        assert run(False)==old
        lib.write_bytes(new[1])
        assert run(False,locked=True)==old
        assert not list(lab.rglob("*.previous"))
        assert run(True)==new
        assert run(True)==new
        assert sorted(p.read_bytes() for p in lab.rglob('*.previous'))==sorted(old)
        print('PASS paired update: preview, busy game, custom DLL, tamper, locked DLL rollback, install, rerun, backups')

if __name__=="__main__":
    main()
