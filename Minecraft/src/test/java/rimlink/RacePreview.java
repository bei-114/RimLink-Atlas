package rimlink;

import java.awt.*;
import java.awt.image.BufferedImage;
import javax.imageio.ImageIO;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Offline proof sheet using the exact geometry emitted by the Forge renderer. */
public class RacePreview {
    record Quad(float x,float y,float w,float h,float z,int color){}
    static void title(Graphics2D g,String text,int x,int y,int size,int ink,boolean center){
        g.setColor(new Color(ink));
        g.setFont(new Font("Microsoft YaHei",Font.BOLD,size));
        g.drawString(text,center?x-g.getFontMetrics().stringWidth(text)/2:x,y);
    }
    public static void main(String[] args)throws Exception {
        var profiles=RaceProfiles.load(Path.of(args[0]));
        var out=new BufferedImage(1168,680,BufferedImage.TYPE_INT_RGB);
        var g=out.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setColor(new Color(0xf4f1e8));g.fillRect(0,0,1168,680);
        title(g,"RimLink Atlas    /    种族外观预览",34,57,30,0x142b32,false);
        title(g,"RC2     ·     离线渲染     /     示例配色",815,54,18,0x357568,false);
        String[] races={"Ratkin","Rabbie","Anty","Milira_Race","Dragonian_Race","Wolfein_Race","Paniel_Race","Human"};
        String[] titles={"鼠族","月兔","蚁族","米莉拉","龙人","沃芬","机械人形","自建异种"};
        int[] coats={0x277f84,0xab4b36,0x718449,0x526da5,0x984030,0x3e765c,0x5e6985,0x915497};
        int[] hair={0x80533c,0xe8e6e1,0x382e31,0xd5ad5d,0x3a785c,0x858996,0xc0cddd,0x4e324a};
        for(int i=0;i<8;i++){
            int x=32+(i%4)*280,y=86+(i/4)*270;
            g.setColor(new Color(i%2==0?0xdce6de:0xe2e3da));g.fillRoundRect(x,y,264,254,18,18);
            var look=profiles.resolve(races[i],"colonist",i==7?new RaceProfiles.Extra(true,"Baseliner","Custom",List.of("Ears_Cat","Tail_Furry","Headbone_CenterHorn")):null);
            List<Quad> pixels=new ArrayList<>();
            RaceGeometry.figure((px,py,w,h,z,c)->pixels.add(new Quad(px,py,w,h,z,c)),look,i,hair[i],0xf4bc90,coats[i],false,0,0);
            pixels.sort(Comparator.comparingDouble(Quad::z));
            float scale=6*look.scale();
            g.setColor(new Color(0xbecfc5));g.fillOval(x+84,y+172,96,13);
            for(Quad p:pixels){
                g.setColor(new Color(p.color));
                int u=Math.round(p.x*scale),v=Math.round((p.y+p.h)*scale);
                g.fillRect(x+132+u,y+179-v,Math.round((p.x+p.w)*scale)-u,v-Math.round(p.y*scale));
            }
            title(g,titles[i],x+132,y+211,19,0x183037,true);
            title(g,i==7?"Biotech · 自选基因":races[i],x+132,y+235,14,0x496660,true);
        }
        title(g,"示例使用 MC 客户端的同一套像素绘制代码。游戏里的发色、肤色和衣着跟随实际角色。",34,656,16,0x415f61,false);
        g.dispose();
        ImageIO.write(out,"png",Path.of(args[1]).toFile());
    }
}