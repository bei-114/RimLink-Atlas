using System;
using System.Collections.Generic;
using RimWorld;
using Verse;
using Verse.AI;
using UnityEngine;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        void OpenDesk(Map m){
            if(!Find.WindowStack.IsOpen<Desk>())Find.WindowStack.Add(new Desk(this,m));
        }
        void DrawSignal(Map m,Signal s,int color,string source){
            if(!s.Live(Now))return;
            var p=Pixel(m,s.x,s.z);
            if(p.x<0||p.y<0||p.x>UI.screenWidth||p.y>UI.screenHeight)return;
            Box(p.x-1,p.y-34,2,34,color);Box(p.x,p.y-34,12,7,color);
            Box(p.x-6,p.y-1,12,2,color);
            Box(p.x+14,p.y-39,83,24,0x14252c);
            Widgets.Label(new Rect(p.x+18,p.y-39,80,24),source+" "+CallNames[s.kind]);
        }
        sealed class Desk:Window {
            readonly Atlas link;
            readonly Map map;
            readonly string token;
            int pawnId;
            string message="";
            public override Vector2 InitialSize {get{return new Vector2(Math.Min(608,UI.screenWidth-8),Math.Min(638,UI.screenHeight-8));}}
            internal Desk(Atlas a,Map m){
                link=a;map=m;token=a.fightPeer;
                doCloseX=true;closeOnClickedOutside=true;forcePause=false;draggable=true;
                preventCameraMotion=false;absorbInputAroundWindow=false;
                var pawn=Find.Selector.SingleSelectedThing as Pawn;
                if(pawn!=null&&pawn.IsColonistPlayerControlled&&pawn.Map==map)pawnId=pawn.thingIDNumber;
            }
            static void TextAt(float x,float y,float w,string text){
                Widgets.Label(new Rect(x,y,w,26),text.Truncate(w));
            }
            static bool Click(float x,float y,float w,string label){
                return Widgets.ButtonText(new Rect(x,y,w,30),label);
            }
            void Locate(IntVec3 c) {
                if(!c.InBounds(map)){message="目标已离开共享区";return;}
                Close();CameraJumper.TryJump(c,map);
            }
            void Choose(int kind){
                Close();
                var pos=new TargetingParameters{canTargetLocations=true,canTargetPawns=false,canTargetBuildings=false,canTargetItems=false};
                pos.validator=t=>t.Cell.InBounds(map)&&!t.Cell.Fogged(map);
                Find.Targeter.BeginTargeting(pos,delegate(LocalTargetInfo t){
                    if(token!=link.fightPeer||map!=Find.CurrentMap||Now-link.last>4800||!link.linked)return;
                    if(!link.SendPin(map,t.Cell,kind)){Messages.Message("标记未发出，请检查连接和可见范围",MessageTypeDefOf.RejectInput,false);return;}
                    Messages.Message("已向 MC 标记 · "+link.toPlayer.Label(),MessageTypeDefOf.NeutralEvent,false);
                });
            }
            void SelectPawn() {
                var options=new List<FloatMenuOption>();
                foreach(Pawn pawn in map.mapPawns.FreeColonistsSpawned){
                    Pawn p=pawn;
                    if(!CanSend(p))continue;
                    options.Add(new FloatMenuOption(p.LabelShort+"  #"+p.thingIDNumber,delegate{pawnId=p.thingIDNumber;}));
                }
                if(options.Count==0)message="当前没有可派遣的殖民者";
                else Find.WindowStack.Add(new FloatMenu(options));
            }
            bool CanSend(Pawn p){
                return p!=null&&p.Map==map&&p.Spawned&&p.IsColonistPlayerControlled&&p.drafter!=null&&!p.DeadOrDowned&&!p.InMentalState&&p.jobs!=null;
            }
            void Dispatch(Pawn pawn,bool follow){
                if(!CanSend(pawn)){message="请先选择一名可以征召的殖民者";return;}
                if(follow){
                    if(link.playerHP<=0||!link.PlayerCell(map).InBounds(map)||Math.Abs(link.y-150)>5){message="玩家不在共享地表";return;}
                    message=link.Order(map,"follow",pawnId)=="No path"?"没有可达路径":"已下令护送 MC 玩家";
                    return;
                }
                var goal=link.fromPlayer.Cell(map);
                for(int i=0;i<21;i++){
                    var c=goal+GenRadial.RadialPattern[i];
                    if(!c.InBounds(map)||!c.Standable(map)||c.Fogged(map)||!pawn.CanReach(c,PathEndMode.OnCell,Danger.Some))continue;
                    bool was=pawn.Drafted;
                    pawn.drafter.Drafted=true;
                    if(!pawn.jobs.TryTakeOrderedJob(JobMaker.MakeJob(JobDefOf.Goto,c))){pawn.drafter.Drafted=was;break;}
                    if(link.followers==pawnId)link.followers=0;
                    if(link.fighter==pawnId){link.fighter=0;link.selectedTarget=null;}
                    link.Respond(1);link.dispatchPawn=pawnId;
                    message=pawn.LabelShort+" 已出发，抵达后仍保持征召";return;
                }
                message="没有可达路径，或角色拒绝了任务";
            }
            Vector2 scroll;
            public override void DoWindowContents(Rect area){
                if(area.width>=540&&area.height>=585){DrawDesk(area);return;}
                var content=new Rect(0,0,Math.Max(540,area.width-18),596);
                Widgets.BeginScrollView(area,ref scroll,content);
                try{DrawDesk(content);}finally{Widgets.EndScrollView();}
            }
            void DrawDesk(Rect area){
                var a=link;
                if(token!=a.fightPeer||map!=Find.CurrentMap){Close();return;}
                TextAt(6,1,480,"ATLAS    /    跨界协作                         "+(a.linked&&Now-a.last<4800?"已连接":"等待连接"));
                Box(5,32,area.width-10,2,0x55d5ba);
                if(!a.linked||Now-a.last>4800){
                    TextAt(6,55,490,"等待 MC 和殖民地恢复同步，请检查暂停状态与两端版本。");return;
                }
                TextAt(6,44,394,Limit(a.name,18)+"    生命 "+a.playerHP+"%     X "+(17+(int)Math.Floor(a.dx+.5))+"  Y "+a.y+"  Z "+(-8+(int)Math.Floor(a.dz+.5)));
                if(Click(405,39,129,"定位玩家")){Locate(a.PlayerCell(map));return;}
                if(a.hotbar!=null){
                    TextAt(6,74,530,a.vitals);
                    for(int i=0;i<9;i++){
                        int x=6+i%3*177,y=102+i/3*25;
                        Box(x,y,174,23,i==a.activeSlot?0x286260:0x20323b);
                        TextAt(x+4,y,166,(i+1)+"   "+Limit(a.hotbar[i],20));
                    }
                }else TextAt(6,82,520,"快捷栏数据不可用");
                TextAt(6,186,530,"发送至 MC    /    选一种标记，再点地图上的可见位置");
                for(int i=1;i<5;i++)if(Click(6+133*(i-1),213,128,CallNames[i])){Choose(i);return;}
                if(a.toPlayer.Live(Now)){
                    TextAt(6,251,392,"发出    "+a.toPlayer.Label()+"    ·    "+ResponseNames[a.playerResponse]);
                    if(Click(405,246,129,"撤回标记"))a.CancelPin();
                }else TextAt(6,251,525,"发出    暂无标记");
                Box(6,283,526,1,0x50616a);
                bool incoming=a.fromPlayer.Live(Now);
                TextAt(6,292,385,incoming?"收到    "+a.fromPlayer.Label()+"    ·    "+ResponseNames[a.toPlayer.state]:"收到    暂无玩家请求");
                if(incoming){
                    if(Click(405,289,129,"定位请求")){Locate(a.fromPlayer.Cell(map));return;}
                    if(Click(6,324,128,"接收"))a.Respond(1);
                    if(Click(139,324,128,"已抵达"))a.Respond(2);
                    if(Click(272,324,128,"拒绝"))a.Respond(3);
                    if(Click(405,324,129,"派往标记"))Dispatch(a.FindPawn(map,pawnId),false);
                }
                Pawn selected=pawnId>0?a.FindPawn(map,pawnId):null;
                TextAt(6,365,525,"选择队员    /    派遣与护送会征召队员，结束后请解除");
                if(Click(6,393,207,CanSend(selected)?Limit(selected.LabelShort,16)+"   ▾":"选择殖民者"))SelectPawn();
                if(Click(218,393,154,"护送玩家"))Dispatch(selected,true);
                if(Click(377,393,157,"解除征召")){
                    if(CanSend(selected)){
                        if(a.followers==pawnId)a.followers=0;
                        if(a.fighter==pawnId){a.fighter=0;a.selectedTarget=null;}
                        selected.drafter.Drafted=false;
                        if(a.dispatchPawn==pawnId)a.Respond(3);
                        message="已解除征召";
                    }else message="请先选择队员";
                }
                Box(6,435,526,1,0x50616a);
                if(Click(6,448,172,a.ClimateWeatherLabel()))a.CycleClimateWeather();
                if(Click(183,448,172,a.ClimateClockLabel()))a.CycleClimateClock();
                if(Click(360,448,174,a.stopId!=a.stopSeen?"等待停战确认":"紧急停战")){a.CeaseFire();message="已请求 MC 关闭战斗并恢复保护";}
                TextAt(6,487,530,"跨界战斗 "+(a.combat?"开":"关")+"   友方保护 "+((a.exposed&1)==0?"开":"关")+"   中立保护 "+((a.exposed&2)==0?"开":"关")+"   倒地保护 "+((a.exposed&DownOpen)==0?"开":"关"));
                if(Click(6,517,128,a.PowerLabel())){Close();a.ChoosePower(map);return;}
                TextAt(140,521,260,a.PowerStatus());
                if(Click(405,517,129,a.ProductionLabel()))a.OpenProduction(map);
                TextAt(6,556,530,message.Length==0?"MC 玩家可按 V 打开联动地图。标记保留 3 分钟。":message);
            }
        }
    }
}
