using System;
using System.Collections.Generic;
using System.IO;
using System.Text;
using Verse;
using RimWorld;
using UnityEngine;

namespace MinecraftRimLink
{
    internal sealed partial class Atlas
    {
        // No HAR reference: alien ThingDefs already participate in the regular Pawn API.
        readonly HashSet<string> visualGenes = new HashSet<string>(StringComparer.Ordinal);
        readonly HashSet<string> warned = new HashSet<string>(StringComparer.Ordinal);
        void LoadVisualGenes() {
            try {
                string path=Path.Combine(Path.GetDirectoryName(Protocol.RootDirectory()),"atlas-races.tsv");
                if(!File.Exists(path)||new FileInfo(path).Length>65536)return;
                foreach(string line in File.ReadAllLines(path)){
                    string[] t=line.Split('\t');
                    if(t.Length==4 && t[0]=="gene" && t[1].Length>0 && t[1].Length<=96)visualGenes.Add(t[1]);
                }
            } catch(Exception ex) { Log.Warning("[Atlas] Gene profile unavailable: "+ex.GetType().Name); }
        }
        void WarnActor(string part,Exception ex) {
            string key=part+" "+ex.GetType().Name;
            if(warned.Count<24 && warned.Add(key))Log.Warning("[Atlas] Skipping unavailable pawn data: "+key);
        }
        static string Limit(string value,int count) {
            if(String.IsNullOrEmpty(value))return "-";
            return value.Length<=count?value:value.Substring(0,count);
        }
        static string RaceId(Pawn pawn) {
            return pawn==null||pawn.def==null?"-":Limit(pawn.def.defName,96);
        }
        static int Percent(float value,int fallback) {
            return Single.IsNaN(value)||Single.IsInfinity(value)?fallback:(int)Math.Min(100f,Math.Max(0f,value*100f));
        }
        // Optional extra row: unmodified RC1 readers still see exactly 16 fields in P.
        string RaceRow(Pawn p,bool person) {
            string xeno="-",label="-";
            var features=new StringBuilder();
            if(person && p.genes!=null) {
                try {
                    var kind=p.genes.Xenotype;
                    if(kind!=null)xeno=Limit(kind.defName,96);
                    label=Limit(p.genes.XenotypeLabel,36);
                } catch(Exception e) {WarnActor("xenotype",e);}
                if(visualGenes.Count>0)try {
                    foreach(var gene in p.genes.GenesListForReading) {
                        if(gene==null||gene.def==null||!visualGenes.Contains(gene.def.defName))continue;
                        try {
                            if(!gene.Active || features.Length+gene.def.defName.Length+1>192)continue;
                            if(features.Length>0)features.Append(',');
                            features.Append(gene.def.defName);
                        } catch(Exception e) {WarnActor("gene",e);}
                    }
                } catch(Exception e) {WarnActor("genes",e);}
            }
            return "R\t"+p.thingIDNumber+"\t"+(person?"person":"other")+"\t"+Enc(xeno)+"\t"+Enc(label)+"\t"+Enc(features.ToString())+"\n";
        }
        string ActorRow(Pawn p,Map map,bool colonist) {
            if(p==null||p.Dead||p.thingIDNumber<=0)return null;
            var cell=p.Position;
            float x=cell.x-map.Center.x,z=map.Center.z-cell.z;
            if(!colonist&&(Math.Abs(x-dx)>42||Math.Abs(z-dz)>42||cell.Fogged(map)))return null;
            try {
                Vector3 pos=p.DrawPos;
                float px=pos.x-map.Center.x-.5f,pz=map.Center.z+.5f-pos.z;
                if(Math.Abs(px-x)<=2 && Math.Abs(pz-z)<=2){x=px;z=pz;}
            } catch(Exception e){WarnActor("position",e);}
            bool person=colonist,hostile=false,down=false,draft=false,armed=false,moving=false;
            int skin=0xc19269,hair=0x483938,hp=0,mood=-1;
            string title=RaceId(p),job="Idle";
            try {person=person || (p.RaceProps!=null && p.RaceProps.Humanlike);}catch(Exception e){WarnActor("race",e);}
            try {hostile=p.HostileTo(Faction.OfPlayer);}catch(Exception e){WarnActor("faction",e);}
            try {down=p.Downed;draft=p.Drafted;}catch(Exception e){WarnActor("stance",e);}
            string kind=down?"down":hostile?"enemy":!person?"animal":draft?"draft":colonist?"colonist":"visitor";
            int coat=hostile?0xb64335:!person?0xac885e:0x397692;
            if(person){
                try {if(p.story!=null)skin=RGB(p.story.SkinColor);}catch(Exception e){WarnActor("skin",e);}
                try {if(p.story!=null)hair=RGB(p.story.HairColor);}catch(Exception e){WarnActor("hair",e);}
                try {
                    if(p.apparel!=null) {
                        var worn=p.apparel.WornApparel;
                        if(worn!=null && worn.Count>0 && worn[worn.Count-1]!=null)coat=RGB(worn[worn.Count-1].DrawColor);
                    }
                }catch(Exception e){WarnActor("apparel",e);}
            }
            try {if(p.health!=null && p.health.summaryHealth!=null)hp=Percent(p.health.summaryHealth.SummaryHealthPercent,0);}catch(Exception e){WarnActor("health",e);}
            try {if(p.needs!=null && p.needs.mood!=null)mood=Percent(p.needs.mood.CurLevel,-1);}catch(Exception e){WarnActor("mood",e);}
            try {if(p.CurJobDef!=null)job=p.CurJobDef.defName;}catch(Exception e){WarnActor("job",e);}
            try {armed=p.equipment!=null&&p.equipment.Primary!=null;}catch(Exception e){WarnActor("equipment",e);}
            try {moving=p.pather!=null&&p.pather.MovingNow;}catch(Exception e){WarnActor("path",e);}
            try {if(!String.IsNullOrEmpty(p.LabelShort))title=p.LabelShort;}catch(Exception e){WarnActor("name",e);}
            var b=new StringBuilder();
            b.Append("P\t").Append(p.thingIDNumber).Append('\t').Append(F(x)).Append('\t').Append(F(z)).Append('\t').Append(p.Rotation.AsInt)
             .Append('\t').Append(hp).Append('\t').Append(mood).Append('\t').Append(skin)
             .Append('\t').Append(hair).Append('\t').Append(coat).Append('\t').Append(kind).Append('\t').Append(Enc(Limit(title,36)))
             .Append('\t').Append(Enc(down?"Down":Limit(job,36))).Append('\t').Append(armed?1:0).Append('\t')
             .Append(moving?1:0).Append('\t').Append(Enc(RaceId(p))).Append('\n');
            try {b.Append(RaceRow(p,person));}catch(Exception e){WarnActor("profile",e);}
            b.Append(SideRow(p.thingIDNumber,PawnSide(p)));
            if(linked&&!person)try{AppendAnimal(b,p);}catch(Exception e){WarnActor("animal",e);}
            if(linked&&person)try{b.Append(NeedsRow(p));}catch(Exception e){WarnActor("needs",e);}
            return b.ToString();
        }
        void AddActors(StringBuilder b,Map map) {
            int n=0;
            // Build rows off-frame. A broken modded pawn cannot leave a partial line
            // or displace an entire batch of terrain edits.
            for(int pass=0;pass<2;pass++)foreach(Pawn p in map.mapPawns.AllPawnsSpawned) {
                if(n>=96)return;
                try {
                    if(p==null || (pass==0)!=p.IsColonist)continue;
                    string row=ActorRow(p,map,pass==0);
                    if(row==null)continue;
                    if(b.Length+row.Length>124000)return;
                    b.Append(row);
                    n++;
                }catch(Exception e){WarnActor("actor",e);}
            }
        }
    }
}
