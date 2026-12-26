"""Read-only check for Atlas mapping files and locally installed RimWorld 1.7 mod definitions."""
import argparse, json, re
from pathlib import Path
import xml.etree.ElementTree as ET

HERE=Path(__file__).resolve().parent
ID=r'[a-z0-9_.-]+:[a-z0-9_./-]+'
DEF=r'[a-zA-Z0-9_.-]{1,96}'
def parse(root):
    groups={}
    for name in ['goods','blocks','defs']:
        path=root/('atlas-'+name+'.tsv')
        if path.stat().st_size>32768: raise ValueError(f'{name} exceeds 32 KiB')
        lines=path.read_text('utf-8').splitlines()
        mappings={}
        used_items={'minecraft:iron_ingot','minecraft:wheat','minecraft:oak_log','minecraft:air'}
        used_defs={'Steel','WoodLog','RawCorn'}
        mod=None
        for num,line in enumerate(lines,1):
            match=re.fullmatch(r'# (\d+) ([a-zA-Z0-9_.-]+)',line)
            if match:mod=match.groups()
            if not line.strip() or line.startswith('#'):continue
            row=line.split('\t')
            key=row[0]
            reason=f'{path.name} line {num}'
            if key in mappings:raise ValueError(reason+' duplicate name')
            if name=='goods':
                if len(row)!=3 or not re.fullmatch('[a-z][a-z0-9_]{0,31}',key) or key in ['wood','iron','food'] or len(mappings)>=128:raise ValueError(reason+' invalid commodity')
                if row[1] in used_items or row[2] in used_defs or not re.fullmatch(ID,row[1]) or not re.fullmatch(DEF,row[2]):raise ValueError(reason+' duplicate or invalid ID')
                used_items.add(row[1]);used_defs.add(row[2])
                mappings[key]=row[1:]
            else:
                if len(row)!=2 or not re.fullmatch(ID if name=='blocks' else DEF,key) or not re.fullmatch('[gsbrpwdf~WDTCL]',row[1]):raise ValueError(reason+' invalid mapping')
                mappings[key]=(row[1],mod)
        groups[name]=mappings
    return groups

def inspect(root,workshop):
    config=root/'AtlasColony/Config/ModsConfig.xml'
    active={n.text.lower() for n in ET.parse(config).findall('./activeMods/li') if n.text} if config.exists() else set()
    maps=parse(root)
    requests={}
    for key,(code,group) in maps['defs'].items():
        if group:requests.setdefault(group,{})[key]=code
    report={'aliases':{k:len(v) for k,v in maps.items()},'definitionChecks':[]}
    for (number,package),wanted in requests.items():
        base=workshop/number
        item={'package':package,'workshop':number,'activeInProfile':package.lower() in active,
              'matched':[],'unverified':list(wanted)}
        report['definitionChecks'].append(item)
        about=base/'About/About.xml'
        if not about.is_file():continue
        rootmod=ET.parse(about)
        if (rootmod.findtext('packageId') or '').lower()!=package.lower() or rootmod.find(".//supportedVersions/li[.='1.7']") is None:continue
        for folder in ('1.7/Defs','Common/Defs','Defs'):
            for f in (base/folder).rglob('*.xml'):
                if f.stat().st_size>3_000_000:continue
                raw=f.read_bytes()
                if b'<!DOCTYPE' in raw or not any(k.encode() in raw for k in wanted):continue
                try:rootdef=ET.fromstring(raw)
                except ET.ParseError:continue
                for n in rootdef:
                    key=n.findtext('defName')
                    if key not in item['unverified']:continue
                    kind='ThingDef' if wanted[key].isupper() else 'TerrainDef'
                    if kind!=n.tag or n.get('Abstract','false').lower()=='true':continue
                    if (n.findtext('size') or '(1,1)').replace(' ','')!='(1,1)':continue
                    item['matched'].append(key)
                    item['unverified'].remove(key)
    report['verifiedNames']=sum(len(row['matched']) for row in report['definitionChecks'])
    report['runtimeTestedThirdPartyMods']=0
    return report

if __name__=='__main__':
    p=argparse.ArgumentParser()
    p.add_argument('--workshop',type=Path,default=Path(r'C:\Program Files (x86)\Steam\steamapps\workshop\content\294100'))
    p.add_argument('--strict',action='store_true')
    a=p.parse_args()
    report=inspect(HERE,a.workshop)
    print(json.dumps(report,indent=2))
    if a.strict and any(row['unverified'] for row in report['definitionChecks']):raise SystemExit(1)