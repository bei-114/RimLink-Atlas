using System;
using System.Collections.Generic;
using System.Text;
using RimWorld;
using Verse;
using UnityEngine;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        // A grant belongs to one bench and one pair of running games. It is never scribed.
        // Native bills themselves belong to RimWorld and remain after revoke/reload.
        const int RecipeLimit=32, ProductionBudget=24, BatchLimit=5;
        const long GrantLife=900000;
        Building_WorkTable prodBench;
        long prodGranted,prodSeen;
        string prodGrant="-",prodStatus="请先在殖民地授权工作台";
        int prodUsed,prodAck;
        readonly List<RecipeDef> prodRecipes=new List<RecipeDef>();
        readonly Dictionary<int,IssuedBill> prodOwned=new Dictionary<int,IssuedBill>();
        sealed class IssuedBill {
            internal Bill_Production bill;
            internal RecipeDef recipe;
            internal int iterations;
        }
        string ProductionLabel(){return prodBench==null?"授权工作台":"管理工作台";}
        void OpenProduction(Map map){
            if(!Find.WindowStack.IsOpen<ProductionWindow>())Find.WindowStack.Add(new ProductionWindow(this,map));
        }
        void ResetProduction(){
            prodBench=null;prodGrant="-";prodUsed=prodAck=0;prodGranted=prodSeen=0;
            prodRecipes.Clear();prodOwned.Clear();prodStatus="请先在殖民地授权工作台";
        }
        void RevokeProduction(string status){ResetProduction();prodStatus=status;}
        static bool BenchOk(Building_WorkTable bench,Map map){
            return bench!=null&&bench.Spawned&&!bench.Destroyed&&bench.Map==map&&bench.Faction==Faction.OfPlayer&&
                   !bench.Position.Fogged(map)&&!bench.IsForbidden(Faction.OfPlayer)&&!bench.def.IsMechGestator&&
                   bench.BillStack!=null&&bench.BillStack.billGiver==bench;
        }
        // Plain stackable materials and food only. No custom workers, surgeries, scrapping,
        // gestation, special products, unfinished objects or recipes consuming equipment.
        static bool PlainCommodity(ThingDef d){
            return d!=null&&d.category==ThingCategory.Item&&d.stackLimit>1&&!d.IsCorpse&&!d.isUnfinishedThing&&
                !d.IsWeapon&&!d.IsApparel&&!d.IsShell&&!d.IsDrug&&!d.IsNaturalOrgan&&!d.isTechHediff&&
                d.defName!="Meat_Human"&&d.defName!="Leather_Human";
        }
        static bool PlainRecipe(RecipeDef r){
            // targetsBodyPart, anesthetize and autoStripCorpses default to true even on simple meals.
            if(r==null||r.GetType()!=typeof(RecipeDef)||r.workerClass!=typeof(RecipeWorker)||
               r.workerCounterClass!=typeof(RecipeWorkerCounter)||r.IsSurgery||r.UsesUnfinishedThing||r.isViolation||
               (r.appliedOnFixedBodyParts!=null&&r.appliedOnFixedBodyParts.Count!=0)||
               (r.appliedOnFixedBodyPartGroups!=null&&r.appliedOnFixedBodyPartGroups.Count!=0)||r.surgeryOutcomeEffect!=null||
               r.addsHediff!=null||r.removesHediff!=null||r.changesHediffLevel!=null||r.addsHediffOnFailure!=null||
               r.ignoreIngredientCountTakeEntireStacks||r.mechanitorOnlyRecipe||
               r.mechResurrection||r.fromIdeoBuildingPreceptOnly||r.productHasIngredientStuff||
               (r.specialProducts!=null&&r.specialProducts.Count!=0)||r.products==null||r.products.Count!=1||
               r.ingredients==null||r.ingredients.Count<1||r.ingredients.Count>8||r.fixedIngredientFilter==null)return false;
            ThingDefCountClass output=r.products[0];
            if(output==null||output.count<1||output.count>256||!PlainCommodity(output.thingDef)||output.thingDef.MadeFromStuff)return false;
            foreach(var need in r.ingredients){
                if(need==null||need.filter==null||!(need.GetBaseCount()>0f&&need.GetBaseCount()<=10000f))return false;
                bool allowed=false;
                foreach(ThingDef d in need.filter.AllowedThingDefs){
                    if(!r.fixedIngredientFilter.Allows(d)||r.defaultIngredientFilter!=null&&!r.defaultIngredientFilter.Allows(d))continue;
                    if(PlainCommodity(d))allowed=true;
                    else if(need.IsFixedIngredient)return false;
                }
                if(!allowed)return false;
            }
            return true;
        }
        bool ProductionAvailable(Building_WorkTable bench,RecipeDef r){
            return r!=null&&bench.def.AllRecipes.Contains(r)&&PlainRecipe(r)&&r.AvailableNow&&r.AvailableOnNow(bench,null);
        }
        static int RecipePriority(RecipeDef r){
            return r.defName=="CookMealSimple"?0:r.defName=="CookMealSimpleBulk"?1:2;
        }
        List<RecipeDef> Offers(Building_WorkTable bench){
            var options=new List<RecipeDef>();
            foreach(var r in bench.def.AllRecipes)try{
                if(!options.Contains(r)&&ProductionAvailable(bench,r))options.Add(r);
            }catch(Exception e){WarnActor("production recipe",e);}
            options.Sort(delegate(RecipeDef a,RecipeDef b){
                int p=RecipePriority(a)-RecipePriority(b);return p!=0?p:String.CompareOrdinal(a.defName,b.defName);
            });
            if(options.Count>RecipeLimit)options.RemoveRange(RecipeLimit,options.Count-RecipeLimit);
            return options;
        }
        bool GrantProduction(Map map,Building_WorkTable bench){
            if(!linked||Now-prodSeen>5000||!BenchOk(bench,map)||prodBench!=null)return false;
            List<RecipeDef> recipes=Offers(bench);
            if(recipes.Count==0)return false;
            prodGrant=Guid.NewGuid().ToString("N");prodGranted=prodSeen=Now;prodUsed=prodAck=0;
            prodOwned.Clear();prodRecipes.Clear();prodRecipes.AddRange(recipes);prodBench=bench;
            prodStatus="已授权，配方由殖民地执行";return true;
        }
        static HashSet<Bill> BusyBills(Map map){
            var running=new HashSet<Bill>();
            foreach(Pawn p in map.mapPawns.AllPawnsSpawned){
                if(p.jobs==null)continue;
                foreach(var job in p.jobs.AllJobs())if(job!=null&&job.bill!=null)running.Add(job.bill);
            }
            return running;
        }
        bool Cancelable(HashSet<Bill> running,IssuedBill issued){
            var b=issued.bill;
            return b!=null&&!b.deleted&&b.recipe==issued.recipe&&b.billStack==prodBench.BillStack&&
                prodBench.BillStack.Bills.Contains(b)&&b.repeatMode==BillRepeatModeDefOf.RepeatCount&&
                b.repeatCount==issued.iterations&&!b.suspended&&!b.paused&&!running.Contains(b);
        }

        // Request fields never contain definition names. A slot resolves only into the
        // exact list offered by the colony at the time the player granted access.
        internal static int ProductionRequest(string[] rows,string peer,string grant,int ack,long now,out int slot,out int amount){
            slot=amount=0;string[] r=null;
            foreach(string s in rows)if(s.StartsWith("PROD\t",StringComparison.Ordinal)){
                if(r!=null||s.Length>160)return -1;
                r=s.Split('\t');
            }
            int id;long stamp;
            if(r==null||r.Length!=9||r[1]!="1"||r[2]!=peer||!Protocol.ValidId(peer)||
               !Int64.TryParse(r[8],out stamp)||stamp<now-5000||stamp>now+500)return -1;
            if(r[5]=="sync")return r[3]=="-"&&r[4]=="0"&&r[6]=="0"&&r[7]=="0"?0:-1;
            if(r[3]!=grant||!Protocol.ValidId(grant)||!Int32.TryParse(r[4],out id)||id<=0||id>1000000||
               !Int32.TryParse(r[6],out slot)||slot<1||!Int32.TryParse(r[7],out amount))return -1;
            if(r[5]=="add"){
                if(slot>RecipeLimit||amount<1||amount>BatchLimit)return -1;
            }else if(r[5]!="cancel"||amount!=0||slot>1000000)return -1;
            return id<=ack?0:id;
        }
        string WithdrawProduction(HashSet<Bill> running,int slot){
            var stack=prodBench.BillStack;
            IssuedBill item;
            if(!prodOwned.TryGetValue(slot,out item)||!Cancelable(running,item))return "只能撤回本轮尚未制作的原次数待办";
            stack.Delete(item.bill);
            if(stack.Bills.Contains(item.bill))return "工作台未撤回，请检查队列";
            prodOwned.Remove(slot);return "已撤回委托，授权额度不返还";
        }
        string ApplyProduction(Map m,int slot,int amount){
            if(amount==0)return WithdrawProduction(BusyBills(m),slot);
            var stack=prodBench.BillStack;
            if(amount>ProductionBudget-prodUsed)return "本次授权剩余次数不足";
            if(slot>prodRecipes.Count||!ProductionAvailable(prodBench,prodRecipes[slot-1]))return "配方已不可用，请重新授权";
            if(stack.Count>=BillStack.MaxCount)return "工作台队列已满";
            RecipeDef r=prodRecipes[slot-1];
            Bill_Production bill=BillUtility.MakeNewBill(r,null) as Bill_Production;
            if(bill==null||bill.GetType()!=typeof(Bill_Production)||bill.recipe!=r)return "不支持该特殊工作";
            // Never widen a native filter. Fixed ingredients bypass it and were checked above.
            foreach(var d in new List<ThingDef>(bill.ingredientFilter.AllowedThingDefs))
                if(!PlainCommodity(d))bill.ingredientFilter.SetAllow(d,false);
            bill.repeatMode=BillRepeatModeDefOf.RepeatCount;bill.repeatCount=amount;
            stack.AddBill(bill);
            if(!stack.Bills.Contains(bill))return "未能加入工作台";
            prodUsed+=amount;
            prodOwned.Add(prodAck,new IssuedBill{bill=bill,recipe=r,iterations=amount});
            return "已加入队尾 ×"+amount+"，等待殖民者制作";
        }
        void ReadProduction(Map map,string[] rows){
            try{
                long now=Now;
                if(prodBench!=null&&(!linked||now-prodSeen>5000||now<prodSeen||now-prodGranted>=GrantLife||!BenchOk(prodBench,map)))
                    RevokeProduction("工作台授权已失效");
                if(!linked)return;
                int slot,amount;
                int seq=ProductionRequest(rows,fightPeer,prodGrant,prodAck,now,out slot,out amount);
                if(seq<0)return;
                prodSeen=now;
                if(seq==0||prodBench==null)return;
                // Consume before touching the game. A repeated frame only returns this receipt.
                prodAck=seq;
                prodStatus="结果未知，请检查队列";
                if(playerHP<1||!PlayerCell(map).InBounds(map)){prodStatus="玩家不在共享地图";return;}
                prodStatus=ApplyProduction(map,slot,amount);
            }catch(Exception e){RevokeProduction("工作台发生异常，先核实原生队列");WarnActor("production request",e);}
        }
        static string ProdText(string s,int max){
            if(String.IsNullOrEmpty(s))return Enc("-");
            return Enc(Limit(s.Replace("\r"," ").Replace("\n"," ").Replace("\t"," "),max));
        }
        static string Ingredients(RecipeDef r){
            var b=new StringBuilder();
            foreach(var need in r.ingredients){
                if(b.Length>0)b.Append(" + ");
                b.Append(need.SummaryFor(r));
            }
            return b.ToString();
        }
        string ProductionHeader(Map map){
            var t=prodBench;
            return "PROD\t1\t"+fightPeer+"\t"+prodGrant+"\t"+prodAck+"\t"+ProdText(prodStatus,40)+"\t"+
              ProdText(t==null?"-":t.LabelShort,30)+"\t"+(t==null?0:t.Position.x-map.Center.x)+"\t"+
              (t==null?0:map.Center.z-t.Position.z)+"\t"+(t!=null&&t.CurrentlyUsableForBills()?1:0)+"\t"+
              (ProductionBudget-prodUsed)+"\n";
        }
        void AppendProduction(StringBuilder b,Map map){
            try{
                if(prodBench!=null&&(!BenchOk(prodBench,map)||Now-prodSeen>5000))RevokeProduction("连接已过期，请重新授权");
                var packet=new StringBuilder(ProductionHeader(map));
                if(prodBench!=null){
                    for(int i=0;i<prodRecipes.Count;i++){
                        RecipeDef r=prodRecipes[i];
                        packet.Append("RECIPE\t").Append(i+1).Append('\t').Append(ProdText(r.label,36)).Append('\t')
                            .Append(ProdText(Ingredients(r),64)).Append('\t').Append(r.products[0].count).Append('\n');
                    }
                    int shown=0;
                    var running=BusyBills(map);
                    foreach(var bill in prodBench.BillStack.Bills){
                        if(++shown>64)break;
                        var prod=bill as Bill_Production;
                        int key=0;bool pending=false;
                        foreach(var pair in prodOwned)if(pair.Value.bill==bill){key=pair.Key;pending=Cancelable(running,pair.Value);break;}
                        int left=prod!=null&&prod.repeatMode==BillRepeatModeDefOf.RepeatCount?Math.Max(0,prod.repeatCount):-1;
                        string state=bill.suspended||prod!=null&&prod.paused?"paused":running.Contains(bill)?"busy":left==0?"done":"wait";
                        packet.Append("BILL\t").Append(key).Append('\t').Append(ProdText(bill.recipe.label,36)).Append('\t')
                            .Append(left).Append('\t').Append(state).Append('\t').Append(pending?1:0).Append('\n');
                    }
                }
                b.Append(packet);
            }catch(Exception e){RevokeProduction("工作台状态异常，授权已关闭");WarnActor("production frame",e);}
        }
        sealed class ProductionWindow:Window {
            readonly Atlas owner;readonly Map map;
            readonly string token;
            readonly List<Building_WorkTable> candidates=new List<Building_WorkTable>();
            Vector2 scroll;
            int chosen=-1;
            string note="";
            List<RecipeDef> offered;
            public override Vector2 InitialSize{get{return new Vector2(Math.Min(590,UI.screenWidth-8),Math.Min(474,UI.screenHeight-8));}}
            internal ProductionWindow(Atlas a,Map m){
                owner=a;map=m;token=a.fightPeer;
                doCloseX=true;closeOnClickedOutside=true;forcePause=false;draggable=true;
                foreach(Building t in m.listerBuildings.allBuildingsColonist){
                    var bench=t as Building_WorkTable;
                    if(bench!=null&&BenchOk(bench,m))candidates.Add(bench);
                }
            }
            public override void DoWindowContents(Rect area){
                if(map!=Find.CurrentMap||owner.fightPeer!=token){Close();return;}
                float width=area.width-18;
                var rect=new Rect(0,0,width,Math.Max(area.height,240+candidates.Count*36));
                Widgets.BeginScrollView(area,ref scroll,rect);
                try{
                    Widgets.Label(new Rect(0,0,width-24,27),"ATLAS   /   MC 生产委托");
                    if(owner.prodBench!=null){
                        var bench=owner.prodBench;
                        Widgets.Label(new Rect(0,42,width,30),bench.LabelShort+"  "+bench.Position+"   剩余 "+(ProductionBudget-owner.prodUsed)+" 次");
                        Widgets.Label(new Rect(0,80,width,56),"撤销授权会停止新的请求。已加入的任务仍保留在工作台，可以在殖民地调整。");
                        if(Widgets.ButtonText(new Rect(0,144,173,33),"撤销本次授权")){
                            owner.RevokeProduction("殖民地已撤销授权");Close();
                        }
                        return;
                    }
                    if(!owner.linked||Now-owner.prodSeen>5000){
                        Widgets.Label(new Rect(0,42,width,66),"请等候 MC 连接。确认两端版本一致并解除暂停。");return;
                    }
                    Widgets.Label(new Rect(0,35,width,60),"仅授权一台工作台，最多 15 分钟、累计 24 次。每单 1 至 5 次，使用殖民地材料和人力。取消或重连后已接单的工作保留。");
                    if(chosen>=0&&offered!=null){
                        var selected=candidates[chosen];
                        Widgets.Label(new Rect(0,95,width,28),Limit(selected.LabelShort,20)+"   "+offered.Count+" 种配方");
                        if(offered.Count>0){
                            Widgets.Label(new Rect(0,122,width,28),("包括 "+offered[0].label+(offered.Count>1?"、"+offered[1].label:"")).Truncate(width));
                            if(Widgets.ButtonText(new Rect(0,154,184,32),"确认授权此工作台")){
                                if(owner.GrantProduction(map,selected)){Close();return;}
                                note="工作台已不可用，请重新选择";
                            }
                        }else Widgets.Label(new Rect(0,127,width,42),"没有可用的普通堆叠物配方，请尝试其他工作台。");
                    }
                    Widgets.Label(new Rect(0,188,width,30),candidates.Count==0?"暂无己方可用工作台":note);
                    for(int i=0;i<candidates.Count;i++){
                        var table=candidates[i];float y=222+i*36;
                        if(!BenchOk(table,map))continue;
                        Widgets.Label(new Rect(0,y+3,width-110,28),(table.LabelShort+"   "+table.Position+"   队列 "+table.BillStack.Count).Truncate(width-110));
                        if(Widgets.ButtonText(new Rect(width-104,y,102,31),chosen==i?"已选":"选择")){
                            chosen=i;offered=owner.Offers(table);note="";scroll=Vector2.zero;
                        }
                    }
                }finally{Widgets.EndScrollView();}
            }
        }
    }
}
