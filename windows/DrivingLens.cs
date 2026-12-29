using System;
using System.Diagnostics;
using System.Drawing;
using System.Globalization;
using System.Threading;

namespace Suijing {
// The cockpit controller and native drone controller run serially on one worker.
sealed class DrivingLens : IDisposable {
    readonly Receiver owner;
    CameraService service;
    readonly Stopwatch clock=Stopwatch.StartNew();
    readonly object gate=new object();
    readonly Thread worker;
    volatile bool quit;
    volatile int route=12,generation;
    int engineToken;
    readonly ControlState state;
    bool flying,arrows,flip,resetFlight;
    int buttons,stickX,stickForward,flightSpeed,homeSerial;
    bool stoppedCleanly=true;
    int profile=5,firstGood;
    long video=-1000,ackAt=-1000;
    int feedback;
    long rx=-1000;
    bool enabled;
    double yaw,pitch,bank,requested;
    public DrivingLens(Receiver h,ControlState control){
        if(h.Mode!=9&&(h.Mode!=10||!h.Integrated))throw new InvalidOperationException("请先完成手机配对");
        owner=h;state=control;requested=h.Fov;
        worker=new Thread(Loop){IsBackground=true,Name="Suijing · lens"};worker.Start();
    }
    public int Report { get{return Thread.VolatileRead(ref feedback);} }
    public void Read(byte[] message){
        if(message.Length!=32||message[23]!=owner.Mode)throw new System.IO.InvalidDataException("mode");
        lock(gate){
            int next=owner.Mode==9?9:message[21];
            if(owner.Mode!=9&&!MobileRoutes.Valid(next))throw new System.IO.InvalidDataException("route");
            bool optical=MobileRoutes.Engine(next);
            if(optical&&(!owner.Integrated||message[28]!=0xa6))next=12;
            profile=optical?LensProfile.Checked(message[24]):5;
            int flags=message[27];
            bool on=next==10&&(flags&1)!=0;
            if(next!=route||on!=flying||(message[0]&2)!=0)resetFlight=true;
            if(next!=route){
                if(MobileRoutes.Engine(next)!=MobileRoutes.Engine(route))generation++;
                Status(7,"正在切换镜头",0);
                route=next;owner.DroneView=next==10;
            }
            flying=on;arrows=(flags&2)!=0;flip=(flags&4)!=0;
            buttons=(message[25]<<8)|message[26];
            stickX=next==11?(int)unchecked((sbyte)message[29]):0;
            stickForward=next==11?(int)unchecked((sbyte)message[30]):0;
            flightSpeed=next==11&&message[31]<=2?message[31]:0;
            if(next==11&&(message[0]&2)!=0){homeSerial++;stickX=stickForward=0;}
            rx=clock.ElapsedMilliseconds;enabled=next!=10&&next!=12&&(message[0]&1)!=0;
            yaw=Wire.F(message,5,-180,180);
            pitch=Wire.F(message,9,-80,80);
            bank=Wire.F(message,17,-90,90);
            requested=Wire.F(message,13,10,120);
            if((message[0]&2)!=0){yaw=pitch=bank=0;requested=owner.Fov;buttons=0;}
        }
    }
    public void FrameSent(int id,bool ok){
        lock(gate){
            if(ok){
                if(firstGood==0)firstGood=id;
                video=clock.ElapsedMilliseconds;
            }else{firstGood=0;video=ackAt=-1000;}
        }
    }
    public void FrameAck(int id){
        lock(gate){if(firstGood!=0&&id>=firstGood)ackAt=clock.ElapsedMilliseconds;}
    }
    static double Radians(double deg){return deg*Math.PI/180;}
    public static double Factor(double basis,double fov){
        return Math.Max(.5,Math.Min(8,Math.Tan(Radians(basis*.5))/Math.Tan(Radians(fov*.5))));
    }
    public static double Angle(double basis,double factor){
        return Math.Max(10,Math.Min(120,360/Math.PI*Math.Atan(Math.Tan(Radians(basis*.5))/factor)));
    }
    // Exponential relaxation in log focal length, independent of the sender frame rate.
    public static double Ease(double current,double goal,double seconds){
        double dt=Math.Max(0,Math.Min(.045,seconds));
        double delta=Math.Log(goal/current);
        if(Math.Abs(delta)<.00025)return goal;
        double change=delta*(1-Math.Exp(-dt/.079));
        return current*Math.Exp(Math.Max(-dt*2.9,Math.Min(change,dt*2.9)));
    }
    void Status(int code,string note,double echo,int config=0){
        int angle=code==2?(int)Math.Round(Angle(owner.Fov,echo)*100):0;
        Interlocked.Exchange(ref feedback,(code<<24)|(config<<16)|angle);
        owner.CameraNote=note;
        owner.CameraEcho=angle;
        owner.RenderFov=angle>0?angle*.01f:owner.Fov;
    }
    bool CanSend(out bool paused){
        lock(gate){
            paused=!enabled;
            long now=clock.ElapsedMilliseconds;
            if(quit||owner.Closed||Leaving||paused||now-rx>300||now-video>500||now-ackAt>500)return false;
        }
        Rectangle r;return WindowApi.Game(out r);
    }
    void TestScene(){
        double prev=0,scale=1;
        while(!quit&&!owner.Closed){
            bool live;
            double now=clock.Elapsed.TotalSeconds;
            lock(gate){
                live=enabled&&clock.ElapsedMilliseconds-rx<300;
                owner.Turn=(float)yaw;owner.Tilt=(float)pitch;owner.Roll=(float)bank;
                scale=live?Ease(scale,Factor(owner.Fov,requested),now-prev):1;
            }
            Status(live?2:5,live?"FOV 试拍 · 本机渲染":"已放开镜头",scale);
            prev=now;
            Thread.Sleep(8);
        }
    }
    void Loop(){
        if(owner.Mode==9){TestScene();return;}
        while(!quit&&!owner.Closed){
            if(!stoppedCleanly){
                owner.Route=12;
                Status(11,"镜头端退出超时，请停止连接并重启游戏",0);
                return;
            }
            if(!MobileRoutes.Engine(route)){NativeFlight();continue;}
            if(!owner.Integrated)return;
            int token=generation;
            engineToken=token;
            owner.Route=route;
            Cabin();
            // On failure wait for an explicit switch or retry. Never silently
            // re-open a failed third-party service.
            while(!quit&&!owner.Closed&&MobileRoutes.Engine(route)&&token==generation)Thread.Sleep(25);
        }
    }
    bool Leaving {get{return !MobileRoutes.Engine(route)||engineToken!=generation;}}
    void NativeFlight(){
        int active=-1;
        bool requireIdle=true,have=false;
        double lastX=0,lastY=0;
        var menu=new MenuKeys();
        using(var flight=new Drone()){
            try{
                while(!MobileRoutes.Engine(route)&&!quit&&!owner.Closed){
                    lock(gate){
                        if(MobileRoutes.Engine(route)||quit||owner.Closed)break;
                        int m=route;
                        bool changed=m!=active;
                        if(changed){
                            flight.Release();menu.Set(0);
                            lock(state)state.ResetMode(owner,clock.ElapsedMilliseconds);
                            active=m;have=false;requireIdle=true;
                            owner.Panorama=m==13;owner.Route=m;
                        }
                        long now=clock.ElapsedMilliseconds;
                        Rectangle box;
                        bool fresh=now-rx<220&&now-video<400&&now-ackAt<400&&WindowApi.Game(out box);
                        bool live=m==10?flying:enabled;
                        if(!live||!fresh||m==12||(m==10&&requireIdle)){
                            flight.Release();menu.Set(0);have=false;
                            lock(state)state.Release();
                            if(!live)requireIdle=false;
                            else if(!fresh)requireIdle=true;
                            if(m==10)Status(live?10:8,live?"飞行已暂停，请重新接管":"原生无人机 · 仅取景",0);
                            else Status(5,m==12?"仅取景 · HorizonLens 已关闭":MobileRoutes.Name(m)+" · 等待",0);
                        }else if(m==10){
                            flight.Update(yaw,pitch,buttons,arrows,flip^owner.Invert,owner.Gain/10.0,now,resetFlight);
                            Status(9,arrows?"原生无人机 · 方向键":"原生无人机 · 鼠标",0);
                        }else if(m==14){
                            menu.Set(buttons);
                            Status(12,"游戏菜单 · 等待手机按键",0);
                        }else{
                            double ax=yaw-lastX,ay=pitch-lastY;
                            if(ax>180)ax-=360;if(ax< -180)ax+=360;
                            if(!have||resetFlight||Math.Abs(ax)>30||Math.Abs(ay)>30)ax=ay=0;
                            lastX=yaw;lastY=pitch;have=true;
                            int use=m==13?6:m;
                            lock(state){
                                if(resetFlight)state.ResetMode(owner,now);
                                if(use!=5)state.Update(owner,1,(float)(use<5?ax:yaw),(float)(use<5?ay:pitch),now,
                                    use==6?(m==13?1:0):use==0?0:buttons&1023,use);
                            }
                            Status(12,MobileRoutes.Name(m),0);
                        }
                        resetFlight=false;
                    }
                    Thread.Sleep(8);
                }
            }finally{
                menu.Set(0);lock(state)state.Release();
            }
        }
    }
    void Cabin(){
        bool paused,activated=false;
        EngineHost engine=null;
        try{
            while(!quit&&!owner.Closed&&!Leaving){
                if(!CanSend(out paused)){
                    Status(paused?5:0,paused?"镜头已释放":"等待前台画面",0);
                    Thread.Sleep(40);continue;
                }
                if(!activated){
                    if(engine==null){
                        Status(1,"正在准备镜头服务",0);
                        engine=new EngineHost(()=>quit||owner.Closed||Leaving);
                        service=engine.Open();
                    }
                    // Re-check the phone, acknowledged video and active window after startup.
                    if(!CanSend(out paused))continue;
                    Status(1,"正在连接游戏镜头",0);
                    engine.Activate();
                    activated=true;
                    if(!CanSend(out paused))continue;
                }
                try{
                    Link();
                }catch(CameraException ex){
                    Status(ex.Code,ex.Message,0);
                    break;
                }catch(Exception ex){
                    owner.Log("lens connection "+ex.GetType().Name);
                    Status(4,"镜头服务中断，请重连",0);
                    break;
                }
                if(!quit&&!owner.Closed)Thread.Sleep(80);
            }
        }catch(OperationCanceledException){}
        catch(CameraException ex){Status(ex.Code,ex.Message,0);}
        catch(Exception ex){
            owner.Log("lens startup "+ex.GetType().Name);
            Status(4,"镜头服务未启动，请重连",0);
        }finally{
            if(Leaving)Status(7,"正在关闭 HorizonLens",0);
            if(engine!=null)stoppedCleanly=engine.Shutdown();
            service=null;
        }
    }
    void Link(){
        bool paused;
        CameraHealth h=null;
        double deadline=clock.Elapsed.TotalSeconds+4;
        while(CanSend(out paused)){
            h=service.Health();
            if(h.Clients!=0)throw new CameraException("已有其他镜头连接",3);
            if(h.Module)break;
            if(clock.Elapsed.TotalSeconds>=deadline)throw new CameraException("游戏镜头未就绪，请重连");
            Thread.Sleep(100);
        }
        if(h==null||!h.Module||!CanSend(out paused))return;
        if(h.Flight.Drone)throw new CameraException("先退出游戏原生无人机，再从驾驶画面起飞",16);
        using(var channel=service.Connect()){
            var packet=new LensPacket(owner.Fov);
            double now=clock.Elapsed.TotalSeconds,first=now,last=now,next=now;
            double scale=1,verifyAt=now+.14;
            int activeProfile=0,previousMode=0;
            bool matched=false;
            bool confirmed=false,tracking=false;
            try{
                while(CanSend(out paused)&&channel.Alive){
                    now=clock.Elapsed.TotalSeconds;
                    if(now<next){Thread.Sleep(now+.004<next?2:1);continue;}
                    double x,y,z,target;int config,current,keys,sx,sz,speed,home;
                    lock(gate){
                        x=yaw;y=pitch;z=bank;target=requested;config=profile;current=route;keys=buttons;
                        sx=stickX;sz=stickForward;speed=flightSpeed;home=homeSerial;
                    }
                    if(!MobileRoutes.Engine(current))break;
                    bool free=current==11;
                    string name=free?"随镜无人机":LensProfile.Name(config);
                    if(config!=activeProfile||previousMode!=current){
                        if(previousMode!=current){tracking=false;scale=1;matched=false;}
                        previousMode=current;owner.Route=current;
                        first=now;activeProfile=config;confirmed=false;
                        Status(1,"正在切换至"+name,0);
                        verifyAt=now+.12;
                    }
                    if(now>=verifyAt){
                        h=service.Health();
                        if(h.Clients>1)throw new CameraException("镜头被占用",3);
                        if(!h.Module)throw new CameraException("游戏镜头无响应");
                        if(route!=current)continue;
                        if(h.Flight.Drone)throw new CameraException("已进入游戏原生无人机，已停止控镜",16);
                        bool ingested=h.Ready&&h.Free==free&&(free?h.Profile==(config&248):h.Profile==config);
                        if(ingested&&(!free||h.Flight.Matched)){
                            confirmed=tracking=matched=true;
                            Status(2,name+"  ·  "+LensProfile.Caption(config),h.Zoom,config);
                        }else if(free&&ingested){
                            if(matched){matched=false;first=now;}
                            confirmed=false;
                            if(h.Flight.Exhausted||now-first>16)
                                throw new CameraException("未切到车外机位。请在驾驶中按 Tab 切到近车尾后重试",15);
                            if(h.Flight.Calibrating||h.Flight.Desired=="driver")
                                Status(13,"正在校准驾驶视角，请保持停车",0);
                            else Status(14,"等待车外机位确认，请保持 FH6 在前台",0);
                        }else{
                            if(matched){matched=false;first=now;}
                            confirmed=false;
                            if(now-first>3.5)throw new CameraException("未收到镜头确认，已停止控制");
                            Status(1,"正在连接镜头",0);
                        }
                        verifyAt=now+(confirmed?.18:.10);
                        if(!CanSend(out paused))break;
                        now=clock.Elapsed.TotalSeconds;
                    }
                    scale=Ease(scale,tracking?Factor(owner.Fov,target):1,now-last);
                    last=now;
                    if(!CanSend(out paused))break;
                    lock(gate){
                        if(Leaving||!enabled||quit||owner.Closed)break;
                        if(current!=route)continue;
                        channel.Send(packet.Sample(tracking?-x:0,tracking?-y:0,tracking?z:0,scale,true,config,free,
                            confirmed?keys:0,confirmed?sx:0,confirmed?sz:0,speed,home));
                    }
                    next=Math.Max(next+1.0/60,now+.002);
                }
            }finally{
                if(channel.Alive)try{channel.Send(packet.Sample(0,0,0,1,false));}catch{}
            }
            if(Leaving)Status(7,"正在关闭 HorizonLens",0);
            else if(!CanSend(out paused))Status(paused?5:0,paused?"镜头已释放":"等待前台画面",0);
            else throw new CameraException("镜头连接已断开");
        }
    }
    public void Dispose(){quit=true;worker.Join(1500);Interlocked.Exchange(ref feedback,0);}
}

// One byte for the seat, horizon lock, stabilization and handheld effects.
static class LensProfile {
    public static readonly string[] Stability={"off","standard","cinematic"};
    public static readonly string[] Hand={"off","subtle","strong"};
    public static int Checked(int value){
        int seat=value&7;
        if(value==0)return 5;
        if((seat!=1&&seat!=2&&seat!=5)||((value>>4)&3)>2||(value>>6)>2||value<0)
            throw new System.IO.InvalidDataException("unsupported lens profile");
        return value;
    }
    public static string Name(int value){return (value&7)==1?"副驾":(value&7)==2?"车窗":"驾驶位";}
    public static string Caption(int value){
        string stab=new[]{"防抖关","标准防抖","电影防抖"}[(value>>4)&3];
        return stab+((value&8)!=0?"  ·  水平锁定":"");
    }
    public static int Parse(string name,bool level,string stab,string hand,bool free){
        int preset=name=="driver"?5:name=="passenger"?1:name=="window"?2:0;
        int s=Array.IndexOf(Stability,stab),m=Array.IndexOf(Hand,hand);
        if((!free&&preset==0)||s<0||m<0)return -1;
        return (free?0:preset)|(level?8:0)|(s<<4)|(m<<6);
    }
}
sealed class LensPacket{
    readonly int basis;
    int seat,lastHome;
    bool sent,free,options,fast;
    int sequence;
    public LensPacket(int degrees){basis=degrees;sequence=Environment.TickCount&0x3fffffff;}
    public string Sample(double yaw,double pitch,double roll,double factor,bool active,int config=5,bool flying=false,
                         int buttons=0,int sx=0,int sz=0,int speed=0,int home=0){
        config=LensProfile.Checked(config);
        int action=0,value=0;
        double x=0,y=0,z=0;
        bool boost=speed==2||(buttons&64)!=0;
        if(active&&(!sent||free!=flying)){
            free=flying;sent=true;seat=0;options=false;lastHome=home;
            action=3;value=free?1:0;
        }else if(free){
            // Match the stock controller's stick and height protocol. With drone inertia
            // off, the upstream joystick filter handles acceleration and stops on release.
            if(active&&!options){action=15;value=4;options=true;}
            else if(active&&home!=lastHome){action=2;lastHome=home;}
            else if(active&&fast!=boost){action=23;value=boost?1:0;fast=boost;}
            else{
                action=4;
                if(active){
                    x=((buttons>>2)&1)-((buttons>>3)&1)-Stick(sx);
                    y=((buttons>>4)&1)-((buttons>>5)&1);
                    z=(buttons&1)-((buttons>>1)&1)+Stick(sz);
                    double v=(speed==1&&!boost?1.65:5.0)/Math.Max(1,Math.Sqrt(x*x+y*y+z*z));
                    x*=v;y*=v;z*=v;
                }
            }
        }else if(active&&seat!=(config&7)){seat=config&7;action=5;value=seat;}
        // Upstream freecam starts at eye height. Its phone convention is +Z
        // toward the photographer. Hold one launch offset in the initial world
        // frame for the entire flight, including the first and last movement.
        string position=free?"[0,1.55,5.40]":"null";
        if(free)pitch=Math.Max(-88,Math.Min(88,pitch-16));
        if(action!=0)sequence++;
        return String.Format(CultureInfo.InvariantCulture,
            "{{\"tracking\":{0},\"freecam\":{12},\"position\":{16},\"euler\":[{1:0.000},{2:0.000},{3:0.000}],\"fov_base\":{4},\"zoom_free\":{5:0.00000},\"control_sequence\":{6},\"control_id\":{7},\"value\":{8},\"movement\":[{13:0.000},{14:0.000},{15:0.000}],\"level\":{9},\"stab\":\"{10}\",\"handheld\":\"{11}\"}}",
            active?"true":"false",pitch,yaw,roll,basis,factor,sequence,action,value,
            (config&8)!=0?"true":"false",LensProfile.Stability[(config>>4)&3],LensProfile.Hand[config>>6],free?"true":"false",x,y,z,position);
    }
    static double Stick(int raw){
        double v=Math.Max(-1,Math.Min(1,raw/127.0));
        return Math.Abs(v)*v;
    }
}
}
