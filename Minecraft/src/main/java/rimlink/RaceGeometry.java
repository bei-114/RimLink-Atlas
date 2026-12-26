package rimlink;

/** Original procedural details in body-local pixel coordinates. */
final class RaceGeometry {
    interface Paint {void fill(float x,float y,float w,float h,float z,int color);}
    private static int shade(int c) {return (c&0xfefefe)>>1;}
    static void figure(Paint v, RaceProfiles.Look look, int id, int hair, int skin, int cloth, boolean armed, float step, int side) {
        int ink=0x161e2a;
        if(!look.person()) {
            v.fill(-6,2,12,7,0,ink);v.fill(-5,3,10,5,.1f,cloth);
            v.fill(-5,0,3,4,.2f,ink);v.fill(2,0,3,4,.2f,ink);
            v.fill(-3,5,7,6,.3f,skin);v.fill(-3,9,2,4,.4f,hair);
            v.fill(2,9,2,4,.4f,hair);v.fill(-2,7,1,2,.5f,ink);
            v.fill(2,7,1,2,.5f,ink);v.fill(-1,5,3,1,.5f,ink);
            return;
        }
        v.fill(-4,step,3,6,0,ink);v.fill(1,-step,3,6,0,ink);
        v.fill(-5,3,10,11,.1f,ink);v.fill(-6,6,12,6,.12f,ink);
        v.fill(-4,4,8,9,.2f,shade(cloth));v.fill(-3,5,6,8,.3f,cloth);
        v.fill(-5,7+step,2,4,.35f,cloth);v.fill(3,7-step,2,4,.35f,cloth);
        v.fill(-5,5+step,2,2,.4f,skin);v.fill(3,5-step,2,2,.4f,skin);
        v.fill(-3,7,6,1,.45f,ink);v.fill(-1,7,2,1,.5f,0xf4c16f);
        v.fill(-5,12,10,9,.5f,ink);v.fill(-6,14,12,5,.55f,ink);
        v.fill(-4,13,8,7,.6f,side==2?hair:skin);
        v.fill(-5,17,10,3,.65f,hair);v.fill(-4,20,8,1,.7f,hair);
        v.fill(-5,15,2,4,.72f,hair);v.fill(3,15,2,3,.72f,hair);
        if(id%2==0)v.fill(-3,16,2,2,.73f,hair);
        if(side!=2) {
            int d=side==1?2:side==3?-2:0;
            if(d<=0)v.fill(-2+d,14,1,2,.8f,ink);
            if(d>=0)v.fill(1+d,14,1,2,.8f,ink);
            v.fill(-1+d,13,2,1,.8f,shade(skin));
        } else v.fill(-4,13,8,3,.8f,shade(hair));
        draw(v,look,hair,side,step);
        if(armed) {
            v.fill(4,6-step,2,10,1,ink);
            v.fill(4,10-step,1,5,1.1f,0xb4c7cc);
            v.fill(3,8-step,4,1,1.2f,0xeaad50);
        }
    }

    static void draw(Paint v,RaceProfiles.Look a,int hair,int side,float step) {
        if(!a.person()||a.details().isEmpty())return;
        final int ink=0x161e2a,pink=0xe89697,ivory=0xffebbc,gold=0xffc451;
        int shadow=(hair&0xfefefe)>>1;
        boolean left=side==1;
        float root=left?-6:4;
        if(a.has("tail")){
            v.fill(root,5,2,2,-.3f,ink);
            v.fill(left?-9:5,4,4,1.4f,-.24f,pink);
            v.fill(left?-10:9,4,1.3f,3+step,-.24f,pink);
            v.fill(left?-10:8,6+step,2,1.3f,-.24f,pink);
        } else if(a.has("plume")){
            v.fill(left?-11:5,5+step,6,6,-.3f,ink);
            v.fill(left?-10:5,6+step,5,4,-.25f,hair);
            v.fill(left?-9:5,6+step,3,2,-.20f,shadow);
            v.fill(left?-11:8,10+step,3,2,-.2f,ivory);
        } else if(a.has("tuft")){
            v.fill(left?-7:4,4,3,4,-.25f,ink);
            v.fill(left?-6.5f:4.5f,5,2,2,-.2f,ivory);
        }
        for(int sign=-1;sign<=1;sign+=2){
            boolean l=sign<0;
            if(a.has("wings")){
                for(int i=0;i<3;i++) {
                    float x=l?-13+i*2:5+i*.4f;
                    v.fill(x,11-i*3+step*.5f,8-2*i,3.6f,-.5f,0x607c9a);
                    v.fill(x+.5f,12-i*3+step*.5f,7-2*i,2,-.45f,0xe3f7ff);
                }
            }
            if(a.has("round")){
                v.fill(l?-8:3,19,5,4,-.25f,ink);
                v.fill(l?-7:4,18,3,6,-.24f,ink);
                v.fill(l?-7:4,19,3,4,-.2f,hair);
                v.fill(l?-6.5f:4.5f,20,2,2,-.15f,pink);
            }else if(a.has("long")){
                v.fill(l?-5:2,19,3,9,-.25f,ink);
                v.fill(l?-5:2,27,3,1,-.2f,hair);
                v.fill(l?-4:3,20,1,7,-.1f,pink);
            }else if(a.has("point")){
                for(int i=0;i<4;i++){
                    v.fill(l?-6:2+i,19+i,4-i,1.2f,-.3f,ink);
                    if(i<3)v.fill(l?-5.5f:2.5f+i,19+i,3-i,1,-.2f,i==0?pink:hair);
                }
            }else if(a.has("floppy")){
                v.fill(l?-7:4,14,3,5,.82f,ink);
                v.fill(l?-6.5f:4.5f,15,2,3,.83f,pink);
            }
            if(a.has("feelers")){
                v.fill(l?-4:3,20,1,4,-.2f,ink);
                v.fill(l?-6:3,23,3,1,-.21f,ink);
                v.fill(l?-7:5,23,2,2,-.1f,gold);
            }
            if(a.has("horns")){
                v.fill(l?-6:3,18,3,4,.84f,ink);
                v.fill(l?-6:4,19,2,4,.85f,ivory);
                v.fill(l?-6:5,23,1,2,.86f,gold);
            }
            if(a.has("plates")){
                v.fill(l?-7:4,9,3,4,.83f,0x3c5066);
                v.fill(l?-7:4,11,3,1,.84f,0x9ed8d8);
                v.fill(l?-7:5,15,2,4,.87f,0x405e74);
                v.fill(l?-7:5,16,2,1,.88f,0x7ce7e1);
            }
            if(a.has("fur")){
                v.fill(l?-6:3,12,3,3,.81f,hair);
                v.fill(l?-5:3,11,2,2,.82f,shadow);
            }
        }
        if(a.has("horn")){
            v.fill(-1.5f,19,3,4,.85f,ink);
            v.fill(-1,20,2,4,.86f,ivory);
            v.fill(-.5f,24,1,1,.87f,gold);
        }
        if(a.has("halo")){
            v.fill(-5,23,10,.8f,-.1f,gold);v.fill(-5,25,10,.8f,-.1f,ivory);
            v.fill(-6,23.6f,1,1.5f,-.1f,gold);v.fill(5,23.6f,1,1.5f,-.1f,gold);
        }
        if(side!=2 && a.has("snout")){
            float x=side==1?2:side==3?-2:0;
            v.fill(x-2,12.3f,4,2,.9f,pink);
            v.fill(x-1.5f,13,.7f,.7f,.95f,ink);v.fill(x+.8f,13,.7f,.7f,.95f,ink);
        }
    }
}