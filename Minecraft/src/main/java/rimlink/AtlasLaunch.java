package rimlink;

import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.function.BiPredicate;

/** Local handoff for a launcher opened independently by the player. A downloaded
 * save cannot choose a mailbox. Only the desktop helper writes this user-local ticket. */
final class AtlasLaunch {
    static final String ENV = System.getenv("RIMLINK_ATLAS");
    private static volatile Path attached;
    private static long nextAttempt;
    static boolean enabled(){return "1".equals(ENV)||attached!=null;}
    static Path mailbox(){return attached;}
    static void clear(){
        nextAttempt=0;
        if(attached!=null){attached=null;Goods.refresh();}
    }
    private static boolean validProcess(long pid,long birth){
        var proc=ProcessHandle.of(pid).filter(ProcessHandle::isAlive);
        if(proc.isEmpty())return false;
        var info=proc.get().info();
        return info.command().map(s->Path.of(s).getFileName().toString().equalsIgnoreCase("RimWorld.exe")).orElse(false)
            &&info.startInstant().map(t->Math.abs(t.toEpochMilli()-birth)<1000).orElse(false);
    }
    static Path check(Path ticket, Path world, String channel, long now, BiPredicate<Long,Long> running) {
        return check(ticket,world,channel,now,running,null);
    }
    private static Path check(Path ticket, Path world, String channel, long now,
                              BiPredicate<Long,Long> running, Path requiredBox) {
        try {
            if(channel==null||!channel.matches("rimlink-atlas-[0-9]{2}")||
                !world.endsWith(Path.of("RimLinkAtlas","saves",channel))||!world.isAbsolute())return null;
            if(!Files.isRegularFile(ticket,LinkOption.NOFOLLOW_LINKS)||Files.size(ticket)>8192)return null;
            var fields=new String(Protocol.read(ticket),StandardCharsets.UTF_8).lines().toList();
            if(fields.size()!=6||!fields.get(0).equals("ATLAS-JOIN-1"))return null;
            long issued=Long.parseLong(fields.get(1)),pid=Long.parseLong(fields.get(2)),birth=Long.parseLong(fields.get(3));
            if(issued<now-43_200_000L||issued>now+5_000L||pid<1||birth<1||birth>issued+1000)return null;
            Path expected=Path.of(fields.get(4)),box=Path.of(fields.get(5));
            if((requiredBox!=null&&!requiredBox.equals(box))||!world.equals(expected)||!box.isAbsolute()||!box.normalize().equals(box)
                ||!box.endsWith(Path.of("SharedWorld","Integration","mailbox"))
                ||box.toString().startsWith("\\\\")||world.toString().startsWith("\\\\"))return null;
            if(!running.test(pid,birth))return null;
            if(!Files.isDirectory(box.resolve("channels").resolve(channel),LinkOption.NOFOLLOW_LINKS)
                ||!Files.isRegularFile(box.resolveSibling("atlas-goods.tsv"),LinkOption.NOFOLLOW_LINKS))return null;
            return box;
        }catch(Exception invalid){return null;}
    }
    // The packaged helper may write to its project but lack write access to AppData.
    // This path mirrors Pair.Local. Never discover a project from a save or a modpack.
    static Path project(String user) {
        if(user==null||user.isBlank())return null;
        try{
            Path profile=Path.of(user);
            if(!profile.isAbsolute()||user.startsWith("\\\\")||!profile.normalize().equals(profile))return null;
            return profile.resolve(Path.of("Documents","deepseek-harness","default-workspace",
                "minecraft-rimworld","SharedWorld","Integration"));
        }catch(InvalidPathException invalid){return null;}
    }
    static Path find(Path world,String channel,long now,BiPredicate<Long,Long> running,String user,String local) {
        if(channel==null||!channel.matches("rimlink-atlas-[0-9]{2}"))return null;
        Path dir=project(user);
        if(dir!=null){
            Path ticket=dir.resolve("RimLinkAtlas").resolve(channel+".join");
            Path found=check(ticket,world,channel,now,running,dir.resolve("mailbox"));
            if(found!=null)return found;
        }
        if(local==null||local.isBlank())return null;
        try {
            Path ticket=Path.of(local,"RimLinkAtlas",channel+".join");
            return ticket.isAbsolute()?check(ticket,world,channel,now,running):null;
        }catch(InvalidPathException invalid){return null;}
    }
    static boolean tryAttach(Path world, String channel) {
        if(attached!=null||ENV!=null||System.getenv("MINECRAFT_RIMLINK_DIR")!=null)return false;
        long now=System.currentTimeMillis();
        if(now<nextAttempt)return false;
        nextAttempt=now+2000;
        Path box=find(world,channel,now,AtlasLaunch::validProcess,
            System.getenv("USERPROFILE"),System.getenv("LOCALAPPDATA"));
        if(box==null)return false;
        attached=box;
        Goods.refresh();
        System.out.println("[Atlas] Paired through the local launcher for "+channel);
        return true;
    }
}
