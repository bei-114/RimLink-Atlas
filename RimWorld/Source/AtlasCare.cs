using System;
using System.IO;
using System.Text;
using Verse;
using RimWorld;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        // Closing a panel cancels its preview, not a transaction the player already confirmed.
        sealed class Contact {
            public string peer,mode,op,nonce;
            public int id,x,z;
            public long sent;
        }
        sealed class CareView {
            public int id,flags,hp=-1,food=-1,joy=-1,wounds,bleed;
            public string kind="none",name="-",note="-";
            public string Row(Contact f){
                return "CS\t1\t"+f.peer+"\t"+f.mode+"\t"+id+"\t"+f.x+"\t"+f.z+"\t"+kind+"\t"+flags+"\t"+hp+"\t"+
                    food+"\t"+joy+"\t"+wounds+"\t"+bleed+"\t"+Enc(Limit(name,40))+"\t"+Enc(Limit(note,60))+"\n";
            }
        }
        string careRow="";
        static int CareBit(string op){
            switch(op){
                case "GOLD":case "ROYAL":return 1;
                case "WRAP":return 2;
                case "APPLE":case "BERRY":case "CARROT":return 4;
                case "BREAD":case "WHEAT":return 8;
                case "MEAT":return 16;
                case "TALK":return 32;
                case "STEEL":case "GOLDGIFT":return 64;
                case "PATCH":return 128;
                case "GROW":return 256;
                case "DOUSE":return 512;
                case "MECH":return 1024;
                default:return 0;
            }
        }
        static bool ContactAllowed(int flags,string mode,string op){
            int bit=CareBit(op);
            if(mode!="T"&&mode!="P"||(flags&bit)==0)return false;
            return bit==512||(mode=="T"?(bit==128||bit==256):(bit!=128&&bit!=256));
        }
        static Contact ParseContact(string row,string peer,long now,bool action){
            if(row==null||row.Length>256||!Protocol.ValidId(peer))return null;
            string[] t=row.Split('\t');
            if(t.Length!=(action?10:7)||t[0]!=(action?"CA":"CV")||t[1]!="1"||t[2]!=peer||(t[3]!="T"&&t[3]!="P"))return null;
            var f=new Contact{peer=peer,mode=t[3]};
            if(!Int32.TryParse(t[4],out f.id)||!Int32.TryParse(t[5],out f.x)||!Int32.TryParse(t[6],out f.z)||
                Math.Abs((long)f.x)>1024||Math.Abs((long)f.z)>1024||f.id<0||
                (f.mode=="P"?(f.id==0||f.x!=0||f.z!=0):(action?f.id==0:f.id!=0)))return null;
            if(action){
                f.op=t[7];f.nonce=t[8];
                if(!Protocol.ValidId(f.nonce)||!ContactAllowed(2047,f.mode,f.op)||!Int64.TryParse(t[9],out f.sent)||
                    f.sent<now-6500||f.sent>now+1000)return null;
            }
            return f;
        }
        static bool ClaimContact(string root,string nonce,string request){
            if(!Protocol.ValidId(nonce))return false;
            string file=Path.Combine(root,nonce);
            var offer=new FileInfo(file+".offer");
            if(!offer.Exists||offer.Length>256||(offer.Attributes&FileAttributes.ReparsePoint)!=0||
                File.Exists(file+".taken")||File.Exists(file+".reply")||File.Exists(file+".cancel"))return false;
            if(File.ReadAllText(offer.FullName,Encoding.UTF8)!=request)return false;
            try{File.Move(offer.FullName,file+".taken");return true;}
            catch(IOException){return false;}
        }
        static void FinishContact(string root,string nonce,string request,string status,string result){
            if(!Protocol.ValidId(nonce))throw new InvalidDataException();
            string file=Path.Combine(root,nonce);
            byte[] data=new UTF8Encoding(false).GetBytes(request+"\t"+status+"\t"+Enc(Limit(result,80)));
            using(var output=new FileStream(file+".tmp",FileMode.CreateNew,FileAccess.Write,FileShare.None)){
                output.Write(data,0,data.Length);output.Flush(true);
            }
            File.Move(file+".tmp",file+".reply");
        }
        static bool ContactInReach(Map m,IntVec3 from,IntVec3 at){
            return from.InBounds(m)&&at.InBounds(m)&&!from.Fogged(m)&&!at.Fogged(m)&&
                from.InHorDistOf(at,6)&&(from==at||GenSight.LineOfSight(from,at,m,true));
        }
        CareView DescribeContact(Map m,Contact f,out Thing target){
            target=null;
            var v=new CareView{id=f.id,note="目标已离开或被遮挡"};
            if(!linked||playerHP<=0||Math.Abs((long)y-150)>4)return v;
            IntVec3 origin=PlayerCell(m);
            if(f.mode=="P"){
                Pawn p=FindPawn(m,f.id);
                if(p==null||p.Dead||!p.Spawned||p.Map!=m||!ContactInReach(m,origin,p.Position))return v;
                target=p;
                DescribePawn(p,v);
            }else{
                var c=new IntVec3(m.Center.x+f.x,0,m.Center.z-f.z);
                if(!ContactInReach(m,origin,c))return v;
                foreach(Thing thing in c.GetThingList(m)){
                    Fire fire=thing as Fire;
                    if(fire!=null&&fire.parent==null){target=fire;break;}
                }
                if(target==null)target=At(c,m);
                if(target==null||!target.Spawned||target.thingIDNumber<=0){
                    v.note="此处没有可互动的建筑、植物或明火";return v;
                }
                v.id=target.thingIDNumber;
                DescribePlace(target,v);
            }
            return v;
        }
        void ExecuteContact(Map map,Contact f,string row){
            string root=Path.Combine(folder,"care");
            if(!ClaimContact(root,f.nonce,row))return;
            string result="互动未执行",status="no";
            bool started=false;
            try{
                Thing target;
                var v=DescribeContact(map,f,out target);
                if(target==null||v.id!=f.id||Now>f.sent+6500)result="目标已变化或互动超时";
                else if(!ContactAllowed(v.flags,f.mode,f.op))result="目标不再需要该操作或条件不符";
                else{
                    started=true;
                    status=ApplyContact(target,f.op,out result)?"ok":"no";
                }
            }catch(Exception e){
                status=started?"unknown":"no";
                result=started?"处理状态不明，请核对目标":"目标状态无法读取";
                WarnActor("interaction",e);
            }
            FinishContact(root,f.nonce,row,status,result);
        }
        void ReadCare(Map map,string[] rows){
            careRow="";
            if(!linked)return;
            string view=null,action=null;
            foreach(string row in rows){
                if(row.StartsWith("CV\t",StringComparison.Ordinal)){if(view!=null)return;view=row;}
                if(row.StartsWith("CA\t",StringComparison.Ordinal)){if(action!=null)return;action=row;}
            }
            var use=ParseContact(action,fightPeer,Now,true);
            if(use!=null)ExecuteContact(map,use,action);
            var f=ParseContact(view,fightPeer,Now,false);
            if(f!=null){
                Thing target;
                careRow=DescribeContact(map,f,out target).Row(f);
            }
        }
    }
}
