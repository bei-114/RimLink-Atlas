"""Compare both closed saves for the 250 x 250 Atlas colony. No raw player or save data in HTML."""
from pathlib import Path
import argparse, importlib.util, json, re, xml.etree.ElementTree as ET
here=Path(__file__).resolve().parent
spec=importlib.util.spec_from_file_location("atlas_reader",here/"Inspect-TestWorld.py")
reader=importlib.util.module_from_spec(spec)
spec.loader.exec_module(reader)
projected={'rimlink:colony_meadow':'g','rimlink:colony_rich_soil':'f'}
floor={**projected,'grass_block':'g','dirt':'d','stone':'r','stone_bricks':'p','red_concrete':'p','water':'~',
       'blue_stained_glass':'v','light_blue_stained_glass':'~','gravel':'b','sand':'s','farmland':'f',
       'air':'_','oak_planks':'w','cobblestone':'r'}
things={'bricks':'W','cobblestone':'W','oak_fence_gate':'D','oak_log':'T','wheat':'C','torch':'L','andesite':'N',
        'short_grass':'C','dead_bush':'C','hay_block':'C','chest':'X','snow':'S','air':'-'}
def compare(save,world):
    reader.world=world
    root=ET.parse(save)
    if not re.fullmatch(r'rimlink-atlas-[0-9]{2}',world.name) or root.findtext('.//rimLinkBoundChannel')!=world.name:raise ValueError('Unexpected channel or world name')
    if not any(tag.text=='(250, 1, 250)' for tag in root.iter('size')):raise ValueError('Requires the 250x250 test colony')
    remote={}
    for entry in root.findtext('.//rimLinkAtlasGrid','').split(';'):
        if not entry:continue
        i,owner,prior,local=entry.split(',');i=int(i)
        pos=(1+i%33,i//33-24)
        if not 0<=i<1089 or pos in remote or len(local)!=2:raise ValueError("Invalid center cell")
        remote[pos]=(local,'..')
    # RC6 also persists the center in SurfaceV1. Let the complete state supersede
    # the legacy copy, while still rejecting duplicates within either table.
    surface_seen=set()
    for entry in root.findtext('.//rimLinkAtlasSurfaceV1','').split(';'):
        if not entry:continue
        idx,owner,state=entry.split(',');z,x=divmod(int(idx),1024)
        pos=(x-108,117-z)
        if pos in surface_seen or not (0<=x<250 and 0<=z<250) or len(state)!=6:raise ValueError("Invalid surface cell")
        surface_seen.add(pos)
        remote[pos]=(state[:2],state[4:])
    core=sum(1<=x<=33 and -24<=z<=8 for x,z in remote)
    cache={};v=[];holes=diff=waiting=missing=meadow=rich=0
    center_holes=center_diff=center_waiting=outer_obj=center_obj=snow=non_snow=0
    for z in range(-132,118):
        for x in range(-108,142):
            key=(x//16,z//16)
            if key not in cache:
                try:cache[key]=reader.chunk_at(x,z)
                except (FileNotFoundError,ValueError):cache[key]=None
            c=cache[key]
            if c is None:mc='??';missing+=1
            else:
                ground=reader.block_at(c,x,149,z)
                mc=floor.get(ground.removeprefix('minecraft:'),'?')+things.get(reader.block_at(c,x,150,z).removeprefix('minecraft:'),'?')
                meadow+=ground=='rimlink:colony_meadow'
                rich+=ground=='rimlink:colony_rich_soil'
            rw,pending=remote.get((x,z),('??','..'))
            if not(1<=x<=33 and -24<=z<=8):
                holes+=mc[0]=='_'
                diff+=mc[0]!=rw[0]
                waiting+=pending!='..'
                outer_obj+=rw[1]!=mc[1]
            else:
                center_holes+=mc[0]=='_'
                center_diff+=mc[0]!=rw[0]
                center_waiting+=pending!='..'
                center_obj+=rw[1]!=mc[1]
            snow+=mc[1]=='S'
            non_snow+=rw[1]!=mc[1] and mc[1]!='S'
            if any(k not in 'gdfrpwsb~v_WDTCNLX?-' for k in rw):rw='??'
            v.append(rw+mc)
    return ''.join(v),dict(width=250,height=250,centerCells=core,outerCells=len(remote)-core,mcChunksRead=sum(c is not None for c in cache.values()),
        mcCellsInUnreadChunks=missing,outerEmptyFloors=holes,outerFloorCodeDifferences=diff,outerAwaitingEcho=waiting,colonyMeadowBlocks=meadow,colonyRichSoilBlocks=rich,
        centerEmptyFloors=center_holes,centerFloorCodeDifferences=center_diff,centerAwaitingEcho=center_waiting,
        centerObjectDifferences=center_obj,outerObjectDifferences=outer_obj,snowLayers=snow,nonSnowObjectDifferences=non_snow)
def main():
    parser=argparse.ArgumentParser()
    parser.add_argument('--save',type=Path,required=True)
    parser.add_argument('--world',type=Path,required=True)
    parser.add_argument('--html',type=Path,required=True)
    args=parser.parse_args()
    if args.html.suffix.lower()!='.html':raise ValueError('Use an HTML output file')
    cells,stats=compare(args.save,args.world)
    page=(here/'world-map-template.html').read_text(encoding='utf8')
    args.html.write_text(page.replace('__DATA__',json.dumps(cells)).replace('__REPORT__',json.dumps(stats)),encoding='utf8')
    print(json.dumps(stats,indent=2))
if __name__=='__main__':main()
