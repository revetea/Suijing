using System;
using System.Collections.Generic;
using System.IO;
using System.Net;
using System.Net.Sockets;
using System.Net.Security;
using System.Net.WebSockets;
using System.Security.Authentication;
using System.Security.Cryptography;
using System.Security.Cryptography.X509Certificates;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Web.Script.Serialization;

namespace Suijing {
sealed class CameraException:Exception {
    public readonly int Code;
    public CameraException(string message,int code=4):base(message){Code=code;}
}
sealed class CameraHealth {
    public int Clients,Profile;
    public string Stability,Hand;
    public bool Level;
    public bool Module,Ready,Free;
    public double Zoom;
    public FlightStatus Flight=new FlightStatus();
}
sealed class CameraService {
    // Only the same computer's camera service can be paired. No outbound URLs
    // from discovery, the camera service or the phone are followed.
    const string Address="127.0.0.1";
    readonly int port;
    readonly string origin;
    readonly string group=Guid.NewGuid().ToString("N");
    string pin,credential;
    public string Fingerprint{get{return pin;}}
    public string Edition{get;private set;}
    internal CameraService(int port,string trustedPin){
        if(String.IsNullOrEmpty(trustedPin))throw new CameraException("本机证书未就绪",6);
        pin=trustedPin;
        this.port=port;origin="https://"+Address+":"+port;
        // Framework 4.x can default to pre-TLS 1.2 on hosts with an older runtime profile.
        ServicePointManager.SecurityProtocol=SecurityProtocolType.Tls12;
    }
    bool Match(X509Certificate cert){
        if(cert==null)return false;
        using(var x=new X509Certificate2(cert)){
            if(DateTime.Now<x.NotBefore||DateTime.Now>x.NotAfter)return false;
        }
        string digest;
        using(var h=SHA256.Create()) digest=BitConverter.ToString(h.ComputeHash(cert.GetRawCertData())).Replace("-","");
        return pin!=null&&pin==digest;
    }
    static object Field(Dictionary<string,object> obj,string name){
        object v;return obj!=null&&obj.TryGetValue(name,out v)?v:null;
    }
    static double Numeric(object val){
        if(val is int||val is long||val is double||val is decimal)return Convert.ToDouble(val);
        return -1;
    }
    Dictionary<string,object> Fetch(string path,bool probe=false){
        if(!probe&&pin==null)throw new CameraException("需要确认本机镜头端证书",6);
        var req=(HttpWebRequest)WebRequest.Create(origin+path);
        req.Proxy=null;req.AllowAutoRedirect=false;req.UseDefaultCredentials=false;
        req.ConnectionGroupName=group;req.KeepAlive=!probe;req.Timeout=probe?1700:850;req.ReadWriteTimeout=req.Timeout;
        req.MaximumResponseHeadersLength=16;req.UserAgent="Suijing/2.8 Windows";
        req.ServerCertificateValidationCallback=(sender,cert,chain,errors)=>Match(cert);
        if(credential!=null) req.Headers["X-HL-Token"]=credential;
        try{
            using(var resp=(HttpWebResponse)req.GetResponse()){
                if(resp.StatusCode!=HttpStatusCode.OK||resp.ContentLength>65536)throw new CameraException("本机镜头服务返回异常");
                using(var stream=resp.GetResponseStream())
                using(var ms=new MemoryStream()){
                    byte[] buf=new byte[2048];int n;
                    while((n=stream.Read(buf,0,buf.Length))>0){
                        if(ms.Length+n>65536)throw new CameraException("镜头端状态过长");
                        ms.Write(buf,0,n);
                    }
                    var json=new JavaScriptSerializer{MaxJsonLength=65536,RecursionLimit=18};
                    var obj=json.DeserializeObject(Encoding.UTF8.GetString(ms.ToArray())) as Dictionary<string,object>;
                    if(obj==null)throw new CameraException("没有收到镜头端状态");
                    return obj;
                }
            }
        }catch(WebException ex){
#if FAKE_INPUT
            Console.WriteLine("test web status "+ex.Status+" "+(ex.InnerException==null?"":ex.InnerException.Message));
#endif
            var r=ex.Response as HttpWebResponse;
            if(r!=null){
                int code=(int)r.StatusCode;r.Close();
                if(code==401||code==403)throw new CameraException("配对已失效 · 请重新连接",6);
            }
            if(ex.Status==WebExceptionStatus.TrustFailure)throw new CameraException("本机镜头证书变化 · 请重新配对",6);
            throw new CameraException("未连上本机 HorizonLens 服务");
        }
    }
    public void Inspect(){
        var cfg=Fetch("/config.json",true);
        var game=Field(cfg,"game") as string;
        var version=Field(cfg,"version") as string;
        var ws=Field(cfg,"poseWs") as string;
        if(string.IsNullOrEmpty(pin)||!object.Equals(Field(cfg,"pairRequired"),true)||
           (game!="Forza Horizon 6"&&game!="Forza Horizon 6 (Steam)")||
           version==null||!version.StartsWith("1.3.",StringComparison.Ordinal)||version.Length>20||
           ws!="wss://"+Address+":"+port+"/pose")throw new CameraException("需要 HorizonLens 1.3 的本机 HTTPS 接口");
        Edition=version;
    }
    public void Pair(string code){
        if(Edition==null)throw new CameraException("请先检查本机服务");
        code=code.Trim().ToUpperInvariant().Replace("-","");
        if(!Regex.IsMatch(code,@"\A[A-Z0-9]{4,32}\z"))throw new CameraException("请输入镜头端的当前配对码");
        credential=null;
        var reply=Fetch("/pair?code="+Uri.EscapeDataString(code));
        var value=Field(reply,"token") as string;
        if(!object.Equals(Field(reply,"ok"),true)||String.IsNullOrEmpty(value)||
           !Regex.IsMatch(value,@"\A[A-Za-z0-9_.~=\-]{1,512}\z"))throw new CameraException("配对码无效，请核对后重试");
        credential=value;
        if(Health().Clients!=0){credential=null;throw new CameraException("本机镜头已有其他客户端",3);}
    }
    public CameraHealth Health(){
        if(credential==null)throw new CameraException("镜头端尚未配对",6);
        var obj=Fetch("/health");
        double count=Numeric(Field(obj,"clients"));
        if(!object.Equals(Field(obj,"ok"),true)||count<0||count>999||Math.Truncate(count)!=count)
            throw new CameraException("无法核对本机镜头状态");
        var h=new CameraHealth{Clients=(int)count};
        h.Module=object.Equals(Field(obj,"companionLinked"),true)&&object.Equals(Field(obj,"cameraModule"),"ok");
        double age=Numeric(Field(obj,"lastPoseAgeMs"));
        var sample=Field(obj,"lastSample") as Dictionary<string,object>;
        h.Zoom=Numeric(Field(sample,"zoom_free"));
        h.Stability=Field(sample,"stab") as string;h.Hand=Field(sample,"handheld") as string;
        h.Level=object.Equals(Field(sample,"level"),true);
        h.Free=object.Equals(Field(sample,"freecam"),true)&&object.Equals(Field(obj,"car"),false);
        // The car preset can be absent or unrelated while flying. No seat command is sent in that mode.
        h.Profile=Field(sample,"level") is bool?LensProfile.Parse(Field(obj,"framePreset") as string,h.Level,h.Stability,h.Hand,h.Free):-1;
        bool typeOK=h.Free||(object.Equals(Field(sample,"freecam"),false)&&object.Equals(Field(obj,"car"),true));
        h.Ready=h.Module&&h.Clients==1&&age>=0&&age<450&&h.Zoom>=.5&&h.Zoom<=8
            &&object.Equals(Field(obj,"pipelineActive"),true)&&typeOK
            &&h.Profile>=0&&object.Equals(Field(sample,"tracking"),true);
        h.Flight=FlightStatus.Read(obj);
        return h;
    }
    public CameraChannel Connect(){
        if(credential==null)throw new CameraException("本机镜头未配对",6);
        var client=new TcpClient(AddressFamily.InterNetwork);
        try{
            client.NoDelay=true;client.SendTimeout=800;client.ReceiveTimeout=1000;
            client.Connect(IPAddress.Loopback,port);
            var ssl=new SslStream(client.GetStream(),false,(s,cert,chain,errors)=>Match(cert));
            ssl.AuthenticateAsClient(Address,null,SslProtocols.Tls12,false);
            string key;
            using(var random=RandomNumberGenerator.Create()){var nonce=new byte[16];random.GetBytes(nonce);key=Convert.ToBase64String(nonce);}
            var request=Encoding.ASCII.GetBytes("GET /pose?t="+Uri.EscapeDataString(credential)+" HTTP/1.1\r\nHost: "+Address+":"+port+
                "\r\nOrigin: "+origin+"\r\nUpgrade: websocket\r\nConnection: Upgrade\r\nSec-WebSocket-Key: "+key+
                "\r\nSec-WebSocket-Version: 13\r\n\r\n");
            ssl.Write(request,0,request.Length);
            using(var response=new MemoryStream()){
                int end=0;
                while(end!=0x0d0a0d0a){
                    int b=ssl.ReadByte();if(b<0||response.Length>16384)throw new CameraException("镜头端未建立通道");
                    response.WriteByte((byte)b);end=unchecked((end<<8)|b);
                }
                var lines=Encoding.ASCII.GetString(response.ToArray()).Split(new[]{"\r\n"},StringSplitOptions.RemoveEmptyEntries);
                if(!lines[0].StartsWith("HTTP/1.1 101 ",StringComparison.Ordinal))throw new CameraException("镜头通道未获确认",6);
                var fields=new Dictionary<string,string>(StringComparer.OrdinalIgnoreCase);
                foreach(var l in lines){int pos=l.IndexOf(':');if(pos>0)fields[l.Substring(0,pos)]=l.Substring(pos+1).Trim();}
                string accept;
                using(var digest=SHA1.Create())accept=Convert.ToBase64String(digest.ComputeHash(Encoding.ASCII.GetBytes(key+"258EAFA5-E914-47DA-95CA-C5AB0DC85B11")));
                if(fields["Sec-WebSocket-Accept"]!=accept||!fields["Upgrade"].Equals("websocket",StringComparison.OrdinalIgnoreCase)
                    ||!fields["Connection"].Equals("Upgrade",StringComparison.OrdinalIgnoreCase)||fields.ContainsKey("Sec-WebSocket-Extensions"))
                    throw new CameraException("镜头通道握手未通过");
            }
            client.ReceiveTimeout=0;ssl.ReadTimeout=Timeout.Infinite;
            return new CameraChannel(client,ssl);
        }catch{client.Close();throw;}
    }
    public void Forget(){
        credential=null;
        try{ServicePointManager.FindServicePoint(new Uri(origin),null).CloseConnectionGroup(group);}catch{}
    }
}

sealed class CameraChannel:IDisposable {
    readonly TcpClient client;
    readonly WebSocket socket;
    volatile bool gone;
    public bool Alive{get{return !gone&&socket.State==WebSocketState.Open;}}
    public CameraChannel(TcpClient c,SslStream stream){
        client=c;
        socket=WebSocket.CreateClientWebSocket(stream,null,4096,4096,TimeSpan.FromSeconds(15),false,WebSocket.CreateClientBuffer(4096,4096));
        Listen();
    }
    async void Listen(){
        try{
            var buffer=new ArraySegment<byte>(new byte[1024]);
            while(Alive){
                var result=await socket.ReceiveAsync(buffer,CancellationToken.None).ConfigureAwait(false);
                if(result.MessageType==WebSocketMessageType.Close)break;
            }
        }catch{}finally{gone=true;}
    }
    public void Send(string message){
        var b=new ArraySegment<byte>(Encoding.UTF8.GetBytes(message));
        if(!Alive||!socket.SendAsync(b,WebSocketMessageType.Text,true,CancellationToken.None).Wait(250))
            throw new CameraException("相机通道超时");
    }
    public void Dispose(){
        try{if(Alive)socket.CloseOutputAsync(WebSocketCloseStatus.NormalClosure,"",CancellationToken.None).Wait(150);}catch{}
        gone=true;socket.Dispose();client.Close();
    }
}
}
