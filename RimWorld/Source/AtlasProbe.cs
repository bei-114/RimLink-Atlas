using System;
using Verse;
using RimWorld;
namespace MinecraftRimLink
{
    internal sealed partial class Atlas
    {
        bool probed;
        void Probe(Map map) {
            if(probed || seen<100 || cells[Index(5,-4)*3]!='p')return;
            probed=true;
            for(int i=0;i<Count;i++){
                int x=i%N-R,z=i/N-R;
                if(x<3||x>10||z<0||z>6||cells[3*i+1]!='-'||prior[i]==null)continue;
                var c=Pos(map,i);
                if(!Empty(map,c))continue;
                var wall=Make(map,c,'W');
                if(wall==null)continue;
                Log.Message("[Atlas] PROBE colony wall spawned i="+i+" at "+c+" target="+(17+x)+",150,"+(-8+z));
                break;
            }
            int count=0;
            for(int i=0;i<Count;i++)if(owned[i]!=0)count++;
            Log.Message("[Atlas] PROBE actual ground="+map.terrainGrid.TerrainAt(Pos(map,Index(5,-4))).defName+" linked="+count+" floorEdits="+painted+" spawned="+spawned+" protected="+blocked);
        }
    }
}