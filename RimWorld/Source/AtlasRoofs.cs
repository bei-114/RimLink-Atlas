using System;
using System.Collections.Generic;
using System.Text;
using RimWorld;
using Verse;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        const int RoofRadius=24;
        const int RoofSide=RoofRadius*2+1;
        bool roofs;
        // A roof job is area membership in RimWorld. Do not grant cancellation
        // authority to a new connection, even when a pending job survives a save.
        readonly HashSet<IntVec3> myRoofPlans=new HashSet<IntVec3>();
        readonly List<IntVec3> expiredRoofPlans=new List<IntVec3>();
        void ResetRoofs(){
            roofs=false;
            myRoofPlans.Clear();
            expiredRoofPlans.Clear();
        }
        static bool RoofRequest(string[] rows,string peer){
            if(String.IsNullOrEmpty(peer)||peer.Length!=32)return false;
            bool found=false;
            foreach(string row in rows){
                if(!row.StartsWith("O\t",StringComparison.Ordinal))continue;
                if(found||row!="O\t1\t"+peer)return false;
                found=true;
            }
            return found;
        }
        void ReadRoofs(string[] rows){
            roofs=RoofRequest(rows,fightPeer);
        }
        static bool RoofRange(int x,int z,int px,int pz){
            return x>=-1024&&x<=1024&&z>=-1024&&z<=1024&&
                Math.Abs((long)x-px)<=RoofRadius&&Math.Abs((long)z-pz)<=RoofRadius;
        }
        static char RoofCode(bool built,bool natural,bool thick,bool blocked,bool pending,bool ours){
            if(built)return thick?'H':natural?'R':'C';
            if(blocked)return 'n';
            return pending?(ours?'p':'b'):'-';
        }
        void AppendRoofs(StringBuilder output,Map m){
            if(!roofs&&myRoofPlans.Count==0)return;
            try{
                var building=m.areaManager.BuildRoof;
                var noRoof=m.areaManager.NoRoof;
                expiredRoofPlans.Clear();
                foreach(IntVec3 c in myRoofPlans){
                    if(!c.InBounds(m)||!building[c]||noRoof[c]||m.roofGrid.Roofed(c))expiredRoofPlans.Add(c);
                }
                foreach(IntVec3 c in expiredRoofPlans)myRoofPlans.Remove(c);
                if(!roofs||playerHP<=0||Math.Abs(y-150)>16)return;
                IntVec3 origin=PlayerCell(m);
                if(!origin.InBounds(m))return;
                var data=new StringBuilder(RoofSide*RoofSide);
                for(int z=-RoofRadius;z<=RoofRadius;z++)for(int x=-RoofRadius;x<=RoofRadius;x++){
                    var c=new IntVec3(origin.x+x,0,origin.z-z);
                    if(!c.InBounds(m)||c.Fogged(m)){data.Append('.');continue;}
                    RoofDef roof=m.roofGrid.RoofAt(c);
                    data.Append(RoofCode(roof!=null,roof!=null&&roof.isNatural,roof!=null&&roof.isThickRoof,
                        noRoof[c],building[c],myRoofPlans.Contains(c)));
                }
                output.Append("O\t1\t").Append(fightPeer).Append('\t').Append(origin.x-m.Center.x)
                    .Append('\t').Append(m.Center.z-origin.z).Append('\t').Append(data).Append('\n');
            }catch(Exception ex){WarnActor("roof survey",ex);}
        }
        static bool RoofArgs(string[] a,string token,long now){
            long at;
            return a.Length==6&&a[0]=="roof"&&(a[3]=="build"||a[3]=="cancel")&&a[4]==token&&token.Length==32&&
                Int64.TryParse(a[5],out at)&&at>=now-6000&&at<=now+1000;
        }
        string RoofOrder(Map map,string action){
            string[] a=action.Split(',');
            int x,z;
            if(!roofs||!linked||!RoofArgs(a,fightPeer,Now)||!Int32.TryParse(a[1],out x)||!Int32.TryParse(a[2],out z))
                return "屋顶请求无效或过期";
            var origin=PlayerCell(map);
            if(!origin.InBounds(map)||Math.Abs(y-150)>16||!RoofRange(x,z,origin.x-map.Center.x,map.Center.z-origin.z))
                return "请靠近需要建顶的地方";
            var c=new IntVec3(map.Center.x+x,0,map.Center.z-z);
            if(Find.CurrentMap!=map||!c.InBounds(map)||c.Fogged(map))return "请在当前殖民地的已探索格操作";
            if(map.roofGrid.Roofed(c))return "已有屋顶，联动不会移除已建屋顶或山岩";
            if(map.areaManager.NoRoof[c])return "该格为禁止建顶区";
            var area=map.areaManager.BuildRoof;
            if(a[3]=="cancel"){
                if(!myRoofPlans.Contains(c)||!area[c])return "只能撤销本次连接发出的未完工建顶标记";
                area[c]=false;
                if(area[c])return "殖民地未同意撤销建顶";
                myRoofPlans.Remove(c);
                return "已撤销建顶标记，已派工作可能仍会继续";
            }
            if(area[c])return "已有建顶标记";
            if(myRoofPlans.Count>=256)return "建顶标记已达上限，请先等待完工";
            if(!RoofCollapseUtility.WithinRangeOfRoofHolder(c,map,false))return "该处缺少足够的屋顶支撑";
            var tool=new Designator_AreaBuildRoof();
            if(!tool.CanDesignateCell(c).Accepted)return "殖民地不允许在此建顶";
            // Never set a RoofDef directly. The builder must still find work,
            // reach the target and validate support when construction happens.
            area[c]=true;
            if(!area[c])return "建顶标记未被接受";
            myRoofPlans.Add(c);
            return "已标记建顶，等待殖民者施工";
        }
    }
}
