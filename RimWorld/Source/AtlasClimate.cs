using System;
using System.Text;
using Verse;
using RimWorld;

namespace MinecraftRimLink {
    internal sealed partial class Atlas {
        // Mode 1 follows MC, 2 follows the colony. Only MC's solar phase may follow the clock.
        int skyMode,clockMode,skyRevision,skyRequest,skyIntent;
        long skySeen,weatherAllowed,skyExpiry;
        bool skyLinked;
        void ResetClimate(){
            skyMode=clockMode=skyRevision=skyRequest=skyIntent=0;
            skySeen=weatherAllowed=skyExpiry=0;skyLinked=false;
        }
        bool SkyOnline(){return skyLinked&&Now-skySeen<2500;}
        string ClimateWeatherLabel(){
            if(!SkyOnline())return "天气 未连接";
            if(skyIntent>=1&&skyIntent<=3)return "天气 等待确认";
            return skyMode==1?"天气 MC→环":skyMode==2?"天气 环→MC":"天气 关";
        }
        string ClimateClockLabel(){
            if(!SkyOnline())return "时钟 未连接";
            if(skyIntent>=4)return "时钟 等待确认";
            return clockMode==1?"时钟 环→MC":"时钟 关";
        }
        void CycleClimateWeather(){RequestClimate(1+(skyMode+1)%3);}
        void CycleClimateClock(){RequestClimate(4+1-clockMode);}
        void RequestClimate(int op){
            if(!SkyOnline()||skyIntent!=0)return;
            skyIntent=op;skyRequest++;skyExpiry=Now+4000;
        }
        static int SkyNumber(string s){
            if(s.Length==0||s.Length>9)return -1;
            int n=0;
            foreach(char c in s){
                if(c<'0'||c>'9')return -1;
                n=n*10+c-'0';
            }
            return n;
        }
        // An unmodified older MC can still drive rain via the original header bit.
        bool AcceptClimate(string[] rows,long stamp,long now){
            if(stamp<now-2000||stamp>now+500)return false;
            string row=null;
            foreach(string line in rows)if(line.StartsWith("K\t",StringComparison.Ordinal)){
                if(row!=null)return false;
                row=line;
            }
            if(row==null)return !skyLinked&&climate;
            if(row.Length>100)return false;
            string[] p=row.Split('\t');
            if(p.Length!=7||p[1]!="1"||p[2]!=fightPeer||fightPeer.Length!=32)return false;
            int revision=SkyNumber(p[3]),mode=SkyNumber(p[4]),time=SkyNumber(p[5]),ack=SkyNumber(p[6]);
            if(revision<skyRevision||mode<0||mode>2||time<0||time>1||ack<0||ack>skyRequest||
                ack<skyRequest-(skyIntent==0?0:1))return false;
            if(skyLinked&&revision==skyRevision&&(mode!=skyMode||time!=clockMode))return false;
            // A concurrent MC change supersedes a local proposal without rebasing that proposal.
            // Until it is acknowledged, emit its original revision and do not alter weather.
            if(ack!=skyRequest)return false;
            if(mode!=skyMode)weatherAllowed=0;
            skySeen=now;skyLinked=true;skyIntent=0;
            skyRevision=revision;skyMode=mode;clockMode=time;
            return mode==1;
        }
        void ReadClimate(Map map,string[] rows,long stamp){
            try{
                long now=Now;
                if(!AcceptClimate(rows,stamp,now)||now<weatherAllowed)return;
                if(weather!="Clear"&&weather!="Rain"&&weather!="RainyThunderstorm")return;
                if(map.weatherManager.curWeather.defName==weather||map.weatherDecider.ForcedWeather!=null)return;
                if(weather=="Clear"&&!map.weatherDecider.ClearWeatherAllowed)return;
                var target=DefDatabase<WeatherDef>.GetNamedSilentFail(weather);
                if(target==null)return;
                weatherAllowed=now+3000;
                map.weatherManager.TransitionTo(target);
            }catch(Exception ex){WarnActor("weather",ex);}
        }
        static int SkyType(WeatherDef def){
            if(def.defName=="RainyThunderstorm"||def.defName=="DryThunderstorm")return 2;
            if(def.eventMakers!=null)foreach(var maker in def.eventMakers)
                if(maker!=null&&maker.eventClass!=null&&typeof(WeatherEvent_LightningStrike).IsAssignableFrom(maker.eventClass))return 2;
            return def.rainRate>0f||def.snowRate>0f?1:0;
        }
        static int SolarPhase(int dayTick){
            // RimWorld 00:00 is MC 18000. Full local day = 60000 ticks.
            return ((dayTick%60000+60000)%60000*2/5+18000)%24000;
        }
        void AppendSkyRow(StringBuilder b,int phase,int sky){
            // Do not replay an old click on reconnect. Op 6 acknowledges cancellation only.
            if(skyIntent!=0&&Now>skyExpiry)skyIntent=6;
            b.Append("K\t1\t").Append(fightPeer).Append('\t').Append(skyRevision).Append('\t')
                .Append(skyRequest).Append('\t').Append(skyIntent).Append('\t').Append(phase).Append('\t').Append(sky).Append('\n');
        }
        void AppendClimate(StringBuilder b,Map map){
            try{AppendSkyRow(b,SolarPhase(GenLocalDate.DayTick(map)),SkyType(map.weatherManager.curWeather));}
            catch(Exception ex){WarnActor("weather sample",ex);}
        }
    }
}
