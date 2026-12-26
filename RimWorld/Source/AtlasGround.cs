using System;
using System.Text;
using Verse;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        // Requested only during a review. Use the actual two layers observed by Mirror,
        // never the chart pixel (which can hide the terrain under a tree or wall).
        string reviewKey="",centerKey="";
        internal static string ReviewRequest(string[] rows,string peer,string kind){
            if(String.IsNullOrEmpty(peer)||peer.Length!=32)return "";
            string result="";
            foreach(string s in rows){
                if(!s.StartsWith(kind+"\t",StringComparison.Ordinal))continue;
                string[] a=s.Split('\t');
                Guid nonce;
                if(result!=""||a.Length!=4||a[1]!="1"||a[2]!=peer||
                   !Guid.TryParseExact(a[3],"N",out nonce)||nonce.ToString("N")!=a[3])return "";
                result=a[3];
            }
            return result;
        }
        void ReviewCenter(Map map){
            if(centerKey=="")return;
            var data=new StringBuilder(Count*2);
            for(int i=0;i<Count;i++){
                var c=Pos(map,i);
                WorldCell cell;
                if(!c.InBounds(map)||coreScan[i*2]=='.'||!outer.TryGetValue(c.z*1024+c.x,out cell)||
                   cell.remoteGround!=coreScan[i*2]||cell.remoteItem!=coreScan[i*2+1]||
                   cell.pendingGround!='.'||cell.pendingItem!='.')data.Append("..");
                else data.Append(cell.ground).Append(cell.item);
            }
            regions.Append("BASE\t1\t").Append(centerKey).Append('\t').Append(seen).Append('\t').Append(data).Append('\n');
        }
        void ReviewTile(Map map,int tx,int tz,int request,string before){
            if(reviewKey=="")return;
            var data=new StringBuilder(512);
            for(int i=0;i<256;i++){
                int x=tx*16+(i&15)-17,z=tz*16+(i>>4)+8;
                WorldCell cell;
                if(!Outer(x,z,map.Center.x,map.Center.z,map.Size.x,map.Size.z)||
                    !outer.TryGetValue((map.Center.z-z)*1024+map.Center.x+x,out cell)||
                    cell.remoteGround!=before[2*i]||cell.remoteItem!=before[2*i+1]||
                    cell.pendingGround!='.'||cell.pendingItem!='.')data.Append("..");
                else data.Append(cell.ground).Append(cell.item);
            }
            regions.Append("SOIL\t1\t").Append(reviewKey).Append('\t').Append(tx).Append('\t').Append(tz)
                .Append('\t').Append(request).Append('\t').Append(data).Append('\n');
        }
    }
}
