using System;
using System.Drawing;

namespace Suijing {
// The native drone has no coupling to the car camera. Only process movement
// explicitly enabled on the phone after the old controller has shut down.
sealed class Drone : IDisposable {
    // W S A D, Page Up, Page Down, Space, Left Right Up Down, Z C
    static readonly ushort[] scan={0x11,0x1f,0x1e,0x20,0x149,0x151,0x39,0x14b,0x14d,0x148,0x150,0x2c,0x2e};
    int held;
    bool have,arrows;
    double x,y,dx,dy;
    long last,untilX,untilY;
    int keyX,keyY;
    static double Limit(double q,double mx){return Math.Max(-mx,Math.Min(mx,q));}
    static int Opposites(int state){
        for(int i=0;i<6;i+=2)if((state&(3<<i))==(3<<i))state&=~(3<<i);
        return state;
    }
    void Keys(int next){
        for(int i=0;i<scan.Length;i++){
            int bit=1<<i;
            if(((held^next)&bit)!=0&&WindowApi.KeyEvent(scan[i],(next&bit)!=0))held^=bit;
        }
    }
    public void Release(){
        Keys(0);have=false;dx=dy=0;keyX=keyY=0;untilX=untilY=0;
    }
    public void Dispose(){Release();}
    // A short pulse survives one game frame. No unbounded motion queue.
    static int Pulse(ref double delta,ref long until,ref int key,int offset,long now){
        if(now<until)return key;
        if(Math.Abs(delta)<.86){key=0;return 0;}
        int sign=Math.Sign(delta);
        int time=(int)Math.Max(20,Math.Min(42,Math.Abs(delta)*10));
        key=1<<(offset+(sign>0?1:0));until=now+time;
        delta-=sign*Math.Min(Math.Abs(delta),time*.09);
        return key;
    }
    public void Update(double yaw,double pitch,int buttons,bool keyboard,bool inverse,double gain,long now,bool reset){
        Rectangle rect;
        if(!WindowApi.Game(out rect)){Release();return;}
        if(reset||!have||now-last>130||keyboard!=arrows){
            Release();arrows=keyboard;have=true;x=yaw;y=pitch;last=now;
            return;
        }
        double ax=yaw-x,ay=pitch-y;
        if(ax>180)ax-=360;if(ax< -180)ax+=360;
        x=yaw;y=pitch;last=now;
        if(Math.Abs(ax)>32||Math.Abs(ay)>32){Release();return;}
        ay*=inverse?-1:1;
        int mask=Opposites(buttons&127);
        if((buttons&384)==128)mask|=1<<11;
        if((buttons&384)==256)mask|=1<<12;
        if(arrows){
            dx=Limit(dx+ax*gain,7);dy=Limit(dy+ay*gain,7);
            mask|=Pulse(ref dx,ref untilX,ref keyX,7,now)|Pulse(ref dy,ref untilY,ref keyY,9,now);
        }else{
            dx=Limit(dx+ax*gain*6,25);dy=Limit(dy+ay*gain*6,25);
            int a=(int)Math.Round(dx),b=(int)Math.Round(dy);
            dx-=a;dy-=b;
            if(a!=0||b!=0)WindowApi.MouseEvent(1,a,b);
        }
        Keys(mask);
    }
}
}
