package cn.suijing.lens;

final class LensGeometry {
    // Map four rays from a rotating phone camera into the fixed PC frustum.
    private final double[] view=new double[9];
    private boolean haveBase;
    private final double[] base=new double[9];
    double yaw,pitch,roll;
    double dx,dy;
    volatile boolean edge;
    volatile float zoom=1;
    volatile boolean live,free;
    volatile boolean wide;
    volatile int response;
    private double homePitch,homeRoll,rawAz,prevAz;
    private long lastSample;
    private boolean verticalStart;
    double driveYaw,drivePitch;
    private double showYaw,showPitch,showRoll;
    private long renderTime;
    private boolean rendering;
    synchronized void advance(long now){
        if(!rendering||now-renderTime>300000000L){
            showYaw=yaw;showPitch=pitch;showRoll=roll;rendering=true;
        }else{
            double dt=Math.min(.04,Math.max(0,(now-renderTime)*1e-9));
            double speed=1-Math.exp(-dt/(response==1?.022:response==2?.056:.038));
            showYaw=wrap(showYaw+wrap(yaw-showYaw)*speed);
            showPitch+=(pitch-showPitch)*speed;
            showRoll=wrap(showRoll+wrap(roll-showRoll)*speed);
        }
        renderTime=now;
    }
    static double wrap(double a){return Math.atan2(Math.sin(a),Math.cos(a));}
    synchronized float azimuth(){return (float)Math.toDegrees(wrap(yaw));}
    synchronized float elevation(){return (float)Math.toDegrees(pitch);}
    synchronized float bank(){return (float)Math.toDegrees(wrap(roll));}
    double sourceFov=55;
    double maxX,maxY,f,halfX,halfY;
    double ca,sa;
    synchronized void zero(){
        yaw=pitch=roll=dx=dy=driveYaw=drivePitch=0;haveBase=rendering=edge=false;lastSample=0;
    }
    synchronized void rebase(){
        haveBase=false;
    }
    synchronized void drag(double x,double y){
        double gain=response==1?1:response==2?.5:.74;x*=gain;y*=gain;
        yaw=dx=live&&wide?wrap(yaw+Math.toRadians(x)):Math.max(-1.35,Math.min(1.35,yaw+Math.toRadians(x)));
        double high=free?1.35:.65;
        pitch=dy=Math.max(-high,Math.min(high,pitch+Math.toRadians(y)));
    }
    synchronized void track(float[] r){
        if(live){sample(r,System.nanoTime());return;}
        if(!haveBase){
            for(int i=0;i<9;i++)base[i]=r[i];
            haveBase=true;
            dx=yaw;dy=pitch;
        }
        for(int i=0;i<3;i++)for(int j=0;j<3;j++)
            view[3*i+j]=base[i]*r[j]+base[3+i]*r[3+j]+base[6+i]*r[6+j];
        double p=Math.asin(Math.max(-1,Math.min(1,view[5])));
        if(Math.abs(p)<1.48){yaw=wrap(Math.atan2(-view[2],view[8])+dx);roll=Math.atan2(view[3],view[4]);}
        pitch=p+dy;
    }
    // Portrait back lens relative to gravity. Tilting the phone at calibration
    // should not turn a later horizontal sweep into a pitch or roll movement.
    synchronized void sample(float[] r,long now){
        double heading=Math.atan2(-r[2],-r[5]);
        double tilt=Math.asin(Math.max(-1,Math.min(1,r[8])));
        double bank=Math.atan2(r[6],r[7]);
        if(!haveBase||now-lastSample>500000000L||(verticalStart&&Math.abs(tilt)<.85)){
            haveBase=true;verticalStart=Math.abs(tilt)>1.15;
            prevAz=heading;homePitch=tilt;homeRoll=bank;
            dx=yaw;dy=pitch;rawAz=0;lastSample=now;return;
        }
        double dt=Math.max(.001,Math.min(.05,(now-lastSample)*1.e-9));lastSample=now;
        if(verticalStart)return;
        if(Math.abs(tilt)<1.43){
            rawAz+=wrap(heading-prevAz);
            if(!wide)rawAz=Math.max(-Math.PI,Math.min(Math.PI,rawAz));
            double z=wide?wrap(rawAz):rawAz;
            // Ease the first 45 degrees without sacrificing the far window or
            // creating a discontinuity when the phone turns through 180.
            double gain=response==1?1:response==2?.52:.74;
            double aim=z-(1-gain)*Math.sin(z)+dx;
            if(!wide){
                double start=Math.toRadians(59),span=Math.toRadians(19);
                if(Math.abs(aim)>start)aim=Math.copySign(start+span*Math.tanh((Math.abs(aim)-start)/span),aim);
            }
            double step=(wide?wrap(aim-yaw):aim-yaw)*(1-Math.exp(-dt/(response==1?.052:response==2?.127:.087)));
            double cap=dt*(response==1?2.8:response==2?1.22:1.95);
            yaw=wrap(yaw+Math.max(-cap,Math.min(cap,step)));
            roll=wrap(roll+wrap(bank-homeRoll-roll)*(1-Math.exp(-dt/.068)));
        }
        prevAz=heading;
        // Remap a comfortable tilt into available headroom at a *fixed* focal length.
        double up=tilt-homePitch;
        double verticalGain=response==1?1:response==2?.51:.75;
        double headroom=Math.toRadians(Math.max(4,sourceFov*.5-Math.toDegrees(Math.atan(Math.tan(Math.toRadians(17))/zoom))-.3));
        double target=free?Math.max(-1.39,Math.min(1.39,dy+up*verticalGain)):dy+Math.tanh(up*verticalGain/headroom)*headroom;
        pitch+=(target-pitch)*(1-Math.exp(-dt/(response==1?.052:response==2?.115:.082)));
    }
    synchronized boolean compute(int w,int h,int outW,int outH,int fov,float[] quad){
        sourceFov=Math.max(35,Math.min(100,fov));
        maxX=w*.5;maxY=h*.5;
        f=maxY/Math.tan(Math.toRadians(sourceFov*.5));
        // Leave space around the initial portrait crop so a tilt can reveal more of the dashboard.
        halfY=Math.tan(Math.toRadians(Math.min(live&&!free?34:36,sourceFov*.70)*.5))/Math.max(1,zoom);
        halfX=halfY*outW/outH;
        double bank=rendering?showRoll:roll;
        ca=Math.cos(bank);sa=Math.sin(bank);
        double aim=live?wrap((rendering?showYaw:yaw)-driveYaw):yaw;
        double elev=(rendering?showPitch:pitch)-drivePitch;
        double a=Math.max(-1.45,Math.min(1.45,aim)),b=Math.max(-1.35,Math.min(1.35,elev));
        boolean limited=false;
        if(!corners(a,0,quad)){
            limited=true;
            double lo=0,hi=1;
            for(int i=0;i<14;i++){double v=(lo+hi)*.5;if(corners(a*v,0,quad))lo=v;else hi=v;}
            a*=lo;
        }
        if(!corners(a,b,quad)){
            limited=true;
            double lo=0,hi=1;
            for(int i=0;i<14;i++){double v=(lo+hi)*.5;if(corners(a,b*v,quad))lo=v;else hi=v;}
            b*=lo;
        }
        edge=limited;
        return corners(a,b,quad);
    }
    boolean corners(double a,double b,float[] out){
        double cy=Math.cos(a),sy=Math.sin(a),cp=Math.cos(b),sp=Math.sin(b);
        for(int i=0;i<4;i++){
            double x=(i==0||i==3)?-halfX:halfX,y=i<2?-halfY:halfY;
            double u=ca*x+sa*y,v=-sa*x+ca*y;
            double z=cp-sp*v,den=cy*z-sy*u;
            if(den<.1)return false;
            double px=f*(cy*u+sy*z)/den,py=f*(cp*v+sp)/den;
            if(Math.abs(px)>maxX-1||Math.abs(py)>maxY-1)return false;
            out[i*2]=(float)(maxX+px);out[i*2+1]=(float)(maxY+py);
        }
        return true;
    }
}
