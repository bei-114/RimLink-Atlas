using System;
using System.Collections.Generic;
using System.Text;
using Verse;
using RimWorld;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        sealed class LootCommand {
            public string nonce,op,row;
            public long sent;
        }
        sealed class LootOutcome {
            public long until;
            public string request,response;
        }
        readonly Dictionary<string,LootOutcome> lootHistory=new Dictionary<string,LootOutcome>();
        string lootRows="";
        static LootCommand ParseLoot(string row,string peer,string vault,long now){
            if(row==null||row.Length>2400||!Protocol.ValidId(peer)||!Protocol.ValidId(vault))return null;
            string[] a=row.Split('\t');
            long stamp;
            if(a.Length!=21||a[0]!="LX"||a[1]!="1"||a[2]!=peer||a[3]!=vault||!Protocol.ValidId(a[4])||
                !Int64.TryParse(a[5],out stamp)||stamp<now-6500||stamp>now+1000)return null;
            if(a[6]=="TAKE"){
                if(a[7]!="G"&&a[7]!="A"&&a[7]!="I"&&a[7]!="E"||a[20]!="-")return null;
            }else if(a[6]=="DRESS"){
                if(a[7]!="B"||a[20]!="-")return null;
            }else if((a[6]!="PUT"&&a[6]!="RECOVER")||a[7]!="V"||!Protocol.ValidId(a[20]))return null;
            // Identity, position, quantity, owner and metadata must match the whole server-generated row.
            return new LootCommand{nonce=a[4],sent=stamp,op=a[6],row=String.Join("\t",a,7,14)};
        }
        static string LootReceipt(string nonce,string status,string result){
            return "LR\t"+nonce+"\t"+status+"\t"+Enc(Limit(result,84))+"\n";
        }
        bool TakeOriginal(Map m,FindItem found,string ticket,out string message){
            message="目标已变化，请重新选择";
            if(found==null||found.parcel!=null||!Protocol.ValidId(ticket)||parcels.Count>=LootCapacity){
                message="没有可用的携出位置，先放回一些物品";return false;
            }
            var t=found.item;
            if(!ItemAvailable(t)||t.stackCount>t.def.stackLimit)return false;
            foreach(var old in parcels)if(old.ticket==ticket||old.Original()==t)return false;
            var corpse=found.corpse;
            var parent=corpse==null?t:corpse;
            if(!FreeToLoot(parent,m)||!ContactInReach(m,PlayerCell(m),parent.Position))return false;
            if(corpse!=null&&(!LootableCorpse(corpse.InnerPawn)||t.holdingOwner==null))return false;
            var box=new AtlasParcel{ticket=ticket};
            if(!box.items.CanAcceptAnyOf(t,false))return false;
            var before=t.holdingOwner;
            var pos=parent.Position;
            parcels.Add(box);
            try{
                if(corpse==null)t.DeSpawn();
                // Owner transfer fires the native inventory, equipment and apparel removal notifications.
                if(!box.Store(t)){
                    if(box.Original()!=null)throw new InvalidOperationException("Transfer incomplete");
                    return false;
                }
                message="已携出原物品";return true;
            }finally{
                if(box.Original()==null){
                    parcels.Remove(box);
                    if(!t.Destroyed&&!t.Spawned&&t.holdingOwner==null){
                        if((before==null||!before.TryAdd(t,false))&&!GenPlace.TryPlaceThing(t,pos,m,ThingPlaceMode.Near)){
                            if(box.Store(t))parcels.Add(box);
                            else throw new InvalidOperationException("Item transfer needs review");
                        }
                    }
                }
            }
        }
        bool ReturnOriginal(Map map,FindItem found,out string message){
            message="未找到对应原件，请刷新已携出列表";
            if(found==null||found.parcel==null||!parcels.Contains(found.parcel)||found.parcel.Original()!=found.item)return false;
            var origin=PlayerCell(map);
            message="脚边没有可放下的空地，物品仍在已携出列表";
            foreach(var pos in GenRadial.RadialCellsAround(origin,2f,true)){
                if(!ClearLanding(map,origin,pos))continue;
                Thing placed;
                try{
                    if(!found.parcel.items.TryDrop(found.item,pos,map,ThingPlaceMode.Direct,out placed))return false;
                }finally{
                    if(found.parcel.Original()==null)parcels.Remove(found.parcel);
                }
                if(found.parcel.Original()!=null||placed!=found.item||!placed.Spawned)
                    throw new InvalidOperationException("Unexpected placement");
                message="原件已放回殖民地 · X "+(pos.x-map.Center.x+17)+" Z "+(map.Center.z-pos.z-8);
                return true;
            }
            return false;
        }
        string ProcessLoot(Map m,string raw,NearbyLoot view){
            long now=Now;
            var cmd=ParseLoot(raw,fightPeer,vaultId,now);
            if(cmd==null)return "";
            LootOutcome prior;
            if(lootHistory.TryGetValue(cmd.nonce,out prior))
                return raw==prior.request?prior.response:"";
            if(lootHistory.Count>=128){
                var old=new List<string>();
                foreach(var pair in lootHistory)if(pair.Value.until<now)old.Add(pair.Key);
                foreach(string key in old)lootHistory.Remove(key);
                if(lootHistory.Count>=128)return "";
            }
            var result=new LootOutcome{until=cmd.sent+8000,request=raw,
                response=LootReceipt(cmd.nonce,"unknown","请核对地面和已携出列表")};
            lootHistory.Add(cmd.nonce,result);
            try{
                string note="物品已移动、数量变化或当前不可拾取";
                bool accepted=false;
                var found=view.Exact(cmd.row);
                if(found!=null&&playerHP>0&&Math.Abs((long)y-150)<=4&&PlayerCell(m).InBounds(m)){
                    if(cmd.op=="TAKE")accepted=TakeOriginal(m,found,cmd.nonce,out note);
                    else if(cmd.op=="DRESS")accepted=DressGame(m,found,out note);
                    else accepted=ReturnOriginal(m,found,out note);
                }
                result.response=LootReceipt(cmd.nonce,accepted?"ok":"no",note);
            }catch(Exception e){WarnActor("loot transaction",e);}
            return result.response;
        }
        void ReadLoot(Map m,string[] rows){
            lootRows="";
            if(!linked)return;
            string query=null,raw=null;
            foreach(string s in rows){
                if(s.StartsWith("LV\t",StringComparison.Ordinal)){if(query!=null)return;query=s;}
                if(s.StartsWith("LX\t",StringComparison.Ordinal)){if(raw!=null)return;raw=s;}
            }
            if(query!="LV\t1\t"+fightPeer||!Protocol.ValidId(fightPeer))return;
            if(!Protocol.ValidId(vaultId))vaultId=Guid.NewGuid().ToString("N");
            var view=LootPreview(m);
            string response="";
            if(raw!=null){
                response=ProcessLoot(m,raw,view);
                if(response.Length!=0)view=LootPreview(m);
            }
            var b=new StringBuilder();
            b.Append("LF\t1\t").Append(fightPeer).Append('\t').Append(vaultId).Append('\t').Append(parcels.Count)
                .Append('\t').Append(view.clipped?'1':'0').Append('\n');
            b.Append(response);
            foreach(string body in view.bodies)b.Append(body);
            foreach(var found in view.finds)b.Append("LI\t").Append(found.row).Append('\n');
            lootRows=b.ToString();
        }
    }
}
