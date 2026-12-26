package rimlink;

import java.nio.file.*;
import java.util.function.BiPredicate;

/** No game loading, no references to the user's actual ticket or worlds. */
public final class LaunchTest {
    static int checks;
    static final String ID="rimlink-atlas-24";
    static final long NOW=2000000000000L;
    static final BiPredicate<Long,Long> LIVE=(id,t)->id==72 && t==NOW-10000;
    static void require(boolean condition){
        if(!condition)throw new AssertionError("launch check "+(checks+1));
        checks++;
    }
    public static void main(String[] args) throws Exception {
        Path root=Files.createTempDirectory(Path.of(args[0]).toAbsolutePath().normalize(),"Atlas 检查 ");
        Path world=root.resolve(Path.of("RimLinkAtlas","saves",ID));
        Path box=root.resolve(Path.of("SharedWorld","Integration","mailbox"));
        Path ticket=root.resolve(ID+".join");
        Files.createDirectories(world);
        Files.createDirectories(box.resolve("channels").resolve(ID));
        Files.writeString(box.resolveSibling("atlas-goods.tsv"),"");
        String text=String.join("\r\n","ATLAS-JOIN-1",""+(NOW-2000),"72",""+(NOW-10000),world.toString(),box.toString())+"\r\n";
        require(AtlasLaunch.check(ticket,world,ID,NOW,LIVE)==null);
        Files.writeString(ticket,text);
        require(box.equals(AtlasLaunch.check(ticket,world,ID,NOW,LIVE)));
        require(AtlasLaunch.check(ticket,world,ID,NOW,(n,t)->false)==null);
        require(AtlasLaunch.check(ticket,world,ID,NOW+43_200_000L,LIVE)==null);
        require(AtlasLaunch.check(ticket,world,ID,NOW-60000,LIVE)==null);
        require(AtlasLaunch.check(ticket,world,"rimlink-atlas-25",NOW,LIVE)==null);
        require(AtlasLaunch.check(ticket,root.resolve(Path.of("elsewhere","RimLinkAtlas","saves",ID)),ID,NOW,LIVE)==null);
        for(String bad:new String[]{text+"extra",text.replace("ATLAS-JOIN-1","ATLAS-JOIN-0"),
                text.replace("72","73"),text.replace(""+(NOW-10000),""+(NOW-9999)),
                text.replace(ID,"rimlink-atlas-32"),text.replace(box.toString(),"."),
                text.replace(box.toString(),root.toString()),"X".repeat(9000)}){
            Files.writeString(ticket,bad);
            require(AtlasLaunch.check(ticket,world,ID,NOW,LIVE)==null);
        }
        Files.writeString(ticket,text);
        Path integration=AtlasLaunch.project(root.toString());
        require(integration.equals(root.resolve(Path.of("Documents","deepseek-harness","default-workspace",
                "minecraft-rimworld","SharedWorld","Integration"))));
        Path active=integration.resolve("RimLinkAtlas").resolve(ID+".join");
        Path realBox=integration.resolve("mailbox");
        Files.createDirectories(active.getParent());
        Files.createDirectories(realBox.resolve("channels").resolve(ID));
        Files.writeString(integration.resolve("atlas-goods.tsv"),"");
        // A valid but unrelated mailbox cannot be selected by the project ticket.
        Files.writeString(active,text);
        require(AtlasLaunch.find(world,ID,NOW,LIVE,root.toString(),null)==null);
        Path old=root.resolve("Local/RimLinkAtlas").resolve(ID+".join");
        Files.createDirectories(old.getParent());
        Files.writeString(old,text);
        String local=old.getParent().getParent().toString();
        require(box.equals(AtlasLaunch.find(world,ID,NOW,LIVE,root.toString(),local)));
        Files.writeString(active,text.replace(box.toString(),realBox.toString()));
        require(realBox.equals(AtlasLaunch.find(world,ID,NOW,LIVE,root.toString(),local)));
        require(realBox.equals(AtlasLaunch.find(world,ID,NOW,LIVE,root.toString(),null)));
        require(AtlasLaunch.find(world,ID,NOW,(pid,birth)->false,root.toString(),local)==null);
        require(AtlasLaunch.find(world,ID,NOW+43_200_000L,LIVE,root.toString(),local)==null);
        require(AtlasLaunch.find(world,ID,NOW,LIVE,".","relative")==null);
        require(AtlasLaunch.find(world,"../"+ID,NOW,LIVE,root.toString(),null)==null);
        require(AtlasLaunch.find(world,ID,NOW,LIVE,null,null)==null);
        require(box.equals(AtlasLaunch.find(world,ID,NOW,LIVE,null,local)));
        Files.delete(box.resolveSibling("atlas-goods.tsv"));
        require(AtlasLaunch.check(ticket,world,ID,NOW,LIVE)==null);
        System.out.println("PASS isolated launcher handoff, "+checks+" checks");
    }
}
