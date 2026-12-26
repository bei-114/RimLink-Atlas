"""Package the bridge and procedural preview. No game folders, user data or private screenshots."""
from pathlib import Path
import hashlib,zipfile,io,argparse
parser=argparse.ArgumentParser(description=__doc__)
parser.add_argument("--one-click",action="store_true",help="Build the Windows launcher and a separate local startup edition.")
options=parser.parse_args()
root=Path(__file__).resolve().parents[1]
patterns="""README.md PROTOCOL.md Launch-Minecraft.cmd Launch-RimWorld.cmd Atlas-Monitor.cmd Backup-Atlas.cmd
Integration/Start-Gameplay.ps1 Integration/Update-AtlasClient.ps1 Integration/Backup-Pair.ps1
Integration/monitor.py Integration/WorldMap.py Integration/world-map-template.html Integration/Build-Release.py Integration/Inspect-TestWorld.py Integration/check-mods.py
Integration/atlas-blocks.tsv Integration/atlas-goods.tsv Integration/atlas-defs.tsv
Integration/atlas-races.tsv Integration/check-races.py Integration/Atlas/races.json Integration/Atlas/races.png
Integration/STATUS.md Integration/protection.json Integration/Atlas/live-check.json Integration/Atlas/world-check.json Integration/Atlas/rc6-check.json Integration/Atlas/rc7-check.json Integration/Atlas/rc8-check.json Integration/Atlas/rc8-pcl-check.json Integration/Atlas/rc8-local-check.json Integration/Atlas/rc8-down-check.json Integration/Atlas/rc8-care-check.json Integration/Atlas/rc8-loot-check.json
Integration/Atlas/mods.json Integration/Atlas/verified.json Integration/Atlas/rw-first.log
Integration/Atlas/rw-final.log Integration/Atlas/mc-final.log Integration/Atlas/first-colony.frame
Integration/Atlas/first-grid.txt Integration/Atlas/rain.frame Integration/Atlas/survey.txt
Minecraft/src/**/*.java Minecraft/src/main/resources/assets/rimlink/**/*.json Minecraft/src/main/resources/data/minecraft/tags/block/**/*.json Minecraft/src/main/resources/pack.mcmeta Minecraft/src/main/resources/META-INF/mods.toml
Minecraft/build.ps1 Minecraft/build/libs/rimlink-1.0.0-rc8.jar
RimWorld/Build.ps1 RimWorld/Source/*.cs RimWorld/Defs/*.xml RimWorld/About/About.xml
RimWorld/Assemblies/MinecraftRimLink.dll RimWorld/Tests/TestLoad.cs RimWorld/Tests/CareTest.cs RimWorld/Tests/LootTest.cs RimWorld/Tests/run_testload.py
Tests/protocol_vectors.py Tests/ACCEPTANCE.md Tests/check_atlas.py Tests/check_combat.py Tests/check_care.py Tests/check_loot.py Tests/check_climate.py Tests/check_trade.py Tests/check_power.py Tests/check_roofs.py Tests/check_restock.py Tests/check_production.py Tests/check_animals.py Tests/check_native_surface.py Tests/check_plans.py Tests/vectors/*.xml Tests/vectors/manifest.json""".split()
patterns.extend(["Launcher/*.cs","Launcher/OneClick.txt","Launcher/Update-RimLink.cmd","Integration/Update-AtlasPair.ps1","Tests/check_pair_update.py","Integration/BuildLauncher.py","Tests/LauncherTests.cs","Tests/check_launcher.py"])
files={}
for pat in patterns:
    paths=sorted(root.glob(pat))
    if not paths:raise FileNotFoundError(pat)
    for p in paths:
        name=p.relative_to(root).as_posix()
        if not p.is_file() or not p.resolve().is_relative_to(root) or name in files:raise ValueError(name)
        raw=p.read_bytes()
        if 'Integration/Atlas/' in name and (b'MC1\t' in raw or b'player=' in raw or b'Users\\' in raw):
            raise ValueError('Private diagnostic content: '+name)
        files[name]=raw
jar=next(data for n,data in files.items() if n.endswith('.jar'))
with zipfile.ZipFile(io.BytesIO(jar)) as z:
    resources={name.split('/resources/',1)[1]:raw for name,raw in files.items() if '/resources/' in name}
    if z.testzip() or not all(n in resources or n in ('META-INF/MANIFEST.MF',) or n.endswith('/') or (n.startswith('rimlink/') and n.endswith('.class') and 'Trial' not in n) for n in z.namelist()):raise ValueError('Unexpected client contents')
    for name,raw in resources.items():
        if z.read(name)!=raw:raise ValueError('Resource mismatch '+name)
    for n in ['Atlas','AtlasView','Goods','RimLinkMod','RaceProfiles','RaceGeometry','PortraitFeed','ClientPortraits','AtlasBody','AtlasControls','Encounters','WorldSurface','WorldGrid','WorldDetails','CombatRules','AtlasClimate','AtlasLink','LinkWire','AtlasSweep','ColonyMap','AtlasPower','AtlasRoofs','AtlasRepair','DepotStock','AtlasAnimals','AtlasPlans','AtlasProduction','ProductionScreen','AtlasSoil','SoilPolicy','GroundScreen','AtlasGround','CenterReview','CenterScreen','AtlasLaunch','CareWire','AtlasCare','CareScreen','LootWire','AtlasLoot','LootScreen','LootView','LootItem']:
        if 'rimlink/'+n+'.class' not in z.namelist():raise ValueError(n)
for binary in (jar,files['RimWorld/Assemblies/MinecraftRimLink.dll']):
    expected=hashlib.sha256(binary).hexdigest().upper()
    if ("$expected='"+expected+"'").encode() not in files['Integration/Update-AtlasClient.ps1']:
        raise ValueError("Build differs from reviewed upgrade artifact. Refresh Update-AtlasClient.ps1 only after verification.")
files['SHA256SUMS.txt']=''.join(hashlib.sha256(files[k]).hexdigest()+'  '+k+'\n' for k in sorted(files)).encode()
contents={'SharedWorld/'+name:raw for name,raw in files.items()}
if options.one_click:
    from BuildLauncher import build,OUT
    sources=list((root/'Launcher').glob('*.cs'))+[root/'Integration/BuildLauncher.py',root/'Integration/Atlas/rc8-loot-check.json']
    if not OUT.is_file() or any(p.stat().st_mtime_ns>OUT.stat().st_mtime_ns for p in sources):build()
    contents['RimLink-Atlas-PCL.exe']=OUT.read_bytes()
    contents['使用说明.txt']=files['Launcher/OneClick.txt']
    contents['Update-RimLink.cmd']=files['Launcher/Update-RimLink.cmd']
    keys=('RimLink-Atlas-PCL.exe','Update-RimLink.cmd','使用说明.txt','SharedWorld/SHA256SUMS.txt')
    contents['SHA256SUMS.txt']=''.join(hashlib.sha256(contents[k]).hexdigest()+'  '+k+'\n' for k in keys).encode()
buf=io.BytesIO()
with zipfile.ZipFile(buf,'w',compression=zipfile.ZIP_DEFLATED) as z:
    for n,data in sorted(contents.items()):z.writestr(n,data)
with zipfile.ZipFile(buf) as z:
    if z.testzip() or len(z.namelist())!=len(contents):raise ValueError('Invalid ZIP')
    for n,data in contents.items():
        if z.read(n)!=data:raise ValueError(n)
suffix='-Loot' if options.one_click else '-Loot-mods'
out=root.parent/'release'/('RimLink-Atlas-1.0.0-rc8'+suffix+'.zip')
out.parent.mkdir(exist_ok=True)
out.write_bytes(buf.getvalue())
print(out,len(contents),'files',out.stat().st_size,'bytes',hashlib.sha256(out.read_bytes()).hexdigest())
