using System;
using RimWorld;
using Verse;
using UnityEngine;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        const int OverviewPixels=165;
        // A single reusable UI texture, shared only on the main thread. Redraw on a new load.
        static Texture2D surfacePreview;
        static readonly Color32[] raster=new Color32[OverviewPixels*OverviewPixels];
        static string previewOwner="";
        int overview;
        long nextOverview;
        bool noOverview;
        static int OverviewIndex(int point,int length,int span){
            return (int)Math.Floor((point+.5)*span/OverviewPixels)-(span-length)/2;
        }
        static int SurfaceColor(WorldCell c,bool differences){
            if(differences){
                if(c.pendingGround!='.'||c.pendingItem!='.')return 0xe7ae53;
                if(c.remoteItem!=c.item)return 0xe36f62;
                if(c.remoteGround!=c.ground)return 0x8875d9;
                return 0x246458;
            }
            if(c.remoteItem=='N')return 0x555765;
            if(c.remoteGround=='v')return 0x264b71;
            return Tile(c.remoteGround,c.remoteItem,false);
        }
        void Blip(Rect area,int span,Map map,float x,float z,int color){
            float px=area.x+(x+.5f+(span-map.Size.x)/2)*OverviewPixels/span;
            float pz=area.y+(map.Size.z-.5f-z+(span-map.Size.z)/2)*OverviewPixels/span;
            if(!area.Contains(new Vector2(px,pz)))return;
            Box(px-3,pz-3,6,6,0x0b1822);Box(px-2,pz-2,4,4,color);
        }
        bool Overview(Map m,float left,float top,bool live){
            if(overview==0||noOverview||viewY!=149)return false;
            int span=Math.Max(m.Size.x,m.Size.z);
            var rect=new Rect(left,top,OverviewPixels,OverviewPixels);
            try{
                if(surfacePreview==null){
                    surfacePreview=new Texture2D(OverviewPixels,OverviewPixels,TextureFormat.RGBA32,false);
                    surfacePreview.filterMode=FilterMode.Point;
                }
                if(previewOwner!=fightPeer||Now>=nextOverview){
                    for(int j=0;j<OverviewPixels;j++)for(int i=0;i<OverviewPixels;i++){
                        int cx=OverviewIndex(i,m.Size.x,span);
                        int cz=m.Size.z-1-OverviewIndex(j,m.Size.z,span);
                        WorldCell cell;int color=0x111d25;
                        if(cx>=0&&cx<m.Size.x&&cz>=0&&cz<m.Size.z&&outer.TryGetValue(cz*1024+cx,out cell))
                            color=SurfaceColor(cell,overview==2);
                        raster[(OverviewPixels-1-j)*OverviewPixels+i]=new Color32((byte)(color>>16),(byte)(color>>8),(byte)color,255);
                    }
                    surfacePreview.SetPixels32(raster);
                    surfacePreview.Apply(false,false);
                    nextOverview=Now+1200;previewOwner=fightPeer;
                }
                GUI.DrawTexture(rect,surfacePreview);
                foreach(Pawn p in m.mapPawns.FreeColonistsSpawned)Blip(rect,span,m,p.Position.x,p.Position.z,0xffffff);
                if(live){
                    if(linked&&fromPlayer.Live(Now))Blip(rect,span,m,m.Center.x+fromPlayer.x,m.Center.z-fromPlayer.z,0x48cdff);
                    if(linked&&toPlayer.Live(Now))Blip(rect,span,m,m.Center.x+toPlayer.x,m.Center.z-toPlayer.z,0xffc972);
                    Blip(rect,span,m,m.Center.x+dx,m.Center.z-dz,0x58f6b6);
                }
                var mouse=Event.current.mousePosition;
                if(Widgets.ButtonInvisible(rect)){
                    int cx=OverviewIndex((int)(mouse.x-left),m.Size.x,span);
                    int cz=m.Size.z-1-OverviewIndex((int)(mouse.y-top),m.Size.z,span);
                    var c=new IntVec3(cx,0,cz);
                    if(c.InBounds(m))CameraJumper.TryJump(c,m);
                }
                return true;
            }catch(Exception ex){noOverview=true;WarnActor("surface preview",ex);return false;}
        }
    }
}
