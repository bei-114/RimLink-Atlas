using System;
using System.Collections.Generic;
using RimWorld;
using Verse;

namespace MinecraftRimLink
{
    // Only a live, unambiguous, current-version MC inventory snapshot can start a plan.
    // Missing or malformed STOCK rows never disable manual shipping.
    internal sealed class DepotStock
    {
        readonly Dictionary<string,int> counts = new Dictionary<string,int>(StringComparer.Ordinal);
        internal readonly string Binding;
        internal readonly long Stamp;
        internal readonly int Frame;
        DepotStock(string binding,long stamp,int frame){ Binding=binding; Stamp=stamp; Frame=frame; }
        internal int Count(string item){ int n;return counts.TryGetValue(item,out n)?n:-1; }
        internal bool Fresh(long now){ return now>=Stamp && now-Stamp<=5000; }

        internal static DepotStock Read(string[] rows,ChestStatus chest,long now)
        {
            if(chest==null || chest.State!="ready" || rows.Length==0)return null;
            string[] h=rows[0].Split('\t');
            long stamp;int seq;Guid session;
            if(h.Length!=18 || h[0]!="MC1" || !long.TryParse(h[1],out stamp) || stamp<now-5000 || stamp>now ||
               !Guid.TryParseExact(h[2],"D",out session) || !int.TryParse(h[3],out seq) || seq<1)return null;
            DepotStock result=null;
            foreach(string row in rows){
                if(!row.StartsWith("STOCK\t",StringComparison.Ordinal))continue;
                var fields=row.Split('\t');int exports;
                if(result!=null || fields.Length!=5 || fields[1]!="1" || !Protocol.ValidId(fields[2]) ||
                   !int.TryParse(fields[3],out exports) || exports<0 || exports>256)return null;
                // Both endpoint identity and MC export generation belong to the permit.
                result=new DepotStock(h[2]+"/"+fields[2]+"/"+exports+"/"+chest.Position,stamp,seq);
                foreach(string pair in fields[4].Split(',')){
                    var a=pair.Split(':');int count;
                    if(a.Length!=2 || a[0].Length<1 || a[0].Length>32 || result.counts.Count>=131 ||
                       result.counts.ContainsKey(a[0]) || !int.TryParse(a[1],out count) || count<0 || count>65535)return null;
                    result.counts.Add(a[0],count);
                }
            }
            return result;
        }
    }

    // The plan is intentionally not scribed. Only the normal shipment journal survives a reload.
    internal sealed class RestockPlan
    {
        internal const int MaxTarget=1728, MaxKeep=4096, MaxBatch=256, MaxTotal=2048;
        internal const int Gap=60000, Lifetime=1200000, ReceiptTimeout=60000;
        internal readonly string Item,Binding;
        internal readonly int Target,Keep,Batch,Total;
        internal readonly long Started;
        internal int Sent {get;private set;}
        internal int Remaining {get{return Total-Sent;}}
        internal int LastFrame {get;private set;}
        internal long NextCheck {get;private set;}
        internal long Deadline {get;private set;}
        internal RestockPlan(string item,string binding,int target,int keep,int batch,int total,long now,int frame)
        {
            if(!Protocol.ValidItem(item) || string.IsNullOrEmpty(binding) || target<1 || target>MaxTarget ||
               keep<0 || keep>MaxKeep || batch<1 || batch>MaxBatch || total<1 || total>MaxTotal)
                throw new ArgumentException("请检查补给规则的商品和数量。");
            Item=item;Binding=binding;Target=target;Keep=keep;Batch=batch;Total=total;
            Started=now;NextCheck=now+5000;LastFrame=frame;
        }
        internal int Amount(int source,int destination,int room)
        {
            if(destination<0 || destination>=Target || source<=Keep || room<=0)return 0;
            return Math.Min(Math.Min(Math.Min(Batch,Remaining),room),Math.Min(source-Keep,Target-destination));
        }
        internal bool Expired(long now){ return now<Started || now-Started>=Lifetime; }
        internal bool MaySend(DepotStock stock,long now)
        {
            return !Expired(now) && Deadline==0 && Remaining>0 && now>=NextCheck && stock!=null &&
                   stock.Fresh(now) && stock.Frame>LastFrame && stock.Binding==Binding;
        }
        internal void Published(int count,long now)
        {
            if(Deadline!=0 || count<1 || count>Batch || count>Remaining)throw new InvalidOperationException("补给限额不符");
            Sent+=count;Deadline=now+ReceiptTimeout;NextCheck=now+Gap;
        }
        internal void Accepted(int frame)
        {
            // Require a new sample taken after the accepted receipt, even after a slow world save.
            LastFrame=frame;Deadline=0;
        }
    }

    public sealed partial class RimLinkGameComponent
    {
        private DepotStock stockSample;
        private RimLinkSupplyDepot restockSource;
        private RestockPlan plan;
        private OutgoingEntry waitingFor;
        private string restockMessage="自动补给已关闭";
        private long nextRestockAllowed;
        static long RestockNow {get{return DateTimeOffset.UtcNow.ToUnixTimeMilliseconds();}}
        internal RestockPlan ActivePlan {get{return plan;}}
        internal DepotStock RestockStock {get{return stockSample!=null&&stockSample.Fresh(RestockNow)?stockSample:null;}}
        internal string RestockStatus {get{return restockMessage;}}
        internal string RestockLocation {get{return restockSource==null?"—":restockSource.Position.ToString();}}
        internal string RestockHint(RimLinkSupplyDepot source)
        {
            if(plan==null || source!=restockSource)return "";
            return "自动补给  "+Goods.Destination(plan.Item)+"   "+plan.Sent+"/"+plan.Total+"    "+restockMessage;
        }

        private void ReadRestock(string[] rows,long now)
        {
            var old=stockSample;
            stockSample=DepotStock.Read(rows,chestStatus,now);
            if(plan!=null && (stockSample==null || old==null || stockSample.Binding!=plan.Binding ||
               !old.Fresh(now) || stockSample.Frame<=old.Frame || stockSample.Count(plan.Item)<0))
                StopRestock("箱子状态、连接或反向货运有变化");
        }
        internal void StartRestock(RimLinkSupplyDepot source,string item,string binding,int target,int keep,int batch,int total)
        {
            var stock=RestockStock;
            if(plan!=null || source==null || !source.Spawned || source.Map!=ChooseMap() ||
               source.Faction!=Faction.OfPlayer || Current.Game!=game || Current.Game.Info.permadeathMode ||
               GameDataSaveLoader.SavingIsTemporarilyDisabled || UnresolvedOutgoingCount()>0 || outgoing.Count>=64 ||
               stock==null || binding!=stock.Binding || stock.Count(item)<0 || ReceivingChest==null || ReceivingChest.Room(item)<=0)
                throw new InvalidOperationException("请核对绑定单箱、在线状态、可收量和上一笔回执。");
            plan=new RestockPlan(item,binding,target,keep,batch,total,RestockNow,stock.Frame);
            restockSource=source;
            waitingFor=null;
            long delay=Math.Max(5L,(nextRestockAllowed-RestockNow+999)/1000);
            restockMessage="已启用，"+delay+" 秒后检查。每分钟最多一笔。";
        }
        internal void StopRestock(string why)
        {
            if(plan==null)return;
            restockMessage="已停 · "+why+(waitingFor!=null?"，请核对已发货物":"");
            plan=null;restockSource=null;waitingFor=null;
        }

        private void CheckRestock()
        {
            if(plan==null)return;
            if(plan.Expired(RestockNow)){StopRestock("本次 20 分钟已到");return;}
            if(RestockStock==null || !restockSource.Spawned || restockSource.Faction!=Faction.OfPlayer ||
               restockSource.Map!=ChooseMap() || RimLinkMod.Instance==null || !RimLinkMod.Instance.Settings.Enabled ||
               RimLinkMod.Instance.Settings.Channel!=boundChannel)
                StopRestock("失去连接、货架或绑定");
        }

        private void TickRestock()
        {
            if(plan==null)return;
            CheckRestock();
            if(plan==null)return;
            long now=RestockNow;
            if(waitingFor!=null){
                if(badOutgoingAcks.Contains(waitingFor.Id) || now>=plan.Deadline){
                    StopRestock("回执异常或超时，不会重发");return;
                }
                if(waitingFor.State=="published")return;
                if(waitingFor.State!="accepted"){StopRestock("未成功签收，不会重发");return;}
                waitingFor=null;
                plan.Accepted(stockSample.Frame);
                if(plan.Remaining==0){StopRestock("已签收本次全部额度");return;}
                restockMessage="已签收，等待新的箱内库存和下一轮检查";
                return;
            }
            if(UnresolvedOutgoingCount()!=0 || outgoing.Count>=64){
                StopRestock("有未决货物或记录已满");return;
            }
            if(now<nextRestockAllowed || !plan.MaySend(stockSample,now))return;
            string item=plan.Item;
            int present=stockSample.Count(item),room=chestStatus.Room(item);
            int source=Stock(restockSource,true)[item];
            int send=plan.Amount(source,present,room);
            if(send==0){
                restockMessage=present>=plan.Target?"目标已达到，等待消耗":room<=0?"收货箱无空间":"货架已到保留量，等待入库";
                return;
            }
            Reserve(restockSource,item,send,false,false,true);
            waitingFor=outgoing[outgoing.Count-1];
            plan.Published(send,RestockNow);
            nextRestockAllowed=plan.NextCheck;
            restockMessage="已发 "+send+" 件，等待这笔回执";
        }
    }
}
