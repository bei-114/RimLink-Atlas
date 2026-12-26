using System;
using System.IO;
using System.Reflection;
using System.Runtime.CompilerServices;
using System.Text.Json;
using MinecraftRimLink;
using Verse;

public static class TestLoad
{
    private static void TestLink(Assembly bridge)
    {
        Type type=bridge.GetType("MinecraftRimLink.Atlas",true);
        BindingFlags flags=BindingFlags.NonPublic|BindingFlags.Public|BindingFlags.Instance|BindingFlags.Static;
        MethodInfo parse=type.GetMethod("ParseSignal",flags),sample=type.GetMethod("Sample",flags),slot=type.GetMethod("SlotText",flags);
        const string peer="0123456789abcdef0123456789abcdef";
        const long now=1780000000123;
        var signals=Environment.GetEnvironmentVariable("ATLAS_LINK_VECTORS");
        string[] vector=String.IsNullOrEmpty(signals)?null:signals.Split(';');
        for(int i=0;i<4;i++){
            string text=vector==null?"Y\t1\t"+peer+"\t"+now+"\t"+(i+1)+"\t"+(i%2==0?-125:124)+"\t"+(i<2?-124:125)+"\t"+(now-1)+"\t1\t7":
                System.Text.Encoding.UTF8.GetString(Convert.FromBase64String(vector[i]));
            object pin=parse.Invoke(null,new object[]{new[]{text},peer,250,250,125,125,now});
            if(pin==null)throw new Exception("Lost map signal");
            var p=pin.GetType();
            if((int)p.GetField("kind",flags).GetValue(pin)!=i+1||(int)p.GetField("stop",flags).GetValue(pin)!=7)
                throw new Exception("Unexpected map signal");
            p.GetField("ack",flags).SetValue(pin,now);
            p.GetField("state",flags).SetValue(pin,1+i%3);
            p.GetField("stop",flags).SetValue(pin,8);
            string result=(string)p.GetMethod("Row",flags).Invoke(pin,new object[]{peer});
            if(vector!=null)Console.WriteLine("LINK_ECHO "+Convert.ToBase64String(System.Text.Encoding.UTF8.GetBytes(result)));
            if(parse.Invoke(null,new object[]{new[]{text,text},peer,250,250,125,125,now})!=null||
               parse.Invoke(null,new object[]{new[]{text},"bad",250,250,125,125,now})!=null||
               parse.Invoke(null,new object[]{new[]{text},peer,33,33,16,16,now})!=null)throw new Exception("Accepted invalid map signal");
            object expired=parse.Invoke(null,new object[]{new[]{text},peer,250,250,125,125,now+180001});
            if((long)p.GetField("id",flags).GetValue(expired)!=0)throw new Exception("Expired marker replayed");
        }
        for(int i=0;i<62500;i++){
            var c=(IntVec3)sample.Invoke(null,new object[]{i,1,250,250});
            if(c.x!=i%250||c.z!=249-i/250)throw new Exception("Unexpected survey orientation");
        }
        if((string)slot.Invoke(null,new object[]{"bWluZWNyYWZ0OndoZWF0*7"})!="wheat ×7"||
           (string)slot.Invoke(null,new object[]{"bad*0"})!="?")throw new Exception("Bad slot preview");
        Console.WriteLine("CHECK PASS signals, 62500 map coordinates, invalid messages, slot preview");
    }
    // Optionally consume Java's four actual request rows and emit the DLL's replies.
    // No game state, save or live mailbox is involved.
    private static void TestCombat(Assembly bridge)
    {
        Type type=bridge.GetType("MinecraftRimLink.Atlas",true);
        BindingFlags flags=BindingFlags.NonPublic|BindingFlags.Instance|BindingFlags.Static;
        object instance=Activator.CreateInstance(type,true);
        MethodInfo reset=type.GetMethod("ResetFights",flags),read=type.GetMethod("ReadExposure",flags);
        MethodInfo attack=type.GetMethod("MayHit",flags),hit=type.GetMethod("ImpactAllowed",flags);
        MethodInfo side=type.GetMethod("SideFor",flags),row=type.GetMethod("SideRow",flags);
        FieldInfo token=type.GetField("fightPeer",flags),open=type.GetField("exposed",flags),active=type.GetField("combat",flags);
        const string peer="0123456789abcdef0123456789abcdef";
        string test=Environment.GetEnvironmentVariable("ATLAS_COMBAT_VECTORS");
        string[] vector=String.IsNullOrEmpty(test)?null:test.Split(';');
        if(vector!=null&&vector.Length!=8)throw new Exception("Expected 8 Java control frames");
        foreach(string c in new[]{"0000N","0001F","0100F","0110F","0010H","0011H","1100f","1010h","1000n","1001f","1110f"}){
            char value=(char)side.Invoke(null,new object[]{c[0]=='1',c[1]=='1',c[2]=='1',c[3]=='1'});
            if(value!=c[4])throw new Exception("Unexpected pawn allegiance "+c);
        }
        token.SetValue(instance,peer);
        for(int mask=0;mask<=7;mask++){
            string request=vector==null?"J\t1\t"+peer+"\t"+(mask&3)+"\nJD\t1\t"+peer+"\t"+(mask>>2):Decode(vector[mask]).TrimEnd('\n');
            var rows=request.Split('\n');
            int parsed=(int)read.Invoke(null,new object[]{rows,peer,true});
            if(parsed!=mask||(int)read.Invoke(null,new object[]{rows,peer,false})!=0)throw new Exception("Protection mask mismatch");
            active.SetValue(instance,true);open.SetValue(instance,parsed);
            var output=new System.Text.StringBuilder();
            type.GetMethod("AppendCombat",flags).Invoke(instance,new object[]{output});
            int id=1;
            foreach(char team in "FNHXfnh"){
                output.Append((string)row.Invoke(null,new object[]{id++,team}));
                bool down=team=='f'||team=='n'||team=='h';
                bool expect=team=='H'||team=='F'&&(mask&1)!=0||team=='N'&&(mask&2)!=0||
                    team=='h'&&(mask&4)!=0||team=='f'&&(mask&5)==5||team=='n'&&(mask&6)==6;
                if((bool)attack.Invoke(null,new object[]{true,mask,team})!=expect||
                   (bool)attack.Invoke(null,new object[]{false,mask,team}))throw new Exception("Player attack gate mismatch");
                foreach(bool shot in new[]{false,true}){
                    var origin=new IntVec3(100,0,100);
                    var near=new IntVec3(shot?120:102,0,100);
                    var far=new IntVec3(shot?130:112,0,100);
                    if((bool)hit.Invoke(instance,new object[]{true,team,shot,origin,near})!=expect||
                       (bool)hit.Invoke(instance,new object[]{true,team,shot,origin,far})||
                       (bool)hit.Invoke(instance,new object[]{false,team,shot,origin,near})==down)throw new Exception("Impact rule mismatch "+team+" mask="+mask);
                }
            }
            if(vector!=null)Console.WriteLine("COMBAT_ECHO "+Convert.ToBase64String(System.Text.Encoding.UTF8.GetBytes(output.ToString())));
        }
        string valid="J\t1\t"+peer+"\t3";
        string downRow="JD\t1\t"+peer+"\t1";
        if((int)read.Invoke(null,new object[]{new[]{valid},peer,true})!=3||
           (int)read.Invoke(null,new object[]{new[]{downRow,valid},peer,true})!=7)throw new Exception("Compatibility or row order");
        foreach(string[] bad in new[]{new[]{valid,valid},new[]{valid+"0"},new[]{valid.Replace(peer,"wrong")},
                    new[]{"J\t2\t"+peer+"\t3"},new[]{"J\t1\t"+peer+"\t-1"},new[]{downRow},
                    new[]{valid,downRow,downRow},new[]{valid,downRow+"0"},new[]{valid,"JD\t1\t"+peer+"\t2"},
                    new[]{valid,downRow.Replace(peer,"wrong")},new[]{valid,"JD\t2\t"+peer+"\t1"}})
            if((int)read.Invoke(null,new object[]{bad,peer,true})!=-1)throw new Exception("Malformed control accepted");
        if((int)read.Invoke(null,new object[]{new[]{"B\t1\t1\t0"},peer,true})!=0)throw new Exception("Missing control enabled friendly fire");
        reset.Invoke(instance,null);
        if((bool)active.GetValue(instance)||(int)open.GetValue(instance)!=0||(string)token.GetValue(instance)==peer||
            (int)read.Invoke(null,new object[]{new[]{valid},(string)token.GetValue(instance),true})!=-1)throw new Exception("Replayed previous session");
        Console.WriteLine("CHECK PASS combat: 8 masks, downed and standing, current allegiance, melee and projectile range, commands, old frames, reconnect");
    }
    private static void TestRaceRows(Assembly bridge)
    {
        Type atlas=bridge.GetType("MinecraftRimLink.Atlas",true);
        object writer=Activator.CreateInstance(atlas,true);
        BindingFlags flags=BindingFlags.NonPublic|BindingFlags.Instance|BindingFlags.Static;
        var requests=new System.Collections.Generic.Dictionary<int,int>();
        MethodInfo views=atlas.GetMethod("ParseViews",flags);
        views.Invoke(null,new object[]{"17:2,42:3,17:1,0:0,8:9,abc:0,3:-1,4:2:3",requests});
        if(requests.Count!=2||requests[17]!=1||requests[42]!=3)throw new Exception("Bad direction filter");
        string crowded="";
        for(int i=1;i<=24;i++)crowded+=i+":1,";
        views.Invoke(null,new object[]{crowded,requests});
        if(requests.Count!=16)throw new Exception("Portrait budget");
        views.Invoke(null,new object[]{null,requests});
        if(requests.Count!=0)throw new Exception("Stale portrait requests");
        Console.WriteLine("CHECK PASS portrait request filtering, limit and fallback");
        MethodInfo outer=atlas.GetMethod("Outer",flags);
        int cells=0;
        for(int x=-127;x<=127;x++)for(int z=-127;z<=127;z++)
            if((bool)outer.Invoke(null,new object[]{x,z,125,125,250,250}))cells++;
        if(cells!=61411)throw new Exception("Colony boundary mismatch");
        MethodInfo tileReply=atlas.GetMethod("TileReply",flags);
        string emptyLayers=new string('.',512);
        foreach(int count in new[]{0,1,48,256})foreach(bool optIn in new[]{false,true}){
            string replyLine=(string)tileReply.Invoke(null,new object[]{-1,2,78,emptyLayers,count,optIn});
            string expected="Z\t-1\t2\t78\t"+emptyLayers+(optIn&&count!=0?"\t"+count:"")+"\n";
            if(replyLine!=expected)throw new Exception("Invalid deferred surface acknowledgement");
        }
        Console.WriteLine("CHECK PASS optional surface retry counts and unmodified legacy replies");
        MethodInfo layer=atlas.GetMethod("ResolveLayer",flags);
        foreach(string test in new[]{"gg__.1g","gg__.0.","gg__g0g","ggg_g0.","pggg.0p","pgsg.0.","pgssp0p"}){
            char result=(char)layer.Invoke(null,new object[]{test[0],test[1],test[2],test[3],test[4],test[5]=='1'});
            if(result!=test[6])throw new Exception("Surface transition "+test);
        }
        MethodInfo itemFlow=atlas.GetMethod("SendItem",flags);
        // Current and previous colony, current and previous MC, pending, seed, expected.
        foreach(string test in new[]{"W---.0W","WW--W0W","WWD-W0.","WWWW.0.","-WDD.0.","-WWW.0-","DWW-W0D","-WW-W0-","T---.1T"}){
            char sent=(char)itemFlow.Invoke(null,new object[]{test[0],test[1],test[2],test[3],test[4],test[5]=='1'});
            if(sent!=test[6])throw new Exception("Surface object "+test);
        }
        if((char)layer.Invoke(null,new object[]{'p','w','w','g','w',false})!='p')
            throw new Exception("Delayed echo replaced newer floor");
        MethodInfo doorRule=atlas.GetMethod("DoorOrder",flags);
        foreach(int[] test in new[]{new[]{4,0,5,0,1,0,36,1},new[]{4,0,5,1,0,0,36,1},new[]{4,0,5,1,0,1,36,0},
            new[]{4,0,5,0,1,0,37,0},new[]{4,4,5,0,1,0,4,0},new[]{4,2,22,0,1,0,4,0},new[]{8,2,6,0,1,0,4,0}}){
            bool allow=(bool)doorRule.Invoke(null,new object[]{test[0],test[1],test[2],test[3]==1,test[4]==1,test[5]==1,test[6]});
            if(allow!=(test[7]==1))throw new Exception("Door operation rejected incorrectly");
        }
        Console.WriteLine("CHECK PASS surface echoes, unrelated buildings, door permissions and stale messages");
        MethodInfo ground=atlas.GetMethod("WritesFloor",flags);
        foreach(string s in new[]{"dff0","gdf0","dgg0","pgg1","w~~1","p_p0","~gg0"})
            if((bool)ground.Invoke(null,new object[]{s[0],s[1],s[2]})!=(s[3]=='1'))throw new Exception("Surface floor "+s);
        MethodInfo blow=atlas.GetMethod("FreshBlow",flags);
        foreach(int[] a in new[]{new[]{8,7,999,5,1},new[]{7,7,999,5,0},new[]{6,7,999,5,0},new[]{8,7,-2000,5,0},new[]{8,7,999,99,0}}){
            bool valid=(bool)blow.Invoke(null,new object[]{a[0],a[1],(long)a[2],1000L,a[3]});
            if(valid!=(a[4]==1))throw new Exception("Duplicate or stale combat event");
        }
        Console.WriteLine("CHECK PASS outer 61411 cells, terrain synchronization, reject duplicate and stale attacks");
        MethodInfo row=atlas.GetMethod("RaceRow",flags);
        MethodInfo race=atlas.GetMethod("RaceId",flags);
        var pawn=(Pawn)RuntimeHelpers.GetUninitializedObject(typeof(Pawn));
        pawn.thingIDNumber=314;
        if((string)race.Invoke(null,new object[]{pawn})!="-")throw new Exception("Null race fallback");
        string other=(string)row.Invoke(writer,new object[]{pawn,false});
        if(other!="R\t314\tother\tLQ==\tLQ==\tLQ==\n")throw new Exception("Non-human pawn");
        pawn.def=(ThingDef)RuntimeHelpers.GetUninitializedObject(typeof(ThingDef));
        pawn.def.defName="New_CustomRace";
        if((string)race.Invoke(null,new object[]{pawn})!="New_CustomRace")throw new Exception("Unknown race lost");
        string noGenes=(string)row.Invoke(writer,new object[]{pawn,true});
        if(noGenes!="R\t314\tperson\tLQ==\tLQ==\tLQ==\n")throw new Exception("HAR without Biotech");
        Console.WriteLine("CHECK PASS pawn with null def, custom def, no genes and non-human record");
        string har=Environment.GetEnvironmentVariable("ATLAS_TEST_HAR");
        if(!String.IsNullOrEmpty(har)){
            Type alien=Assembly.LoadFrom(har).GetType("AlienRace.ThingDef_AlienRace",true);
            pawn.def=(ThingDef)RuntimeHelpers.GetUninitializedObject(alien);
            pawn.def.defName="Ratkin";
            if((string)race.Invoke(null,new object[]{pawn})!="Ratkin")throw new Exception("Alien ThingDef lost");
            Console.WriteLine("CHECK PASS HAR subclass "+alien.FullName+" with synthetic Ratkin defName");
        }
        if(Environment.GetEnvironmentVariable("RIMLINK_ATLAS")=="1"){
            atlas.GetMethod("LoadVisualGenes",flags).Invoke(writer,null);
            var genes=(System.Collections.Generic.HashSet<string>)atlas.GetField("visualGenes",flags).GetValue(writer);
            if(!genes.Contains("Tail_Furry")||!genes.Contains("Ears_Cat")||genes.Contains("Ratkin"))throw new Exception("Gene allowlist");
            Console.WriteLine("CHECK PASS visual gene selection: "+genes.Count);
            var tracker=(RimWorld.Pawn_GeneTracker)RuntimeHelpers.GetUninitializedObject(typeof(RimWorld.Pawn_GeneTracker));
            pawn.genes=tracker;
            Type g=tracker.GetType();
            var xeno=(RimWorld.XenotypeDef)RuntimeHelpers.GetUninitializedObject(typeof(RimWorld.XenotypeDef));
            xeno.defName="Baseliner";xeno.label="Baseliner";
            g.GetField("pawn",flags|BindingFlags.Public).SetValue(tracker,pawn);
            g.GetField("xenotype",flags|BindingFlags.Public).SetValue(tracker,xeno);
            g.GetField("xenotypeName",flags|BindingFlags.Public).SetValue(tracker,"Mist");
            var visual=new System.Collections.Generic.List<Verse.Gene>();
            foreach(string name in new string[]{"Tail_Furry","NotAnAppearanceGene","Ears_Cat"}){
                var gene=(Verse.Gene)RuntimeHelpers.GetUninitializedObject(typeof(Verse.Gene));
                gene.def=(Verse.GeneDef)RuntimeHelpers.GetUninitializedObject(typeof(Verse.GeneDef));
                gene.def.defName=name;
                gene.pawn=pawn;
                visual.Add(gene);
            }
            g.GetField("cachedGenes",flags|BindingFlags.Public).SetValue(tracker,visual);
            string profile=(string)row.Invoke(writer,new object[]{pawn,true});
            string[] fields=profile.Trim().Split('\t');
            if(fields.Length!=6||Decode(fields[3])!="Baseliner"||Decode(fields[4])!="Mist"||Decode(fields[5])!="Tail_Furry,Ears_Cat")
                throw new Exception("Unexpected profile "+profile);
            Console.WriteLine("CHECK PASS Biotech custom xenotype name, active visual genes and exclusion of unrelated genes");
        }
    }
    private static string Decode(string data){return System.Text.Encoding.UTF8.GetString(Convert.FromBase64String(data));}
    public static int Main(string[] args)
    {
        try
        {
            Assembly assembly = Assembly.LoadFrom(args[0]);
            foreach (Type type in assembly.GetTypes())
            {
                foreach (MethodInfo method in type.GetMethods(BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Static | BindingFlags.Instance | BindingFlags.DeclaredOnly))
                {
                    if (method.ContainsGenericParameters) continue;
                    RuntimeHelpers.PrepareMethod(method.MethodHandle);
                    Console.WriteLine("JIT_OK " + type.FullName + "." + method.Name);
                }
                foreach (ConstructorInfo constructor in type.GetConstructors(BindingFlags.Public | BindingFlags.NonPublic | BindingFlags.Instance | BindingFlags.Static)) RuntimeHelpers.PrepareMethod(constructor.MethodHandle);
            }
            if (!typeof(Mod).IsAssignableFrom(typeof(RimLinkMod)) || !typeof(GameComponent).IsAssignableFrom(typeof(RimLinkGameComponent))) throw new Exception("Incorrect game base classes.");
            Console.WriteLine("CHECK PASS real game Mod and GameComponent base types");
            TestRaceRows(assembly);
            TestCombat(assembly);
            TestLink(assembly);
            using (JsonDocument manifest = JsonDocument.Parse(File.ReadAllText(Path.Combine(args[1], "manifest.json"))))
            {
                int passed = 0;
                foreach (JsonElement vector in manifest.RootElement.EnumerateArray())
                {
                    string name = vector.GetProperty("name").GetString();
                    bool valid;
                    try
                    {
                        Request request = Protocol.ReadRequest(Path.Combine(args[1], vector.GetProperty("file").GetString()), vector.GetProperty("expected_id").GetString(), vector.GetProperty("expected_channel").GetString());
                        valid = true;
                        if (vector.GetProperty("expected_valid").GetBoolean() && (request.Item != vector.GetProperty("expected_item").GetString() || request.Count != vector.GetProperty("expected_count").GetInt32())) throw new Exception("Payload differs.");
                    }
                    catch (InvalidDataException) { valid = false; }
                    catch (System.Xml.XmlException) { valid = false; }
                    if (valid != vector.GetProperty("expected_valid").GetBoolean()) throw new Exception("Vector mismatch " + name);
                    Console.WriteLine("CHECK PASS vector=" + name + " valid=" + valid);
                    passed++;
                }
                Console.WriteLine("CHECK PASS PROTOCOL_VECTORS=" + passed);
            }
            string temp = Path.Combine(Path.GetTempPath(), "RimLink-CLR-" + Guid.NewGuid().ToString("N"));
            string channel = "clr-isolated-test", id = Guid.NewGuid().ToString("N");
            Request test = new Request { Id = id, Channel = channel, Item = "wood", Count = 16 };
            if (!Protocol.WriteRequest(temp, test) || Protocol.ReadRequest(Path.Combine(temp, id + ".xml"), id, channel).Count != 16 || Protocol.WriteRequest(temp, test)) throw new Exception("Atomic request no-overwrite test failed.");
            string ack = Path.Combine(temp, "acks");
            if (!Protocol.WriteAck(ack, id, channel, true, 16, "Delivered to colony") || !Protocol.AcceptedAck(Path.Combine(ack, id + ".xml"), test) || Protocol.WriteAck(ack, id, channel, false, 0, "Must not overwrite")) throw new Exception("Acknowledgement roundtrip/no-overwrite failed.");
            Console.WriteLine("CHECK PASS request and ack roundtrip, immutable final files, temp=" + temp);
            if (Environment.GetEnvironmentVariable("RIMLINK_ATLAS")=="1"){
                if (!Protocol.ValidItem("copper") || Protocol.ValidItem("unmapped")) throw new Exception("goods config");
                test.Item="copper"; test.Id=Guid.NewGuid().ToString("N");
                string final, part=Protocol.StageRwRequest(temp,test,out final);
                Protocol.PublishStaged(part,final);
                if (Protocol.ReadRequest(final,test.Id,channel).Item!="copper")throw new Exception("custom item");
                Console.WriteLine("CHECK PASS configured copper stage, publish and parse");
            }
            Console.WriteLine("CHECK PASS CLR_LOAD_AND_JIT_COMPLETE game methods compiled but not executed. Real map spawning requires isolated -quicktest.");
            return 0;
        }
        catch (Exception error) { Console.Error.WriteLine(error); return 1; }
    }
}
