"""Read-only NBT evidence limited to the separately created test world."""
import gzip, io, json, struct, sys, zlib
from pathlib import Path

import os
def default_documents():
    if sys.platform == 'win32':
        import ctypes
        path = ctypes.create_unicode_buffer(32768)
        if ctypes.windll.shell32.SHGetFolderPathW(None, 5, None, 0, path) == 0:
            return Path(path.value)
    return Path.home() / 'Documents'
world = Path(os.environ.get("RIMLINK_PCL", default_documents() / "PCL2")) / ".minecraft/versions/RimLinkAtlas/saves/rimlink-atlas-10"
def parse(data):
    stream=io.BytesIO(data)
    def number(fmt): return struct.unpack('>'+fmt,stream.read(struct.calcsize(fmt)))[0]
    def string(): return stream.read(number('H')).decode('utf-8',errors='replace')
    def value(t):
        if t in (1,2,3,4,5,6): return number({1:'b',2:'h',3:'i',4:'q',5:'f',6:'d'}[t])
        if t==7: return list(stream.read(number('i')))
        if t==8: return string()
        if t==9:
            kind=number('B'); return [value(kind) for _ in range(number('i'))]
        if t==10:
            result={}
            while True:
                kind=number('B')
                if kind==0:return result
                name=string(); result[name]=value(kind)
        if t in (11,12):return [number('i' if t==11 else 'q') for _ in range(number('i'))]
        raise ValueError(t)
    kind=number('B'); string(); return value(kind)

from xml.etree import ElementTree as ET
from base64 import b64decode
here=Path(__file__).resolve().parent
evidence=here/'Atlas'
channel='rimlink-atlas-10'
tx='d97f114b794a4af69f266fbf7df984cf'
mailbox=here/'mailbox/channels'/channel
def assert_equal(a,b):
    if a!=b:raise ValueError(f"Unexpected value {a!r}, expected {b!r}")
def chunk_at(x,z):
    cx=x//16;cz=z//16
    p=world/'region'/f"r.{cx//32}.{cz//32}.mca"
    i=4*(cx%32+32*(cz%32))
    with p.open("rb") as f:
        f.seek(i)
        offset=int.from_bytes(f.read(3),"big")*4096
        if not offset:raise ValueError("Missing chunk")
        f.seek(offset)
        length=int.from_bytes(f.read(4),"big")
        assert_equal(f.read(1),bytes([2]))
        c=parse(zlib.decompress(f.read(length-1)))
        assert_equal((c['xPos'],c['zPos']),(cx,cz))
        return c

def block_at(chunk,x,y,z):
    sec=next(v for v in chunk['sections'] if v['Y']==y//16)
    states=sec["block_states"]; types=states['palette']
    if len(types)==1:return types[0]['Name']
    bits=max(4,(len(types)-1).bit_length())
    index,shift=divmod((y%16)*256+(z%16)*16+x%16,64//bits)
    return types[(states['data'][index]>>(shift*bits))&((1<<bits)-1)]['Name']

def colony(file):
    r=ET.parse(file)
    assert_equal(r.findtext('.//rimLinkBoundChannel'),channel)
    cells={}
    for entry in (r.findtext('.//rimLinkAtlasGrid') or '').split(';'):
        if entry:
            n,owner,mc,rw=entry.split(',')
            cells[int(n)]=(int(owner),mc,rw)
    wall=r.find(".//thing[def='Wall'][pos='(128, 0, 125)']")
    return {'gridEntries':len(cells),'registeredObjects':sum(v[0]>0 for v in cells.values()),
            'colonyWallAt128_125':wall is not None,'cell547':cells.get(547),
            'copperDeliveredInSave':any(n.text==f'{channel}:{tx}:copper:12' for n in r.findall('.//rimLinkProcessed/li')),
            'copperOnGround':sum(int(t.findtext('stackCount','1')) for t in r.findall(".//thing[def='AtlasCopperIngot']"))}

def inspect():
    c=chunk_at(20,-8)
    journal=parse(gzip.decompress((world/'data'/'rimlink_transfers.dat').read_bytes()))
    ticket=next(i for i in journal['data']['entries'] if i['id']==tx)
    request=ET.parse(mailbox/'requests'/(tx+'.xml'))
    ack=ET.parse(mailbox/'acks'/(tx+'.xml'))
    for k,v in {'channel':channel,'item':'copper','id':tx,'count':'12'}.items():
        assert_equal(request.findtext(k),v)
        assert_equal(str(ticket[k]),v)
        if k!='item':assert_equal(ack.findtext(k),v)
    assert_equal(ack.findtext('status'),'accepted')
    assert_equal(ticket['state'],'accepted')
    colony1=colony(here/'AtlasColony/Saves/Atlas-Bridge.rws')
    assert_equal(colony1['gridEntries'],1089)
    assert_equal(colony1['colonyWallAt128_125'],True)
    grid=(evidence/'first-grid.txt').read_text('utf-8-sig').splitlines()
    assert_equal(len(grid),33)
    assert_equal(grid[16][57:60],'wW0')
    survey=(evidence/'survey.txt').read_text('utf-8-sig').splitlines()
    assert_equal(len(next(row for row in survey if row.startswith("S\t85\t")).split('\t')[2]),3267)
    rain=(evidence/'rain.frame').read_text('utf-8-sig').splitlines()
    assert_equal(b64decode(rain[0].split('\t')[6]),b'Rain')
    heroes=[int(row.split('\t')[1]) for row in rain if row.startswith('P\t')]
    assert_equal(sorted(heroes),[499,502,505])
    logs=(evidence/'rw-final.log').read_text('utf-8-sig')
    for token in ['move #505 OK','move #499 OK','Delivered copper x12 id='+tx,'Grid new=0 changed=48','Grid new=0 changed=35']:
        if token not in logs:raise ValueError('Missing live log: '+token)
    saves=sorted((here/'AtlasColony/Saves').glob('*.rws'),key=lambda p:p.stat().st_mtime,reverse=True)
    found=None
    for p in saves:
        if p.name=='Atlas-Start.rws':continue
        status=colony(p)
        if status['copperDeliveredInSave']:
            found=status
            break
    result={'channel':channel,'minecraftBlockAt20_150_minus8':block_at(c,20,150,-8),
            'colonyAtFirstSave':colony1,'colonyWithTransferSaved':found,
            'firstMinecraftCell547':grid[16][57:60],'rainFrame':'Rain','rainFrameActorIds':heroes,'previewY':85,
            'transaction':{k:ticket[k] for k in ['id','item','count','state']},'requestAckAndNbtAgree':True}
    return result
if __name__=='__main__':
    result=inspect()
    print(json.dumps(result,indent=2))
