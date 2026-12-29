using System;
using System.Drawing;
using System.Drawing.Drawing2D;
using System.Drawing.Imaging;
using System.IO;
using System.Linq;
using System.Runtime.InteropServices;
using System.Diagnostics;
using System.Windows.Forms;

namespace Suijing {
static class WindowApi {
    [DllImport("user32.dll")] static extern IntPtr SetThreadDpiAwarenessContext(IntPtr awareness);
    public static void PhysicalPixels(){
        // Capture rectangles and the DXGI desktop must use the same units after a live resolution change.
        try{SetThreadDpiAwarenessContext(new IntPtr(-4));}catch(EntryPointNotFoundException){}
    }
    [DllImport("user32.dll")] public static extern bool SetProcessDPIAware();
    [DllImport("user32.dll")] public static extern IntPtr GetForegroundWindow();
    [DllImport("user32.dll")] static extern uint GetWindowThreadProcessId(IntPtr win,out uint pid);
    [DllImport("user32.dll")] static extern bool GetClientRect(IntPtr w,out Rect rc);
    [DllImport("user32.dll")] static extern bool ClientToScreen(IntPtr w,ref Point p);
    [DllImport("user32.dll")] static extern bool IsIconic(IntPtr w);
    [DllImport("user32.dll")] public static extern IntPtr GetDC(IntPtr w);
    [DllImport("user32.dll")] public static extern int ReleaseDC(IntPtr w,IntPtr dc);
    [DllImport("gdi32.dll")] public static extern int SetStretchBltMode(IntPtr dc,int n);
    [DllImport("gdi32.dll")] public static extern bool StretchBlt(IntPtr dst,int x,int y,int w,int h,IntPtr src,int sx,int sy,int sw,int sh,uint rop);
    [DllImport("user32.dll")] public static extern bool RegisterHotKey(IntPtr wnd,int id,uint mods,uint key);
    [DllImport("user32.dll")] public static extern bool UnregisterHotKey(IntPtr wnd,int id);
    [DllImport("user32.dll")] public static extern uint SendInput(uint n, [In] Mouse[] input, int size);
    [DllImport("user32.dll",EntryPoint="SendInput")] static extern uint SendKey(uint n, [In] Key[] input, int size);
    [StructLayout(LayoutKind.Explicit,Size=40)] struct Key{
        [FieldOffset(0)] public uint type;
        [FieldOffset(10)] public ushort scan;
        [FieldOffset(12)] public uint flags;
    }
    public static bool KeyEvent(ushort code,bool down){
#if FAKE_INPUT
        if(down)Probe.Keys.Add(code);else Probe.Keys.Remove(code);return true;
#else
        Key k=new Key{type=1,scan=(ushort)(code&255),flags=8u|(code>255?1u:0u)|(down?0u:2u)};
        return SendKey(1,new Key[]{k},40)==1;
#endif
    }
    [StructLayout(LayoutKind.Explicit,Size=40)] public struct Mouse{
        [FieldOffset(0)] public uint type;
        [FieldOffset(8)] public int x;
        [FieldOffset(12)] public int y;
        [FieldOffset(16)] public uint data;
        [FieldOffset(20)] public uint flags;
        [FieldOffset(24)] public uint time;
        [FieldOffset(32)] public UIntPtr info;
    }
    [DllImport("user32.dll")] static extern short GetAsyncKeyState(int virtualKey);
    public static bool Held(){
#if FAKE_INPUT
        return Probe.Down;
#else
        return GetAsyncKeyState(2)<0;
#endif
    }
    struct Rect{public int x,y,r,b;}
    static volatile uint knownPid;
    static long checkedAt;
    public static uint ForegroundGameId(){
        Rectangle box;
        if(!Game(out box))return 0;
        uint pid;GetWindowThreadProcessId(GetForegroundWindow(),out pid);
        return pid==knownPid?pid:0;
    }
    public static bool Game(out Rectangle box){
#if FAKE_INPUT
        box=new Rectangle(0,0,1920,1080);return Probe.Active;
#else
        box=Rectangle.Empty;
        IntPtr win=GetForegroundWindow();
        if(win==IntPtr.Zero||IsIconic(win))return false;
        uint pid;GetWindowThreadProcessId(win,out pid);
        try{
            long now=Stopwatch.GetTimestamp();
            if(pid==0)return false;
            if(knownPid!=pid||now-System.Threading.Interlocked.Read(ref checkedAt)>Stopwatch.Frequency){
                using(var proc=Process.GetProcessById((int)pid)){
                    if(!proc.ProcessName.Equals("forzahorizon6",StringComparison.OrdinalIgnoreCase))return false;
                }
                knownPid=pid;System.Threading.Interlocked.Exchange(ref checkedAt,now);
            }
            Rect r;var pt=new Point();
            if(!GetClientRect(win,out r)||!ClientToScreen(win,ref pt)||r.r<200||r.b<150)return false;
            box=new Rectangle(pt.X,pt.Y,r.r,r.b);
            return win==GetForegroundWindow();
        }catch{return false;}
#endif
    }
    public static bool MouseEvent(uint flags,int dx,int dy){
#if FAKE_INPUT
        if(flags==8)Probe.Down=true;if(flags==16)Probe.Down=false;if(flags==1){Probe.Mx+=dx;Probe.My+=dy;}return true;
#else
        var m=new Mouse{flags=flags,x=dx,y=dy};
        return SendInput(1,new Mouse[]{m},Marshal.SizeOf(typeof(Mouse)))==1;
#endif
    }
}
class ControlState {
    bool right,waiting;
    long last=-999,hold;
    double rx,ry;
    // Fixed free-camera keys only. W S A D / PgUp PgDn / Z C / Q E / arrows.
    static readonly ushort[] scans={0x11,0x1f,0x1e,0x20,0x149,0x151,0x2c,0x2e,0x10,0x12,0x14b,0x14d,0x148,0x150};
    int held;
    long lastTick;
    public volatile float FrameAngle;
    double position,credit;
    public volatile bool Wide;
    public volatile int Epoch;
    long lastDrive;
    double seenYaw,seenPitch;
    bool twin;
    public void Feedback(double x,double y){seenYaw=x;seenPitch=y;}
    void Dual(Receiver host,float yaw,float pitch,long now){
        if(!twin){twin=true;Epoch++;seenYaw=seenPitch=0;lastDrive=now;return;}
        if(now-lastDrive<12)return;
        double dt=Math.Min(.03,(now-lastDrive)/1000.0);lastDrive=now;
        // Aim at the middle of a live safety margin, leaving small turns local.
        double ax=Wrap(yaw-seenYaw,360),ay=pitch-seenPitch;
        ax=Math.Sign(ax)*Math.Max(0,Math.Abs(ax)-8);
        ay=Math.Sign(ay)*Math.Max(0,Math.Abs(ay)-3.5);
        double gain=host.Gain*dt*1.45;
        rx+=Math.Max(-14,Math.Min(14,ax*gain));
        ry+=Math.Max(-14,Math.Min(14,ay*gain))*(host.Invert?-1:1);
        int a=(int)Math.Round(rx),b=(int)Math.Round(ry);
        rx-=a;ry-=b;
        if(a!=0||b!=0)WindowApi.MouseEvent(1,a,b);
    }
    static double Wrap(double x,double size){return x-size*Math.Floor(x/size+.5);}
    static double CabinAngle(double x){
        return Math.Sign(x)*Math.Min(45,Math.Max(0,(Math.Abs(x)-2.77)*1.68));
    }
    void Drive(Receiver h,float yaw,float pitch,long now,bool wide){
        if(!right||!WindowApi.Held()){
            right=WindowApi.MouseEvent(8,0,0);
            position=credit=0;FrameAngle=0;lastDrive=now;Wide=wide;Epoch++;
            if(!right)h.Detail="游戏未接收右键 · 请检查权限";
            return;
        }
        double k=h.Circle*.01;
        int period=(int)Math.Round(286*k);
        double err;
        if(wide)err=Wrap(yaw*period/360.0-position,period);
        else{
            // Inside the car the game saturates at 45 degrees, then hard cuts
            // outside. Use more of the local frustum before moving the mouse.
            double a=Math.Abs(yaw);
            double target=Math.Min(45.8,Math.Max(0,a-13)*.79);
            double ticks=target/1.68+2.77*Math.Min(1,target/6);
            err=Math.Sign(yaw)*Math.Min(38,k*ticks)-position;
        }
        if(now-lastDrive<8)return;
        double seconds=Math.Min(.055,(now-lastDrive)/1000.0);lastDrive=now;
        double desired=wide?position*360.0/period:CabinAngle(position/k);
        if(wide&&Math.Abs(desired)<57){
            double correction=Math.Sign(desired)*Math.Min(45,Math.Max(0,(Math.Abs(desired)/1.26-2.7)*1.67));
            double blend=Math.Min(1,Math.Max(0,(Math.Abs(desired)-50)/7));
            desired=correction*(1-blend)+desired*blend;
        }
        FrameAngle=(float)Wrap(FrameAngle+Wrap(desired-FrameAngle,360)*(1-Math.Exp(-seconds/.058)),360);
        credit=Math.Min(wide?2:1.75,credit+seconds*(wide?96:66)*k);
        // Use a Schmitt trigger around each physical mouse count. Rounding
        // before testing the residual used to let a tiny tremor toggle a count.
        double threshold=wide?.88:.92;
        if(Math.Abs(err)<threshold||credit<1)return;
        int dx=Math.Sign(err)*(wide&&credit>=2&&Math.Abs(err)>2?2:1);
        if(WindowApi.MouseEvent(1,dx,0)){
            credit-=Math.Abs(dx);
            position=wide?Wrap(position+dx,period):position+dx;
        }else h.Detail="游戏未接收视角输入";
    }
    public void SetKeys(int mask){
        for(int i=0;i<scans.Length;i++){
            int bit=1<<i;
            if(((mask^held)&bit)==0)continue;
            if(WindowApi.KeyEvent(scans[i],(mask&bit)!=0))held^=bit;
        }
    }
    static int Arrow(ref double debt,double duration,int index){
        if(Math.Abs(debt)<.65)return 0;
        int dir=debt>0?1:0;
        debt-=Math.Sign(debt)*Math.Min(Math.Abs(debt),duration*.065);
        return 1<<(index+dir);
    }
    public void Release(){
        if(twin){twin=false;Epoch++;seenYaw=seenPitch=0;}
        if(right){WindowApi.MouseEvent(16,0,0);right=false;}
        if(held!=0)SetKeys(0);
        rx=ry=0;position=credit=0;FrameAngle=0;
    }
    public void ResetMode(Receiver h,long now){
        Update(h,2,0,0,now);
        Wide=false;Epoch++;
    }
    public void Check(Receiver h,long now){
        if(right||held!=0||twin){Rectangle box;if(now-last>300||h.Closed||!WindowApi.Game(out box))Release();}
    }
    public void Update(Receiver h,byte flags,float x,float y,long now,int mask=0,int route=-1){
        int mode=route<0?h.Mode:route;
        last=now;
        if((flags&2)!=0){Release();h.Turn=0;h.Tilt=0;hold=now+220;waiting=true;return;}
        if((flags&1)==0||h.Closed){Release();return;}
        if(waiting&&now<hold)return;
        waiting=false;
        if(mode==2){h.Turn=x;h.Tilt=Math.Max(-48,Math.Min(48,y));return;}
        if(mode!=0&&mode!=1&&mode!=4&&mode!=6&&mode!=7)return;
        Rectangle box;
        if(!WindowApi.Game(out box)){Release();return;}
        if(mode==7){Dual(h,x,y,now);return;}
        y*=h.Invert?-1:1;
        if(mode==6){Drive(h,x,y,now,(mask&1)!=0);return;}
        if(mode==4){
            double duration=Math.Min(35,Math.Max(6,now-lastTick));lastTick=now;
            rx=Math.Max(-7,Math.Min(7,rx+x*h.Gain/10));
            ry=Math.Max(-7,Math.Min(7,ry+y*h.Gain/10));
            SetKeys(mask|Arrow(ref rx,duration,10)|Arrow(ref ry,duration,12));
            return;
        }
        if(mode==1)SetKeys(mask);
        if(mode==0&&(!right||!WindowApi.Held())){
            right=WindowApi.MouseEvent(8,0,0);
            if(!right){h.Detail="输入未生效 · 请以相同权限运行游戏与随镜";return;}
        }
        rx+=x*h.Gain;ry+=y*h.Gain;
        int mx=(int)Math.Round(rx),my=(int)Math.Round(ry);rx-=mx;ry-=my;
        if((mx!=0||my!=0)&&!WindowApi.MouseEvent(1,mx,my))h.Detail="视角输入未生效 · 请检查游戏权限";
    }
}
sealed class GamePixels:IDisposable{
    [StructLayout(LayoutKind.Sequential)]
    struct Header{
        public uint size;
        public int width,height;
        public ushort planes,depth;
        public uint compression,imageSize;
        public int xDpi,yDpi;
        public uint colors,important;
    }
    [DllImport("gdi32.dll")]static extern IntPtr CreateCompatibleDC(IntPtr dc);
    [DllImport("gdi32.dll")]static extern IntPtr CreateDIBSection(IntPtr dc,ref Header info,uint usage,out IntPtr bits,IntPtr section,uint offset);
    [DllImport("gdi32.dll")]static extern IntPtr SelectObject(IntPtr dc,IntPtr o);
    [DllImport("gdi32.dll")]static extern bool DeleteObject(IntPtr o);
    [DllImport("gdi32.dll")]static extern bool DeleteDC(IntPtr dc);
    [DllImport("gdi32.dll")]static extern bool BitBlt(IntPtr dest,int x,int y,int w,int h,IntPtr src,int sx,int sy,uint op);
    [DllImport("gdi32.dll")]static extern bool GdiFlush();
    IntPtr mem,buffer,original,bits;
    int sw,sh;
    int[] index,weight;
    bool Setup(IntPtr src,int width,int height,int w){
        if(mem!=IntPtr.Zero&&sw==width&&sh==height&&index!=null&&index.Length==w)return true;
        Dispose();
        if(width<2||height<2||width>8192||height>8192||((long)width*height)>36000000)return false;
        var info=new Header{size=40,width=width,height=-height,planes=1,depth=32};
        mem=CreateCompatibleDC(src);
        if(mem==IntPtr.Zero)return false;
        buffer=CreateDIBSection(mem,ref info,0,out bits,IntPtr.Zero,0);
        if(buffer==IntPtr.Zero||bits==IntPtr.Zero){Dispose();return false;}
        original=SelectObject(mem,buffer);
        if(original==IntPtr.Zero||original==new IntPtr(-1)){Dispose();return false;}
        sw=width;sh=height;index=new int[w];weight=new int[w];
        for(int i=0;i<w;i++){
            double srcx=Math.Max(0,Math.Min(sw-1.00001,(i+.5)*sw/w-.5));
            index[i]=(int)srcx;weight[i]=(int)((srcx-index[i])*256);
        }
        return true;
    }
    [System.Runtime.CompilerServices.MethodImpl(System.Runtime.CompilerServices.MethodImplOptions.AggressiveInlining)]
    static uint Blend(uint a,uint b,int frac){
        uint f=(uint)frac,g=256-f;
        return ((((a&0xff00ff)*g+(b&0xff00ff)*f)>>8)&0xff00ff)|
               ((((a&0x00ff00)*g+(b&0x00ff00)*f)>>8)&0x00ff00);
    }
    public unsafe bool Read(IntPtr src,Rectangle rect,Bitmap dst){
        int w=dst.Width,h=dst.Height;
        if(!Setup(src,rect.Width,rect.Height,w))return false;
        if(!BitBlt(mem,0,0,sw,sh,src,rect.X,rect.Y,0x00cc0020))return false;
        GdiFlush();
        var locked=dst.LockBits(new Rectangle(0,0,w,h),ImageLockMode.WriteOnly,PixelFormat.Format32bppRgb);
        try{
            var target=locked.Scan0;int stride=locked.Stride;
            if(stride<4*w)return false;
            System.Threading.Tasks.Parallel.For(0,4,i=>{
                for(int y=i*h/4;y<(i+1)*h/4;y++){
                    double sy=Math.Max(0,Math.Min(sh-1.00001,(y+.5)*sh/h-.5));
                    int row=(int)sy,fy=(int)((sy-row)*256);
                    uint* a=(uint*)bits+row*sw;
                    uint* b=a+sw;
                    uint* dest=(uint*)((byte*)target+stride*y);
                    for(int x=0;x<w;x++){
                        int off=index[x],fx=weight[x];
                        dest[x]=0xff000000|Blend(Blend(a[off],a[off+1],fx),Blend(b[off],b[off+1],fx),fy);
                    }
                }
            });
        }finally{dst.UnlockBits(locked);}
        return true;
    }
    public void Dispose(){
        if(mem!=IntPtr.Zero&&original!=IntPtr.Zero)SelectObject(mem,original);
        if(buffer!=IntPtr.Zero)DeleteObject(buffer);
        if(mem!=IntPtr.Zero)DeleteDC(mem);
        buffer=mem=original=bits=IntPtr.Zero;sw=sh=0;index=weight=null;
    }
}
// Compare successive live game images in evenly spaced angular coordinates.
// Only a small luminance strip stays in memory. Nothing from it is displayed.
sealed class YawMeter {
    const int N=481,Rows=19,Radius=60;
    const double Step=1.0/6;
    int[] points=new int[N*Rows],a=new int[N*Rows],b=new int[N*Rows];
    int[] cost=new int[Radius*2+1];
    int width,height,stride,epoch=-1;
    double value,lastTarget;
    bool valid;
    void Map(int w,int h,int s){
        double f=.5*h/Math.Tan(Math.PI*55/360);
        for(int i=0;i<N;i++){
            double t=(i-N/2)*Step*Math.PI/180;
            int x=(int)Math.Round(w*.5+Math.Tan(t)*f);
            for(int j=0;j<Rows;j++){
                int y=(int)Math.Round(h*.5+(j-9)*h*.031/Math.Cos(t));
                points[j*N+i]=Math.Max(0,Math.Min(h-2,y))*s+Math.Max(0,Math.Min(w-2,x))*4;
            }
        }
        valid=false;width=w;height=h;stride=s;
    }
    public unsafe double Measure(Bitmap frame,int id,double target){
        if(frame==null||frame.Width<frame.Height*1.64){valid=false;return target;}
        var d=frame.LockBits(new Rectangle(0,0,frame.Width,frame.Height),ImageLockMode.ReadOnly,PixelFormat.Format32bppRgb);
        try{
            if(d.Stride<frame.Width*4){valid=false;return target;}
            if(width!=frame.Width||height!=frame.Height||stride!=d.Stride)Map(frame.Width,frame.Height,d.Stride);
            byte* src=(byte*)d.Scan0;
            for(int i=0;i<points.Length;i++){
                byte* p=src+points[i];
                b[i]=(p[1]*2+p[0]+p[2]+p[stride+5]*2+p[stride+4]+p[stride+6])>>3;
            }
        }finally{frame.UnlockBits(d);}
        double predicted=target-lastTarget;lastTarget=target;
        if(!valid||id!=epoch||Math.Abs(predicted)>12){valid=true;epoch=id;value=target;}
        else{
            int best=Radius,min=int.MaxValue;
            for(int shift=-Radius;shift<=Radius;shift++){
                int sum=0;
                for(int y=0;y<Rows;y++){
                    int pad=y<4||y>13?110:Radius;
                    for(int x=pad+y*N;x<(y+1)*N-pad;x+=3){
                        int diff=a[x]-b[x-shift];
                        if(diff<0)diff=-diff;
                        sum+=diff>35?35:diff;
                    }
                }
                cost[shift+Radius]=sum;
                if(sum<min){min=sum;best=shift+Radius;}
            }
            double movement=(best-Radius)*Step;
            if(best>0&&best<2*Radius){
                double left=cost[best-1]-min,right=cost[best+1]-min;
                movement+=.5*Step*(left-right)/Math.Max(1,left+right);
            }
            double allowance=2.3+Math.Abs(predicted)*1.5;
            bool plausible=Math.Abs(movement-predicted)<=allowance&&min<30000;
            if(best!=Radius&&cost[Radius]-min<110)movement=0;
            // Once the simulated look has settled, passing traffic or an
            // animated HUD must not move the phone camera on its own.
            if(Math.Abs(predicted)<.004)movement=0;
            double estimate=value+(plausible?movement:predicted);
            double error=target-estimate;
            // Trust visible motion on each frame, but bound any drift from traffic.
            double weight=plausible?.055:.36;
            if(Math.Abs(error)>5)weight=.4;
            if(Math.Abs(predicted)<.004)weight=.04;
            value=estimate+error*weight;
        }
        var t=a;a=b;b=t;
        return value;
    }
}
sealed class FreeLook {
    const int W=320,H=180;
    int[] last=new int[W*H],current=new int[W*H];
    int epoch=-1;
    public double Yaw,Pitch;
    int Score(int x,int y,int spacing){
        int sum=0;
        for(int j=43;j<H-43;j+=spacing)
            for(int i=86;i<W-86;i+=spacing){
                int p=i+j*W;
                int error=Math.Abs(last[p]-current[p-x-y*W]);
                sum+=Math.Min(error,32);
            }
        return sum;
    }
    static double Sub(int a,int b,int c){
        return Math.Abs(a-c)<1?0:Math.Max(-.5,Math.Min(.5,(a-c)*.5/Math.Max(1,a+c-2*b)));
    }
    public unsafe void Sample(Bitmap frame,int id){
        int w=frame.Width,h=frame.Height;
        var d=frame.LockBits(new Rectangle(0,0,w,h),ImageLockMode.ReadOnly,PixelFormat.Format32bppRgb);
        try{
            for(int y=0;y<H;y++){
                byte *src=(byte*)d.Scan0+y*h/H*d.Stride;
                for(int x=0;x<W;x++){
                    byte *p=src+4*(x*w/W);current[y*W+x]=(p[0]+p[1]*2+p[2])>>2;
                }
            }
        }finally{frame.UnlockBits(d);}
        if(epoch!=id){Yaw=Pitch=0;epoch=id;}
        else{
            int ax=0,ay=0,min=Score(0,0,9);
            if(min>180){
                for(int y=-14;y<=14;y+=2)for(int x=-18;x<=18;x+=2){
                    int err=Score(x,y,9);
                    if(err<min){min=err;ax=x;ay=y;}
                }
                int u=ax,v=ay;min=Score(0,0,4);int baseCost=min;ax=ay=0;
                for(int y=v-2;y<=v+2;y++)for(int x=u-2;x<=u+2;x++){
                    int err=Score(x,y,4);if(err<min){min=err;ax=x;ay=y;}
                }
                if(min<13000&&(min<baseCost*.95||Math.Abs(ax)+Math.Abs(ay)==0)){
                    double dx=ax+Sub(Score(ax-1,ay,4),min,Score(ax+1,ay,4));
                    double dy=ay+Sub(Score(ax,ay-1,4),min,Score(ax,ay+1,4));
                    if(Math.Abs(dx)>.07)Yaw+=dx*.31;
                    if(Math.Abs(dy)>.07)Pitch=Math.Max(-85,Math.Min(85,Pitch+dy*.324));
                    if(Yaw>180)Yaw-=360;if(Yaw< -180)Yaw+=360;
                }
            }
        }
        var tmp=current;current=last;last=tmp;
    }
}
class Capture:IDisposable{
    readonly GamePixels pixels=new GamePixels();
    readonly int w,h;readonly double aspect;
    readonly Bitmap image;
    readonly Graphics draw;
    readonly MemoryStream mem=new MemoryStream(384*1024);
    readonly ImageCodecInfo codec;
    readonly EncoderParameters quality;
    public long NextPreview;
    public int Status;
    public byte[] Bytes{get{return mem.GetBuffer();}}
    public Capture(double ratio,int height){
        aspect=ratio;h=height;w=(int)Math.Round(height*ratio/2)*2;
        image=new Bitmap(w,h,PixelFormat.Format32bppRgb);
        draw=Graphics.FromImage(image);
        codec=ImageCodecInfo.GetImageEncoders().First(c=>c.MimeType=="image/jpeg");
        quality=new EncoderParameters(1);
        quality.Param[0]=new EncoderParameter(System.Drawing.Imaging.Encoder.Quality,84L);
    }
    public int Encode(){mem.SetLength(0);mem.Position=0;image.Save(mem,codec,quality);return checked((int)mem.Length);}
    public static Rectangle Crop(Rectangle r,double a,float zoom,float pan){
        int sh=Math.Max(1,(int)Math.Round(Math.Min(r.Height,r.Width/a)/zoom));
        int sw=Math.Min(r.Width,(int)Math.Round(sh*a));
        return new Rectangle(r.Left+(int)((r.Width-sw)*(1+pan)*.5),r.Top+(r.Height-sh)/2,sw,sh);
    }
    public Bitmap Get(Receiver host,float zoom,float pan){
        Status=0;
        if(host.Chart&&host.Direct){
            LensScene.Paint(draw,w,h,host.RenderFov,host.Turn,host.Tilt,host.Roll);return image;
        }
        if(host.Mode==2){Chart(host.Turn,host.Tilt,zoom);return image;}
        var rect=Rectangle.Empty;
        if(host.Mode==3)rect=Screen.PrimaryScreen.Bounds;
        else if(!WindowApi.Game(out rect)){Status=1;return null;}
        var crop=Crop(rect,aspect,zoom,pan);
        IntPtr src=WindowApi.GetDC(IntPtr.Zero),dst=IntPtr.Zero;
        if(src==IntPtr.Zero){Status=2;return null;}
        try{
            if(!pixels.Read(src,crop,image)){
                dst=draw.GetHdc();
                WindowApi.SetStretchBltMode(dst,3);
                if(!WindowApi.StretchBlt(dst,0,0,w,h,src,crop.X,crop.Y,crop.Width,crop.Height,0x00CC0020)){Status=2;return null;}
            }
        }finally{if(dst!=IntPtr.Zero)draw.ReleaseHdc(dst);WindowApi.ReleaseDC(IntPtr.Zero,src);}
        if(host.Mode!=3&&!WindowApi.Game(out rect)){Status=1;return null;}
        return image;
    }
    static float Delta(float a){return (a+900)%360-180;}
    void Chart(float yaw,float pitch,float zoom){
        draw.SmoothingMode=SmoothingMode.AntiAlias;
        float k=h/86f*zoom;
        float horizon=h*.5f-pitch*k;
        using(var bg=new LinearGradientBrush(new Rectangle(0,0,w,h),Color.FromArgb(29,67,105),Color.FromArgb(251,185,146),90f))draw.FillRectangle(bg,0,0,w,h);
        float sun=w/2+Delta(5-yaw)*k,sy=horizon-k*12;
        using(var b=new SolidBrush(Color.FromArgb(255,225,177)))draw.FillEllipse(b,sun-4*k,sy-4*k,8*k,8*k);
        for(int layer=0;layer<3;layer++){
            using(var brush=new SolidBrush(new[]{Color.FromArgb(110,124,151),Color.FromArgb(71,93,130),Color.FromArgb(36,62,89)}[layer])){
                var pts=new PointF[w/3+4];
                for(int i=0;i<pts.Length-2;i++){
                    double a=((3*i-w*.5)/k+yaw)*Math.PI/180;
                    pts[i]=new PointF(i*3,(float)(horizon-k*(9-3*layer+2*Math.Sin((11+3*layer)*a+layer)+1.6*Math.Cos(26*a+2*layer)+.45*Math.Sin(60*a))));
                }
                pts[pts.Length-2]=new PointF(w+6,horizon+5*k);pts[pts.Length-1]=new PointF(0,horizon+5*k);draw.FillPolygon(brush,pts);
            }
        }
        using(var b=new SolidBrush(Color.FromArgb(28,52,65)))draw.FillRectangle(b,0,horizon,w,h+Math.Abs(horizon));
        using(var pen=new Pen(Color.FromArgb(94,137,149),1.5f))
        using(var label=new Font("Segoe UI",Math.Max(12,k*1.6f),FontStyle.Bold,GraphicsUnit.Pixel))
        using(var fmt=new StringFormat{Alignment=StringAlignment.Center}){
            for(int i=0;i<360;i+=5){
                float x=w/2+Delta(i-yaw)*k;
                if(x<-100||x>w+100)continue;
                draw.DrawLine(pen,x,horizon,x+(x-w/2)*5,horizon+h);
                draw.DrawLine(Pens.White,x,horizon-1*k,x,horizon);
                if(i%15==0)draw.DrawString(i+"°",label,Brushes.White,x,horizon+1.3f*k,fmt);
            }
            for(int i=1;i<=26;i++)draw.DrawLine(pen,0,horizon+i*i*k/6,w,horizon+i*i*k/6);
            draw.DrawString("S U I J I N G    /    0 1",label,Brushes.White,w*.5f,h*.24f,fmt);
        }
        using(var p=new Pen(Color.FromArgb(196,244,114),3)){draw.DrawLine(p,w/2-13,h/2,w/2+13,h/2);draw.DrawLine(p,w/2,h/2-13,w/2,h/2+13);}
    }
    public void Dispose(){pixels.Dispose();draw.Dispose();image.Dispose();mem.Dispose();quality.Dispose();}
}
}
