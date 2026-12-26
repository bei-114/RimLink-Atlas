using System;
using RimWorld;
using Verse;
using UnityEngine;
namespace MinecraftRimLink
{
    internal sealed partial class Atlas
    {
        bool folded, fired;
        static Color Hue(int c) {return new Color(((c>>16)&255)/255f,((c>>8)&255)/255f,(c&255)/255f,1f);}
        static void Box(float x,float y,float w,float h,int color){Widgets.DrawBoxSolid(new Rect(x,y,w,h),Hue(color));}
        static int Tile(char g,char t,bool roof){
            if(t=='W')return 0xd6d4c5;
            if(t=='D')return 0xcf8144;
            if(t=='T')return 0x174d3b;
            if(t=='C')return 0xe2cd54;
            if(t=='X')return 0xf6a648;
            if(t=='L')return 0xffefb9;
            if(roof)return 0x474959;
            switch(g){
                case 'g':return 0x649c65;
                case 's':return 0xd9b97b;
                case 'd':case 'f':return 0x946043;
                case 'r':case 'p':return 0x89969e;
                case 'b':return 0x716d6e;
                case '~':return 0x408daa;
                case 'w':return 0xc58b56;
                case '?':return 0x855986;
                default:return 0x192833;
            }
        }
        static Vector2 Pixel(Map map,float x,float z) {
            return UI.MapToUIPosition(new Vector3(map.Center.x+.5f+x,0,map.Center.z+.5f-z));
        }
        static void Avatar(Vector2 origin,float s,int hp,float heading) {
            float x=origin.x-6*s,y=origin.y-19*s;
            Box(x+s,y+8*s,10*s,8*s,0x152530);
            Box(x+2*s,y+9*s,8*s,6*s,0xef8849);
            Box(x+5*s,y+9*s,2*s,6*s,0xf7d883);
            Box(x+2*s,y+15*s,3*s,4*s,0x244959);
            Box(x+7*s,y+15*s,3*s,4*s,0x244959);
            Box(x+1*s,y,10*s,9*s,0x111d27);
            Box(x+2*s,y+s,8*s,7*s,0x42aba6);
            Box(x+2*s,y+3*s,8*s,4*s,0x172f41);
            Box(x+3*s,y+4*s,2*s,s,0xc2ffed);
            Box(x+7*s,y+4*s,2*s,s,0xc2ffed);
            Box(x,y-3*s,12*s,1.5f*s,0x0c141b);
            Box(x,y-3*s,12*s*Math.Max(0,Math.Min(1,hp*.01f)),s,hp>40?0x56e7be:0xff6241);
            double rad=heading*Math.PI/180;
            Widgets.DrawLine(origin,new Vector2(origin.x-(float)Math.Sin(rad)*10*s,origin.y+(float)Math.Cos(rad)*10*s),Hue(0xf3cc79),2);
        }
        internal void Gui(RimLinkGameComponent component) {
            if(!active || cells.Length!=Count*3 || fired)return;
            try {
                Map m=component.ChooseMap();
                if(m==null||Find.CurrentMap!=m||Current.ProgramState!=ProgramState.Playing||RimWorld.Planet.WorldRendererUtility.WorldRendered)return;
                bool live=Now-last<6500;
                if(live && PlayerCell(m).InBounds(m)){
                    var a=Pixel(m,dx,dz);float unit=Math.Max(1.25f,Math.Min(4f,Math.Abs(Pixel(m,dx+1,dz).x-a.x)/10f));
                    Avatar(a,unit,playerHP,yaw);
                    if(Widgets.ButtonInvisible(new Rect(a.x-6*unit,a.y-19*unit,12*unit,19*unit)))OpenDesk(m);
                    Widgets.Label(new Rect(a.x-32,a.y-unit*22-22,118,24),name+"  "+playerHP+"%");
                    foreach(var mob in visitors.Values){
                        if(mob.role=='P')continue;
                        var b=Pixel(m,mob.x,mob.z);
                        if(b.x < -100||b.x>UI.screenWidth+100||b.y<0||b.y>UI.screenHeight+50)continue;
                        int color=mob.role=='H'?0xff6654:mob.role=='A'?0xf6d080:0x77d9b5;
                        Box(b.x-6*unit,b.y-12*unit,12*unit,11*unit,0x14252c);
                        Box(b.x-5*unit,b.y-11*unit,10*unit,7*unit,color);
                        Box(b.x-4*unit,b.y-9*unit,2*unit,2*unit,0x14252c);
                        Box(b.x+2*unit,b.y-9*unit,2*unit,2*unit,0x14252c);
                        Box(b.x-5*unit,b.y-3*unit,10*unit*mob.hp/100f,unit,0x62ffad);
                        if(unit>1.4f)Widgets.Label(new Rect(b.x-40,b.y-unit*12-23,130,24),mob.label+" "+mob.hp+"%");
                        Pawn pawn=Find.Selector.SingleSelectedThing as Pawn;
                        if(combat&&mob.role=='H'&&pawn!=null&&pawn.IsColonistPlayerControlled&&pawn.Map==m
                            &&Widgets.ButtonInvisible(new Rect(b.x-7*unit,b.y-13*unit,14*unit,14*unit)))Approach(m,pawn,mob);
                    }
                }
                if(live&&linked){DrawSignal(m,toPlayer,0xf4bf64,"环");DrawSignal(m,fromPlayer,0x51e5cc,"MC");}
                float left=12,top=Math.Max(6,UI.screenHeight-(folded?142:426));
                if(Widgets.ButtonText(new Rect(left,top,folded?190:116,28),(live?"ATLAS  MC":"ATLAS  离线")+(folded?"  +":"  -")))folded=!folded;
                if(folded){
                    if(Widgets.ButtonText(new Rect(left,top+28,190,28),linked&&live&&fromPlayer.Live(Now)?"协作 · "+fromPlayer.Label():"跨界协作"))OpenDesk(m);
                    return;
                }
                if(!noOverview&&Widgets.ButtonText(new Rect(left+118,top,72,28),overview==0?"看全图":overview==1?"看差异":"看中心")){
                    overview=(overview+1)%3;nextOverview=0;
                }
                if(Widgets.ButtonText(new Rect(left,top+252,190,30),linked&&live&&fromPlayer.Live(Now)?"协作  ·  "+fromPlayer.Label():"跨界协作  /  MC"))OpenDesk(m);
                Box(left,top+28,190,223,0x14252c);
                bool danger=live&&combat&&exposed!=0;
                Box(left,top+28,190,2,danger?0xff7048:live?0x52e3c0:0xc79947);
                left+=12;top+=37;
                bool full=Overview(m,left,top,live);
                if(!full){
                for(int z=0;z<N;z++){
                    int x=0;
                    while(x<N){
                        int i=(z*N+x)*3,j=x+1;
                        int color=Tile(preview[i],preview[i+1],preview[i+2]=='1');
                        while(j<N){int p=(z*N+j)*3;if(Tile(preview[p],preview[p+1],preview[p+2]=='1')!=color)break;j++;}
                        Box(left+x*5,top+z*5,(j-x)*5,5,color);x=j;
                    }
                }
                if(viewY==149)foreach(var p in m.mapPawns.FreeColonistsSpawned) {
                    int x=R+p.Position.x-m.Center.x,z=R+m.Center.z-p.Position.z;
                    if(x>=0&&z>=0&&x<N&&z<N)Box(left+5*x,top+5*z,5,5,0xffffff);
                }
                if(live && viewY==149 && Math.Abs(dx)<=R && Math.Abs(dz)<=R){
                    Box(left+5*(dx+R)-2,top+5*(dz+R)-2,9,9,0x12202e);
                    Box(left+5*(dx+R),top+5*(dz+R),5,5,0x56ffdf);
                }
                }
                string status=full?(overview==1?"MC  "+outer.Count+" / "+(m.Size.x*m.Size.z):"黄待回执  红物  紫地"):(hour.ToString("00")+"h  "+weather+"   Y "+viewY);
                Widgets.Label(new Rect(left,top+167,180,24),status);
                string warning="可伤害"+((exposed&1)!=0?" 友方":"")+((exposed&2)!=0?" 中立":"")+((exposed&DownOpen)!=0?" 倒地":"");
                Widgets.Label(new Rect(left,top+187,182,24),danger?warning:hand.Replace("minecraft:","")+"  /  "+playerHP+"%");
            }catch(Exception ex){fired=true;Log.Warning("[Atlas] UI unavailable "+ex);}
        }
    }
}
