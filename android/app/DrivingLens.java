package cn.suijing.lens;

// This channel only carries physical lens requests. It does not own a texture or viewport.
final class DrivingLens {
    private volatile float target=55f;
    private int base=55;
    private volatile int profile=5;
    volatile int confirmed;
    volatile int state;
    int profile(){return profile;}
    static String seat(int value){return (value&7)==1?"副驾":(value&7)==2?"车窗":"驾驶位";}
    synchronized void configure(int value){
        int seat=value&7;
        if((seat!=5&&seat!=1&&seat!=2)||value<0||(value>>6)>2||((value>>4)&3)>2)return;
        if(profile!=value){profile=value;serial++;}
    }
    volatile float echo;
    volatile int serial;
    void start(int degrees) {
        base=Math.max(50,Math.min(100,degrees)); target=base;
        echo=0; state=0; confirmed=0;serial++;
    }
    boolean ready(){return state==2;}
    float target(){return target;}
    synchronized void reset(){target=base;}
    private double focal(float degrees){return 1.0/Math.tan(Math.toRadians(degrees*.5));}
    synchronized void slide(float dy, int height) {
        if(!ready()||height<1||Float.isNaN(dy)||Float.isInfinite(dy))return;
        // Equal finger travel gives the same fractional change of focal length.
        multiply(Math.exp(-dy*2.65/height));
    }
    synchronized void multiply(double factor) {
        if(!ready()||factor<=0||Double.isNaN(factor)||Double.isInfinite(factor))return;
        double scale=focal(target)/focal(base)*factor;
        scale=Math.max(.5,Math.min(8,scale));
        target=(float)Math.max(10,Math.min(120,Math.toDegrees(2*Math.atan(1/(focal(base)*scale)))));
    }
    synchronized void feedback(int packet) {
        int next=(packet>>>24)&255, value=packet&65535;
        if(next>16||(next==2&&(value<1000||value>12000)))next=4;
        int applied=next==2?(packet>>>16)&255:0;
        if(state!=next||confirmed!=applied)serial++;
        confirmed=applied;
        if(next!=2&&next!=1)target=base;
        echo=next==2?value*.01f:0;
        state=next;
    }
    String label(){
        switch(state) {
            case 1:return "镜头连接中";
            case 2:return "镜头已连接";
            case 3:return "镜头占用";
            case 4:return "镜头未就绪";
            case 5:return "已放开镜头";
            case 6:return "请重连";
            case 7:return "释放中";
            case 8:return "仅取景";
            case 9:return "飞行中";
            case 10:return "已暂停";
            case 11:return "释放超时";
            case 12:return "已连接";
            case 13:return "校准中";
            case 14:return "切换车外中";
            case 15:return "未到车外";
            case 16:return "请退原生";
            default:return "等待镜头";
        }
    }
    // Fixed 9:16 composition, using the entire height of the 16:9 stream.
    // It stays identical before, during and after a lens gesture.
    static void frame(int width,int height,float[] out){
        float half=Math.min(.5f, .5f*height/width*9f/16f);
        out[0]=out[6]=.5f-half; out[2]=out[4]=.5f+half;
        out[1]=out[3]=0; out[5]=out[7]=1;
    }
}
