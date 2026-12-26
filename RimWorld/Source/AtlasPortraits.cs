using System;
using System.Collections.Generic;
using System.IO;
using System.IO.Pipes;
using System.Threading.Tasks;
using Verse;
using RimWorld;
using UnityEngine;

namespace MinecraftRimLink
{
    internal sealed partial class Atlas
    {
        const int Edge=192, PixelBytes=Edge*Edge*4;
        static Atlas streaming;
        readonly Dictionary<int,int> requestedViews=new Dictionary<int,int>();
        readonly Dictionary<int,long> renderedAt=new Dictionary<int,long>();
        readonly Dictionary<int,int> renderedRotation=new Dictionary<int,int>();
        NamedPipeServerStream pipe;
        Task pendingPixels;
        string streamId="";
        long nextRender, retryStream, requestTime;
        Texture2D readback;
        int frameCount;
        long sampleCost;
        internal static void ParseViews(string list,Dictionary<int,int> result) {
            result.Clear();
            if(String.IsNullOrEmpty(list)||list.Length>240)return;
            foreach(string entry in list.Split(',')){
                string[] pair=entry.Split(':'); int id,rotation;
                if(pair.Length==2 && Int32.TryParse(pair[0],out id) && id>0 && Int32.TryParse(pair[1],out rotation) && rotation>=0 && rotation<4)
                    result[id]=rotation;
                if(result.Count>=16)break;
            }
        }
        void RequestPortraits(string views){
            ParseViews(views,requestedViews);
            requestTime=Now;
            if(renderedAt.Count>48){renderedAt.Clear();renderedRotation.Clear();}
        }
        void EndPortraits(){
            if(pipe!=null){
                try {pipe.Dispose();} catch(IOException) {}
                pipe=null;
            }
            if(streaming==this)streaming=null;
            pendingPixels=null;streamId="";frameCount=0;sampleCost=0;
            renderedAt.Clear();renderedRotation.Clear();
            if(readback!=null){UnityEngine.Object.Destroy(readback);readback=null;}
        }
        static void PutInt(byte[] bytes,int offset,int value) {
            for(int j=0;j<4;j++)bytes[offset+j]=(byte)(value>>(8*j));
        }
        // Only a live, composed image returned by the running game enters the pipe.
        // Never read texture assets or persist portraits. Positions still use RW1.
        byte[] GetPortrait(Pawn pawn,int rotation){
            var previous=RenderTexture.active;
            try {
                RenderTexture rt=PortraitsCache.Get(pawn,new Vector2(Edge,Edge),new Rot4(rotation),Vector3.zero,0.85f,
                        supersample:false,compensateForUIScale:false,renderHeadgear:true,renderClothes:true,
                        healthStateOverride:PawnHealthState.Mobile);
                if(rt==null || rt.width!=Edge || rt.height!=Edge)return null;
                if(readback==null)readback=new Texture2D(Edge,Edge,TextureFormat.RGBA32,false);
                RenderTexture.active=rt;
                readback.ReadPixels(new Rect(0,0,Edge,Edge),0,0,false);
            }finally{RenderTexture.active=previous;}
            Color32[] colors=readback.GetPixels32();
            if(colors==null||colors.Length!=Edge*Edge)return null;
            byte[] pixels=new byte[16+PixelBytes];
            pixels[0]=65;pixels[1]=84;pixels[2]=86;pixels[3]=49;
            PutInt(pixels,4,pawn.thingIDNumber);PutInt(pixels,8,rotation);PutInt(pixels,12,PixelBytes);
            int ink=0;
            for(int i=0;i<colors.Length;i++){
                Color32 c=colors[i];
                if(c.a<8)continue;
                int j=16+4*((Edge-1-i/Edge)*Edge+i%Edge);
                pixels[j]=c.r;pixels[j+1]=c.g;pixels[j+2]=c.b;pixels[j+3]=c.a;
                if(c.a>=64)ink++;
            }
            if(ink<40 || ink>Edge*Edge*95/100){
                if(warned.Add("blank"))Log.Warning("[Atlas] Portrait skipped, covered pixels="+ink);
                return null;
            }
            return pixels;
        }
        internal void UpdatePortraits(RimLinkGameComponent owner){
            if(pipe==null && requestedViews.Count==0)return;
            long now=Now;
            try {
                if(!active || requestedViews.Count==0 || now-requestTime>2500 || streamId!=""&&streamId!=session){
                    if(pipe!=null)EndPortraits();
                    return;
                }
                if(now<retryStream||now<nextRender)return;
                if(pipe==null) {
                    if(!Enabled(owner))return;
                    if(streaming!=null&&streaming!=this)streaming.EndPortraits();
                    streaming=this;
                    streamId=session;
                    pipe=new NamedPipeServerStream("rimlink-atlas-"+streamId,PipeDirection.Out,1,PipeTransmissionMode.Byte,
                        PipeOptions.Asynchronous|PipeOptions.CurrentUserOnly,0,PixelBytes+16);
                    pendingPixels=pipe.WaitForConnectionAsync();
                    return;
                }
                if(pendingPixels!=null){
                    if(!pendingPixels.IsCompleted)return;
                    pendingPixels.GetAwaiter().GetResult();
                    pendingPixels=null;
                }
                if(!pipe.IsConnected){EndPortraits();return;}
                int id=0,rot=0;
                long best=0;
                foreach(var pair in requestedViews){
                    int angle;long lastTime;
                    bool same=renderedRotation.TryGetValue(pair.Key,out angle)&&angle==pair.Value;
                    long age=renderedAt.TryGetValue(pair.Key,out lastTime)?now-lastTime:60000;
                    if(age<(same?650:85))continue;
                    long priority=age+(same?0:1500);
                    if(priority>best){id=pair.Key;rot=pair.Value;best=priority;}
                }
                if(id==0)return;
                renderedAt[id]=now;renderedRotation[id]=rot;
                nextRender=now+70;
                Map map=owner.ChooseMap();
                if(map==null)return;
                Pawn p=FindPawn(map,id);
                if(p==null||p.Dead||!p.Spawned||p.Map!=map||!p.Position.InBounds(map)||p.Position.Fogged(map)
                    ||!p.Position.InHorDistOf(PlayerCell(map),44))return;
                byte[] data;
                try{data=GetPortrait(p,rot);}
                catch(Exception ex){
                    if(warned.Add("portrait-"+ex.GetType().Name))Log.Warning("[Atlas] Portrait unavailable "+ex);
                    renderedAt[id]=now+4000;return;
                }
                long cost=Now-now;
                nextRender=Now+Math.Min(300,Math.Max(65,cost*5));
                if(data==null)return;
                pendingPixels=pipe.WriteAsync(data,0,data.Length);
                if(++frameCount==1)Log.Message("[Atlas] Live portraits running, side="+rot+" size="+Edge+" first render ms="+cost);
                if(frameCount>1 && frameCount<=31)sampleCost+=cost;
                if(frameCount==31)Log.Message("[Atlas] Portrait readback 30 samples total ms="+sampleCost);
            }catch(Exception ex){
                try{EndPortraits();}catch{}
                retryStream=now+1000;
                if(!(ex is IOException))WarnActor("portrait stream",ex);
            }
        }
    }
}
