using System;
using System.Drawing;
using System.Drawing.Imaging;
using System.IO;
using System.Linq;
using System.Net;
using System.Net.Sockets;
using System.Net.Security;
using System.Net.NetworkInformation;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Threading;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Collections.Generic;

namespace Suijing {
class Wire {
    public const int Port=49832;
    public static readonly byte[] Hello=Encoding.ASCII.GetBytes("SJLENS08");
    public static byte[] Read(Stream s,int n){
        byte[] b=new byte[n];int off=0;
        while(off<n){int l=s.Read(b,off,n-off);if(l<=0)throw new EndOfStreamException();off+=l;}
        return b;
    }
    public static int Int(byte[] b,int p){return (b[p]<<24)|(b[p+1]<<16)|(b[p+2]<<8)|b[p+3];}
    public static void Put(byte[] b,int p,int x){b[p]=(byte)(x>>24);b[p+1]=(byte)(x>>16);b[p+2]=(byte)(x>>8);b[p+3]=(byte)x;}
    public static float F(byte[] b,int off,float min,float max){
        float v=BitConverter.ToSingle(BitConverter.GetBytes(Int(b,off)),0);
        if(Single.IsNaN(v)||Single.IsInfinity(v))throw new InvalidDataException();
        return Math.Min(max,Math.Max(v,min));
    }
    public static X509Certificate2 Identity(){
        using(var key=new RSACng(2048)){
            var req=new CertificateRequest("CN=Suijing Local",key,HashAlgorithmName.SHA256,RSASignaturePadding.Pkcs1);
            req.CertificateExtensions.Add(new X509BasicConstraintsExtension(false,false,0,true));
            req.CertificateExtensions.Add(new X509KeyUsageExtension(X509KeyUsageFlags.DigitalSignature|X509KeyUsageFlags.KeyEncipherment,true));
            req.CertificateExtensions.Add(new X509EnhancedKeyUsageExtension(new OidCollection{new Oid("1.3.6.1.5.5.7.3.1")},false));
            using(var crt=req.CreateSelfSigned(DateTimeOffset.UtcNow.AddDays(-1),DateTimeOffset.UtcNow.AddDays(10))){
                return new X509Certificate2(crt.Export(X509ContentType.Pfx,"temp"),"temp",X509KeyStorageFlags.UserKeySet);
            }
        }
    }
    public static string Code(X509Certificate2 cert,byte[] n){
        using(var sha=SHA256.Create()){
            byte[] hash=sha.ComputeHash(cert.RawData.Concat(n).ToArray());
            return (((uint)Int(hash,0))%1000000u).ToString("D6");
        }
    }
    public static bool Local(IPAddress a){
        if(a.AddressFamily!=AddressFamily.InterNetwork)return false;
        byte[] b=a.GetAddressBytes();
        return b[0]==10||(b[0]==172&&b[1]>=16&&b[1]<=31)||(b[0]==192&&b[1]==168)||(b[0]==169&&b[1]==254)||(b[0]==100&&b[1]>=64&&b[1]<=127);
    }
    public static List<string> Addresses(){
        var l=new List<string>();
        foreach(var card in NetworkInterface.GetAllNetworkInterfaces().Where(x=>x.OperationalStatus==OperationalStatus.Up).OrderBy(x=>x.GetIPProperties().GatewayAddresses.Count==0?1:0)){
            foreach(var u in card.GetIPProperties().UnicastAddresses)
                if(Local(u.Address)&&!l.Contains(u.Address.ToString()))l.Add(u.Address.ToString());
        }
        return l;
    }
}
class Receiver : IDisposable {
    public volatile int Mode,Height=1080,Rate=30,SourceWidth,SourceHeight;
    public volatile bool Panorama,DroneView;
    public volatile int Route=12;
    public bool Mobile {get{return Mode!=2&&Mode!=3&&Mode!=9;}}
    public volatile float Gain=10;
    public volatile int Fov=55;
    public volatile int Circle=100;
    public volatile bool Invert=false;
    public volatile string Note="正在准备…",Peer="",Pair="",Detail="",Codec="";
    public bool Integrated;
    public volatile int CameraEcho,Sound;
    public volatile string CameraNote="";
    public volatile float RenderFov=55,Roll;
    public bool Direct {get{return Mode==8||Mode==9||Mode==10;}}
    public bool Chart {get{
#if FAKE_INPUT
        if(Mode==8||Mode==10)return true; // no live capture in the isolated build
#endif
        return Mode==2||Mode==9;
    }}
    public bool Lens {get{return Chart||Mode==5||Mode==6||Mode==7||Mode==8||Mode==10;}}
    public volatile bool Live,Closed,Running;
    public volatile int FPS,Decision;
    public volatile float Turn,Tilt;
    public Bitmap Preview;
    public readonly object PreviewLock=new object();
    public bool Testing=false;
    public Action<string> Log=delegate{};
    TcpListener listener;
    TcpClient client;
    UdpClient search;
    Thread worker;
    public void Start(string addr){
        Running=true;
        worker=new Thread(()=>Serve(addr));worker.IsBackground=true;worker.Start();
    }
    public void Respond(bool ok){Decision=ok?1:-1;}
    void Discover(object input){
        var ip=(IPAddress)input;
        try{
            using(var u=new UdpClient(new IPEndPoint(IPAddress.Any,Wire.Port))){
                search=u;
                u.Client.ReceiveTimeout=450;
                var prefix=ip.GetAddressBytes();IPAddress cast=IPAddress.Broadcast;
                foreach(var it in NetworkInterface.GetAllNetworkInterfaces()){
                    foreach(var ua in it.GetIPProperties().UnicastAddresses){
                        if(!ua.Address.Equals(ip)||ua.IPv4Mask==null)continue;
                        var bytes=ua.IPv4Mask.GetAddressBytes();
                        for(int i=0;i<4;i++)bytes[i]=(byte)(prefix[i]|(byte)~bytes[i]);
                        cast=new IPAddress(bytes);
                    }
                }
                var announce=Encoding.UTF8.GetBytes("SJ-HERE-05 Suijing");
                long lastCast=0;
                byte[] answer=Encoding.ASCII.GetBytes("SJ-LENS-1 "+ip.ToString());
                using(var announcer=new UdpClient(new IPEndPoint(ip,0))){
                announcer.EnableBroadcast=true;
                while(!Closed){
                    long now=Stopwatch.GetTimestamp();
                    if(!Live&&Pair.Length==0&&now-lastCast>Stopwatch.Frequency){
                        lastCast=now;
                        try{announcer.Send(announce,announce.Length,new IPEndPoint(cast,Wire.Port+1));}catch(SocketException){}
                    }
                    try{var remote=new IPEndPoint(IPAddress.Any,0);
                        byte[] msg=u.Receive(ref remote);
                        string query=msg.Length==10?Encoding.ASCII.GetString(msg):"";
                        if(!Live&&Wire.Local(remote.Address)&&(query=="SJ-FIND-01"||query=="SJ-FIND-05")){
                            using(var reply=new Socket(AddressFamily.InterNetwork,SocketType.Dgram,ProtocolType.Udp)){
                                reply.Bind(new IPEndPoint(ip,0));reply.SendTo(query=="SJ-FIND-05"?announce:answer,remote);
                            }
                        }
                    }catch(SocketException){if(Closed)break;}
                }}
            }
        }catch(Exception){}
    }
    void Serve(string addr){
        int startMode=Mode,startHeight=Height;
        WindowApi.PhysicalPixels();
        try{
            var ip=IPAddress.Parse(addr);
            using(var cert=Wire.Identity()){
                if(Closed)return;
#if FAKE_INPUT
                listener=new TcpListener(ip,49872);
#else
                listener=new TcpListener(ip,Wire.Port);
#endif
                listener.Start(3);
                if(!IPAddress.IsLoopback(ip)){var finder=new Thread(Discover);finder.IsBackground=true;finder.Start(ip);}
                Note="等待手机连接";Log("READY");
                while(!Closed){
                    var c=listener.AcceptTcpClient();client=c;
                    if(Closed){c.Close();break;}
                    using(c){
                        var remote=(IPEndPoint)c.Client.RemoteEndPoint;
                        if(!(IPAddress.IsLoopback(ip)?IPAddress.IsLoopback(remote.Address):Wire.Local(remote.Address)))continue;
                        Peer=remote.Address.ToString();FPS=0;Pair="";Decision=0;
                        try{
                            c.NoDelay=true;c.ReceiveTimeout=6500;c.SendTimeout=3800;
                            using(var s=new SslStream(c.GetStream(),false)){
                                s.AuthenticateAsServer(cert,false,SslProtocols.Tls12,false);
                                var hello=Wire.Read(s,8);
                                if(!hello.SequenceEqual(Wire.Hello)){
                                    throw new InvalidOperationException("请更新手机端随镜");
                                }
                                byte[] nonce=Wire.Read(s,16);
                                byte[] dims=Wire.Read(s,8);int w=Wire.Int(dims,0),h=Wire.Int(dims,4);
                                if(w<200||w>5000||h<200||h>6000)throw new InvalidDataException();
                                string code=Wire.Code(cert,nonce);
                                bool mobile=Mobile;
                                int initial=mobile?Mode:0;
                                byte[] welcome=new byte[]{(byte)(mobile?10:Mode),(byte)(Height>>8),(byte)Height,(byte)Rate,(byte)Fov,(byte)initial};
                                s.Write(welcome,0,welcome.Length);
                                Pair=code;Note="核对两端数字后允许";Log("PAIR");
                                var sw=Stopwatch.StartNew();
                                while(!Closed&&Decision==0&&sw.ElapsedMilliseconds<40000){
                                    if(c.Client.Poll(0,SelectMode.SelectRead)&&c.Client.Available==0)break;Thread.Sleep(50);
                                }
                                Pair="";
                                if(Closed)return;
                                if(Decision!=1){s.WriteByte(0);Note="配对已取消 · 等待连接";if(Testing)return;continue;}
                                if(mobile){
                                    Route=12;Mode=10;Integrated=true;
                                    if(startMode==8||startMode==5||startMode==6)Gain=10;
                                }
                                s.WriteByte(1);Live=true;Note="已连接";Log("LIVE");
                                try{new Session(this,c,s,Math.Max(.4,Math.Min(.7,(double)w/h))).Run();}
                                finally{if(Integrated){Closed=true;Note="手机已断开 · 镜头接入已关闭";}Live=false;FPS=0;Detail="";Mode=startMode;Height=startHeight;Panorama=false;SourceWidth=SourceHeight=0;if(!Closed)Note="手机已断开 · 等待连接";}
                            }
                        }catch(Exception e){Log(e.GetType().Name+" "+e.Message);if(!Closed)Note=(e is EndOfStreamException||e is IOException||e is SocketException)?"手机已断开 · 等待连接":"连接已结束 · "+e.Message;}
                        finally{Pair="";Peer="";client=null;Live=false;Decision=0;}
                    }
                    if(Testing)break;
                }
            }
        }catch(Exception e){if(!Closed){Note="无法启动 · "+e.Message;Log(e.ToString());}}
        finally{Stop();Running=false;}
    }
    public void Stop(){
        Closed=true;
        try{if(client!=null)client.Close();}catch{}
        try{if(listener!=null)listener.Stop();}catch{}
        try{if(search!=null)search.Close();}catch{}
    }
    public void Dispose(){Stop();if((Integrated||Mode==10)&&worker!=null&&worker!=Thread.CurrentThread)worker.Join(1800);lock(PreviewLock){if(Preview!=null){Preview.Dispose();Preview=null;}}}
}
class Session {
    [DllImport("winmm.dll")] static extern uint timeBeginPeriod(uint ms);
    [DllImport("winmm.dll")] static extern uint timeEndPeriod(uint ms);
    readonly Receiver host;
    readonly TcpClient client;
    readonly SslStream tls;
    readonly double ratio;
    int seq;
    volatile int ack;
    volatile bool dead,compat;
    volatile float zoom=1,pan;
    readonly ControlState state=new ControlState();
    readonly Stopwatch clock=Stopwatch.StartNew();
    readonly bool canSwitch;
    DrivingLens driving;
    GameSound sound;
    volatile int requestedHeight;
    public Session(Receiver h,TcpClient c,SslStream s,double a){host=h;client=c;tls=s;ratio=a;canSwitch=h.Mode>=5&&h.Mode<=7;requestedHeight=h.Height;}
    void Incoming(){
        try{
            while(!dead&&!host.Closed){
                var msg=Wire.Read(tls,32);
                int id=Wire.Int(msg,1);
                if(id>ack&&id<=seq){ack=id;if(driving!=null)driving.FrameAck(id);}
                if((msg[0]&4)!=0)compat=true;
                sound.Control(msg[0]);
                int options=Wire.Int(msg,21);
                if(canSwitch||host.Mode==2||host.Direct){
                    int quality=(options>>16)&255;
                    if(quality==4)requestedHeight=720;
                    else if(quality>=1&&quality<=3)requestedHeight=quality==1?1080:quality==2?1440:2160;
                }
                if(host.Direct){
                    driving.Read(msg);
                    continue;
                }
                if(canSwitch){
                    int requested=(options>>8)&255;
                    if(requested<5||requested>7)throw new InvalidDataException("mode");
                    bool wide=requested==6&&(options&1)!=0;
                    lock(state){
                        if(dead||host.Closed)return;
                        if(requested!=host.Mode||wide!=host.Panorama){
                            state.ResetMode(host,clock.ElapsedMilliseconds);
                            host.Mode=requested;host.Panorama=wide;
                        }
                    }
                    if(requested==5)continue;
                }
                if(host.Mode==6||host.Mode==7||host.Mode==2){
                    lock(state){
                        if(dead||host.Closed)return;
                        state.Update(host,msg[0],Wire.F(msg,5,-180,180),Wire.F(msg,9,-85,85),clock.ElapsedMilliseconds,Wire.Int(msg,21)&1);
                    }
                    continue;
                }
                var dx=Wire.F(msg,5,-12,12);var dy=Wire.F(msg,9,-12,12);
                zoom=Wire.F(msg,13,1,4);pan=Wire.F(msg,17,-1,1);
                lock(state){
                    if(dead||host.Closed)return;
                    state.Update(host,msg[0],dx,dy,clock.ElapsedMilliseconds,Wire.Int(msg,21)&1023);
                }
            }
        }catch(Exception){ }
        finally{dead=true;lock(state)state.Release();try{client.Close();}catch{}}
    }
    public void Run(){
        if(host.Direct){
            host.CameraEcho=0;host.CameraNote="等待镜头";host.RenderFov=host.Fov;
            driving=new DrivingLens(host,state);
        }
        sound=new GameSound(host,()=>dead||host.Closed);
        var input=new Thread(Incoming);input.IsBackground=true;input.Start();
        bool hiRes=timeBeginPeriod(1)==0;
        try{
            long lastRestart=-5000;
            while(!dead&&!host.Closed){
            host.Height=requestedHeight;
            int targetRate=host.Height>=2160?Math.Min(60,host.Rate):host.Rate;
            long tick=0,stamp=clock.ElapsedMilliseconds;int count=0;int lastState=-1;
            Rectangle sourceBox;
            double aspect=ratio;
            if(host.Chart||!WindowApi.Game(out sourceBox))sourceBox=System.Windows.Forms.Screen.PrimaryScreen.Bounds;
            if(host.Lens)aspect=16.0/9;
            using(var video=host.Lens?new Video(sourceBox,host.Height*16/9,host.Height,targetRate):null)
            using(var cap=new Capture(aspect,host.Height)){
                var meter=new YawMeter();
                var tracking=new FreeLook();
                var hdr=new byte[19];
                bool hw=video!=null&&video.Ready;
                int errors=0;
                var scene=host.Chart&&hw?new Capture(aspect,host.Direct?Math.Min(1080,host.Height):720):null;
                host.Codec=hw?"NVENC":"JPEG";
                if(video!=null)host.Log(video.Status);
                double next=0;long started=clock.ElapsedMilliseconds;
                try{
                while(!dead&&!host.Closed){
                    long now=clock.ElapsedMilliseconds;
                    lock(state)state.Check(host,now);
                    if(host.Height!=requestedHeight&&now-started>=750)break;
                    // DXGI holds the output bounds from the old display mode.
                    // Retry on a new device after a live change, without dropping the paired phone.
                    if(!hw&&host.Lens&&!compat&&now-started>=4000)break;
                    if(now<tick||seq-ack>=(hw?4:2)){Thread.Sleep(now+4<tick?3:1);continue;}
                    int epoch=state.Epoch;
                    int route=host.Mobile?host.Route:host.Mode;
                    int mode=route==13?6:route;
                    if(hw&&compat){hw=false;video.Pause();host.Codec="JPEG";}
                    double angleNow=state.FrameAngle;
                    double tiltNow=0;
                    long capturedAt=ProcessLoopback.Now();
                    int status=0,len=0;
                    Bitmap frame=null;
                    Rectangle source=sourceBox;
                    if(hw){
                        if(!host.Chart&&!WindowApi.Game(out source))status=1;
                        else{
                            if(host.Chart)frame=scene.Get(host,1,0);
                            len=video.Grab(Capture.Crop(source,aspect,1,0),frame,mode==6||mode==7);
                            if(!host.Chart&&!WindowApi.Game(out source)){status=1;len=0;}
                            else if(len<=0){
                                if(++errors<=5){Thread.Sleep(5);continue;}
                                if(now-lastRestart>=1500){lastRestart=now;Thread.Sleep(60);break;}
                                hw=false;host.Codec="JPEG";video.Pause();continue;
                            }else{
                                errors=0;
                                if(!host.Chart)frame=video.Sample;
                            }
                        }
                        if(status!=0&&status!=lastState)video.Pause();
                    }else{frame=cap.Get(host,zoom,pan);status=cap.Status;if(mode>=5&&!host.Chart)WindowApi.Game(out source);}
                    if(host.Chart&&frame!=null)source=new Rectangle(0,0,frame.Width,frame.Height);
                    host.SourceWidth=status==0?source.Width:0;host.SourceHeight=status==0?source.Height:0;
                    if(mode==6&&!state.Wide)angleNow=meter.Measure(frame,epoch,angleNow);
                    if(mode==7&&frame!=null){
                        tracking.Sample(frame,epoch);
                        angleNow=tracking.Yaw;tiltNow=tracking.Pitch;
                        lock(state)if((host.Mobile?host.Route:host.Mode)==7&&state.Epoch==epoch)state.Feedback(tracking.Yaw,tracking.Pitch);
                    }
                    if(host.Mode==2){angleNow=host.Turn;tiltNow=host.Tilt;}
                    int pose=((int)Math.Round(angleNow*100)<<16)|((int)Math.Round(tiltNow*100)&65535);
                    if(host.Direct&&mode!=5&&mode!=6&&mode!=7)pose=driving.Report;
                    if(lastState!=status){
                        lastState=status;
                        host.Detail=status==1?"切回 FH6 窗口开始取景":status==2?"画面读取失败 · 请尝试无边框窗口":"正在取景";
                    }
                    if(status!=0){lock(state)state.Release();}
                    if(host.Chart&&now>=cap.NextPreview&&frame!=null&&!host.Closed){
                        cap.NextPreview=now+66;
                        lock(host.PreviewLock){
                            if(host.Preview!=null)host.Preview.Dispose();
                            host.Preview=host.Direct?new Bitmap(frame,320,180):new Bitmap(frame,144,Math.Max(144,(int)(144/ratio)));
                        }
                    }
                    if(!hw&&frame!=null)len=cap.Encode();
                    Wire.Put(hdr,0,++seq);Wire.Put(hdr,4,len);hdr[8]=(byte)(status|(hw?128:0)|(route<<2));Wire.Put(hdr,9,mode==5?0:pose);
                    Wire.Put(hdr,13,(host.SourceWidth<<16)|host.SourceHeight);
                    hdr[17]=(byte)(host.Height>>8);hdr[18]=(byte)host.Height;
                    if(driving!=null)driving.FrameSent(seq,status==0&&len>0);
                    if(sound.negotiated){
                        int bytes=sound.Pack(hdr,capturedAt,status==0&&len>0);
                        tls.Write(sound.Frame,0,bytes);
                    }else tls.Write(hdr,0,hdr.Length);
                    if(len>0)tls.Write(hw?video.Bytes:cap.Bytes,0,len);
                    count+=len>0?1:0;
                    if(now-stamp>=1000){host.FPS=(int)Math.Round(count*1000.0/(now-stamp));count=0;stamp=now;}
                    double period=status!=0?100:1000.0/targetRate;
                    next=Math.Max(now-period*.25,next)+period;
                    tick=(long)Math.Round(next);
                }
                }finally{if(scene!=null)scene.Dispose();}
            }
            }
        }finally{
            if(hiRes)timeEndPeriod(1);
            dead=true;lock(state)state.Release();try{client.Close();}catch{}
            sound.Dispose();
            if(driving!=null)driving.Dispose();
            input.Join(1200);
        }
    }
}
}
