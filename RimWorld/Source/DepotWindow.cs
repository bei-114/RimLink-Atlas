using System;
using System.Collections.Generic;
using RimWorld;
using UnityEngine;
using Verse;

namespace MinecraftRimLink
{
    internal sealed class DepotWindow : Window
    {
        readonly RimLinkSupplyDepot depot;
        readonly RimLinkGameComponent component;
        readonly List<string> goods = new List<string>();
        const int PageSize = 5;
        string selected;
        int page, amount = 1;
        string confirm;
        string error;
        bool restocking;
        int target=64,keep=32,batch=16,totalCap=64;

        internal DepotWindow(RimLinkSupplyDepot depot, RimLinkGameComponent component)
        {
            this.depot = depot;
            this.component = component;
            doCloseX = true;
            forcePause = false;
            absorbInputAroundWindow = true;
            var stock = RimLinkGameComponent.Stock(depot);
            // Initial ordering is stable while haulers change stacks under the open window.
            foreach (string item in Goods.Items) if (stock[item] > 0) goods.Add(item);
            foreach (string item in Goods.Items) if (stock[item] == 0) goods.Add(item);
            selected = goods[0];
        }

        public override Vector2 InitialSize { get { return new Vector2(Math.Min(694,UI.screenWidth-8),Math.Min(522,UI.screenHeight-8)); } }
        static void Band(float y, float width, float height, bool selected)
        {
            Widgets.DrawBoxSolid(new Rect(0,y,width,height), selected
                ? new Color(0.13f,0.32f,0.34f,1f) : new Color(0.08f,0.13f,0.17f,1f));
        }
        static void Line(float x, float y, float w, string value)
        {
            Widgets.Label(new Rect(x,y,w,25),value.Truncate(w));
        }
        void Adjust(int value)
        {
            amount = Math.Max(1,Math.Min(256,value));
            confirm = error = null;
        }

        internal void Dispatch(string item, int count, bool allowOffline)
        {
            component.SendExact(depot,item,count,allowOffline);
        }

        Vector2 scroll;
        public override void DoWindowContents(Rect rect)
        {
            if(rect.width>=610&&rect.height>=476){ DrawCargo(rect); return; }
            var content=new Rect(0,0,Math.Max(610,rect.width-18),486);
            Widgets.BeginScrollView(rect,ref scroll,content);
            try{ DrawCargo(content); }finally{ Widgets.EndScrollView(); }
        }

        void DrawCargo(Rect rect)
        {
            if (!depot.Spawned || depot.Map != Find.CurrentMap || component.ChooseMap() != depot.Map || depot.Faction != Faction.OfPlayer)
            {
                Line(0,0,rect.width-40,"请在已绑定的殖民地地图上选择己方中转站。");
                return;
            }
            float width = rect.width;
            var stock = RimLinkGameComponent.Stock(depot,restocking);
            ChestStatus chest = component.ReceivingChest;
            if(restocking){ DrawRestock(rect,stock,chest); return; }
            int total = (goods.Count + PageSize - 1) / PageSize;
            bool here = component.ReceivesHere(depot);
            Line(0,1,176,"跨界物资   " + (page+1) + " / " + total);
            if(Widgets.ButtonText(new Rect(180,0,131,28),component.ActivePlan==null?"自动补给":"补给中 · 管理")){
                restocking=true;confirm=error=null;scroll=Vector2.zero;return;
            }
            int previous = page;
            if (Widgets.ButtonText(new Rect(317,0,55,28),"<")) page = (page+total-1)%total;
            if (Widgets.ButtonText(new Rect(377,0,55,28),">")) page = (page+1)%total;
            if (page != previous) { selected = goods[page*PageSize]; Adjust(1); }
            if (Widgets.ButtonText(new Rect(445,0,147,28),here?"取消附近收货":"附近收货"))
                component.SetReceiver(depot,!here);

            Line(0,36,width,chest == null ? "暂无 MC 收货箱信息。可离线发货，箱子上线后才会签收。" : chest.Describe());
            Line(9,66,175,"殖民地物资");
            Line(192,66,130,"MC 收到");
            Line(344,66,92,"可发库存");
            Line(437,66,92,"MC 可收");
            for (int n = 0; n < PageSize; n++)
            {
                int index = page*PageSize+n;
                if (index >= goods.Count) break;
                string item = goods[index];
                bool chosen = selected == item;
                float y = 92 + n*34;
                Band(y,width,32,chosen);
                ThingDef def = DefDatabase<ThingDef>.GetNamedSilentFail(Goods.DefFor(item));
                Line(9,y+4,168,def == null ? Goods.DefFor(item) + "（缺失）" : def.label);
                Line(192,y+4,134,Goods.Destination(item));
                Line(344,y+4,78,stock[item].ToString());
                Line(437,y+4,83,chest == null ? "—" : chest.Room(item).ToString());
                if (Widgets.ButtonText(new Rect(width-98,y+2,94,28),chosen?"已选择":"选择"))
                {
                    selected = item;
                    Adjust(1);
                }
            }

            int limit = DepotTransfer.Limit(stock[selected],chest,selected);
            Line(5,280,180,selected + "   ×   " + amount);
            if (Widgets.ButtonText(new Rect(191,275,64,31),"-10")) Adjust(amount-10);
            if (Widgets.ButtonText(new Rect(259,275,60,31),"-1")) Adjust(amount-1);
            if (Widgets.ButtonText(new Rect(323,275,60,31),"+1")) Adjust(amount+1);
            if (Widgets.ButtonText(new Rect(387,275,64,31),"+10")) Adjust(amount+10);
            if (Widgets.ButtonText(new Rect(457,275,width-457,31),"最大可发   " + limit)) Adjust(limit);

            string blocked = component.UnresolvedOutgoingCount() != 0 ? "请先核对上一笔回执" :
                stock[selected] < amount ? "本站库存不足" :
                amount > limit ? "收货箱不可用或容量不足" : null;
            string key = selected + "/" + amount + "/" + (chest == null ? "offline" : chest.Position);
            if (blocked != null || confirm != key) confirm = null;
            if (blocked != null)
                Line(5,325,width,blocked);
            else
            {
                bool ready = confirm == key;
                if (Widgets.ButtonText(new Rect(0,318,245,36),ready ? (chest==null?"确认离线发货":"确认扣货并发送") : "发往 Minecraft"))
                {
                    error = null;
                    if (!ready) confirm = key;
                    else
                    {
                        confirm = null;
                        try { Dispatch(selected,amount,chest==null); }
                        catch (Exception ex) { error = ex.Message; }
                    }
                }
                Line(258,325,width-258,component.ActivePlan!=null?"手动发货会停止当前自动补给。":ready ? "确认后扣除实物并创建存档，每次限一笔。" : "将从当前中转站扣货。退货送至地图中心。");
            }
            Band(367,width,109,false);
            Line(9,375,width-18,"发往 MC      " + component.DepotReceipt);
            Line(9,406,width-18,"来自 MC      " + component.IncomingReceipt);
            Line(9,437,width-18,error ?? component.ReceiverHint(depot));
        }

        private void NumberRow(int y,string label,ref int value,int min,int max)
        {
            Line(9,y+4,230,label);
            Line(252,y+4,74,value.ToString());
            int delta=0;
            if(Widgets.ButtonText(new Rect(326,y,62,30),"-16"))delta=-16;
            if(Widgets.ButtonText(new Rect(393,y,62,30),"-1"))delta=-1;
            if(Widgets.ButtonText(new Rect(460,y,62,30),"+1"))delta=1;
            if(Widgets.ButtonText(new Rect(527,y,62,30),"+16"))delta=16;
            if(delta==0)return;
            value=Math.Max(min,Math.Min(max,value+delta));
            confirm=error=null;
        }

        void DrawRestock(Rect area,Dictionary<string,int> stock,ChestStatus chest)
        {
            float width=area.width;
            var plan=component.ActivePlan;
            var sample=component.RestockStock;
            if(Widgets.ButtonText(new Rect(0,0,139,30),"返回选品")){
                restocking=false;confirm=error=null;scroll=Vector2.zero;return;
            }
            Line(156,4,width-190,"自动补给    /    己方中转站  →  MC 绑定单箱");
            Band(44,width,67,true);
            string item=plan==null?selected:plan.Item;
            int count=sample==null?-1:sample.Count(item);
            Line(9,51,width-18,Goods.Destination(item)+"   /   "+item+"     货架 "+(plan==null?depot.Position.ToString():component.RestockLocation)+
                (plan==null?"     可发 "+stock[item]:"     已发 "+plan.Sent+" / "+plan.Total));
            Line(9,80,width-18,"MC 单箱  "+(chest==null?"—":chest.Position)+"    箱内同类  "+(count<0?"—":count.ToString())+
                "    可收  "+(chest==null?"—":chest.Room(item).ToString()));
            if(plan==null){
                NumberRow(123,"MC 箱内目标库存",ref target,1,RestockPlan.MaxTarget);
                NumberRow(161,"本站至少保留",ref keep,0,RestockPlan.MaxKeep);
                NumberRow(199,"每笔最多发出",ref batch,1,RestockPlan.MaxBatch);
                NumberRow(237,"本次累计上限",ref totalCap,1,RestockPlan.MaxTotal);
                string blocked=component.UnresolvedOutgoingCount()!=0?"请先核对上一笔回执":
                    count<0?"需要两端在线，关闭 MC 箱子并核对反向货运":
                    chest.Room(item)<1?"请核对绑定箱与容量":null;
                string key=blocked==null?sample.Binding+"/"+item+"/"+target+"/"+keep+"/"+batch+"/"+totalCap:null;
                if(confirm!=key)confirm=null;
                if(blocked==null){
                    bool ready=confirm==key;
                    if(Widgets.ButtonText(new Rect(0,278,244,36),ready?"确认自动扣货并保存":"开启本次补给")){
                        error=null;
                        if(!ready)confirm=key;
                        else{
                            confirm=null;
                            try{ component.StartRestock(depot,item,sample.Binding,target,keep,batch,totalCap); }
                            catch(Exception ex){error=ex.Message;}
                        }
                    }
                    int next=new RestockPlan(item,sample.Binding,target,keep,batch,totalCap,0,0)
                        .Amount(stock[item],count,chest.Room(item));
                    Line(262,284,width-272,next>0?"按当前库存估计首笔 "+next+" 件":"暂不扣货，等待缺货或入库");
                }else Line(9,284,width-18,blocked);
            }else{
                Line(9,128,width-18,"正在补给   "+Goods.Destination(item)+"    目标 "+plan.Target+"    保留 "+plan.Keep+
                    "    单笔 "+plan.Batch+"    剩余额度 "+plan.Remaining);
                Line(9,169,width-18,"此规则绑定上方坐标的货架和箱子。关闭此窗口后仍会运行。");
                Line(9,207,width-18,component.DepotReceipt);
                if(Widgets.ButtonText(new Rect(0,278,244,36),"停止自动补给")){
                    component.StopRestock("已手动停止");confirm=error=null;
                }
                Line(262,284,width-272,"已发布的货物仍按原回执处理。");
            }
            Band(326,width,149,false);
            Line(9,335,width-18,error??component.RestockStatus);
            Line(9,366,width-18,"每次最多 20 分钟，每分钟最多发一笔，每笔创建存档。");
            Line(9,397,width-18,"打开或更换箱子、断线、反向发货、异常回执、重新读档后需重新开启。");
            Line(9,428,width-18,"避开禁用或预留的货物。只统计箱中同种普通物品。");
        }
    }
}
