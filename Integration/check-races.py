"""Read-only definition audit for the optional Atlas visual table. Never loads mod assemblies."""
from pathlib import Path
import argparse, json,re
import xml.etree.ElementTree as ET

HERE=Path(__file__).resolve().parent
WS=Path(r'C:\Program Files (x86)\Steam\steamapps\workshop\content\294100')
BIO=Path(r'C:\Program Files (x86)\Steam\steamapps\common\RimWorld\Data\Biotech')
def rules():
    owner=None
    out={}
    for line in (HERE/'atlas-races.tsv').read_text('utf-8-sig').splitlines():
        head=re.fullmatch(r'# (\d+) ([a-zA-Z0-9_.-]+)',line)
        if head:owner=head.groups()
        if not line.strip() or line.startswith('#'): continue
        kind,name,details,scale=line.split('\t')
        if kind not in ('race','gene','xeno') or not (65<=int(scale)<=145):raise ValueError(name)
        if kind=='gene':owner=('biotech','ludeon.rimworld.biotech')
        key=(kind,name)
        if key in out or not owner:raise ValueError('Duplicate or unscoped '+name)
        out[key]=owner
    return out
def roots(mod):
    paths=['','1.7','Common']
    index=mod/'LoadFolders.xml'
    if index.is_file():
        listed=[node.text.strip().strip('/') for node in ET.parse(index).findall('.//v1.7/li') if node.text]
        if listed:paths=listed
    for sub in dict.fromkeys(paths):
        path=(mod/sub/'Defs').resolve()
        if path.is_relative_to(mod.resolve()) and path.is_dir():yield path
def definitions(mod):
    for folder in roots(mod):
        for f in folder.rglob('*.xml'):
            if f.stat().st_size>3000000:continue
            raw=f.read_bytes()
            if b'<!DOCTYPE' in raw or not any(p in raw for p in (b'ThingDef_AlienRace',b'XenotypeDef',b'GeneDef',b'Humanlike')):continue
            try:tree=ET.fromstring(raw)
            except ET.ParseError:continue
            for n in tree:
                name=n.findtext('defName')
                if not name or n.get('Abstract','false').lower()=='true':continue
                if n.tag=='AlienRace.ThingDef_AlienRace' or (n.tag=='ThingDef' and n.findtext('race/intelligence')=='Humanlike'):yield 'race',name
                elif n.tag=='XenotypeDef':yield 'xeno',name
                elif n.tag=='GeneDef':yield 'gene',name
def inspect(ws=WS,bio=BIO,profile=HERE/'AtlasColony/Config/ModsConfig.xml'):
    active={n.text.lower() for n in ET.parse(profile).findall('./activeMods/li') if n.text} if profile.is_file() else set()
    mapping=rules()
    modules=[]
    for owner in dict.fromkeys(mapping.values()):
        no,package=owner
        target=bio if no=='biotech' else ws/no
        wanted={key for key in mapping if mapping[key]==owner}
        eligible=False
        try:
            if no=='biotech':eligible=(bio/'Defs').is_dir()
            else:
                meta=ET.parse(target/'About/About.xml')
                eligible=(meta.findtext('packageId') or '').lower()==package.lower() and meta.find(".//supportedVersions/li[.='1.7']") is not None
            matched=wanted.intersection(definitions(target)) if eligible else set()
        except (OSError,ET.ParseError):matched=set()
        modules.append(dict(package=package,activeInProfile=package.lower() in active,
            verified=sorted(key[1] for key in matched),unverified=sorted(key[1] for key in wanted-matched)))
    return {'staticOnly':True,'rules':len(mapping),'checked':sum(len(m['verified']) for m in modules),
            'byKind':{kind:sum(1 for k in mapping if k[0]==kind) for kind in ('race','xeno','gene')},
            'HARactive':'erdelf.humanoidalienraces' in active,'profiles':modules}
if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('--workshop',type=Path,default=WS)
    p.add_argument('--biotech',type=Path,default=BIO)
    p.add_argument('--profile',type=Path,default=HERE/'AtlasColony/Config/ModsConfig.xml')
    p.add_argument('--strict',action='store_true')
    args=p.parse_args()
    report=inspect(args.workshop,args.biotech,args.profile)
    print(json.dumps(report,indent=2))
    if args.strict and report['checked']!=report['rules']:raise SystemExit(1)