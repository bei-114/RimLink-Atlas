using System;
using System.IO;
using System.Collections.Generic;
namespace MinecraftRimLink
{
    internal static class Goods
    {
        static Dictionary<string,string> targets = new Dictionary<string,string>();
        static readonly Dictionary<string,string> defs = Load();
        internal static string Destination(string item) {
            if(item=="wood")return "橡木原木";
            if(item=="food")return "小麦";
            if(item=="iron")return "铁锭";
            string id;
            if(!targets.TryGetValue(item,out id))return item;
            switch(id){
                case "minecraft:gold_ingot": return "金锭";
                case "minecraft:copper_ingot": return "铜锭";
                case "minecraft:coal": return "煤";
                case "minecraft:redstone": return "红石粉";
                case "minecraft:potato": return "马铃薯";
                case "minecraft:emerald": return "绿宝石";
                case "minecraft:leather": return "皮革";
                case "minecraft:white_wool": return "白色羊毛";
                case "minecraft:sweet_berries": return "甜浆果";
                case "minecraft:egg": return "鸡蛋";
                case "minecraft:red_mushroom": return "红色蘑菇";
                case "minecraft:string": return "线";
                default: return id;
            }
        }
        internal static string DefFor(string item) {
            string def;
            return item!=null&&defs.TryGetValue(item,out def)?def:null;
        }
        internal static string Alias(string def) {
            foreach(var p in defs)if(p.Value==def)return p.Key;
            return null;
        }
        internal static IEnumerable<string> Items {get{return defs.Keys;}}
        static Dictionary<string,string> Builtin() {
            return new Dictionary<string,string>{{"wood","WoodLog"},{"iron","Steel"},{"food","RawCorn"}};
        }
        static bool Valid(string s,string extra) {
            foreach(char c in s)if(!(c>='a'&&c<='z'||c>='0'&&c<='9'||extra.IndexOf(c)>=0))return false;
            return s.Length>0;
        }
        static Dictionary<string,string> Load(){
            if(Environment.GetEnvironmentVariable("RIMLINK_ATLAS")!="1")return Builtin();
            try {
                var file=Path.Combine(Path.GetDirectoryName(Protocol.RootDirectory()),"atlas-goods.tsv");
                var result=Builtin();
                var mapped=new Dictionary<string,string>();
                HashSet<string> ids=new HashSet<string>{"minecraft:air","minecraft:iron_ingot","minecraft:oak_log","minecraft:wheat"};
                if(File.Exists(file)&&new FileInfo(file).Length<=32768)foreach(string line in File.ReadAllLines(file)){
                    if(line.StartsWith("#")||String.IsNullOrWhiteSpace(line))continue;
                    var t=line.Split('\t');
                    if(t.Length!=3 || t[0].Length>32||!Valid(t[0],"_")||t[0][0]<'a'||t[0][0]>'z'||result.ContainsKey(t[0])||
                       result.Count>=131||t[2].Length>96||!Valid(t[2],"ABCDEFGHIJKLMNOPQRSTUVWXYZ_.-")||result.ContainsValue(t[2])||!ids.Add(t[1]))return Builtin();
                    string[] key=t[1].Split(':');
                    if(key.Length!=2||!Valid(key[0],"_.-")||!Valid(key[1],"_.-/"))return Builtin();
                    result.Add(t[0],t[2]);
                    mapped.Add(t[0],t[1]);
                }
                targets=mapped;
                return result;
            }catch{return Builtin();}
        }
    }
}
