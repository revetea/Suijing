#if !FAKE_INPUT
#error Cannot run against live input
#endif
using System;
using System.Collections.Generic;
using System.IO;
using System.Diagnostics;
using System.Threading;
using System.Web.Script.Serialization;
namespace Suijing {
class KeyLog {
    public HashSet<ushort> held=new HashSet<ushort>(),seen=new HashSet<ushort>();
    public void Add(ushort key){held.Add(key);seen.Add(key);}
    public void Remove(ushort key){held.Remove(key);}
}
static class Probe {
    public static volatile bool Active=true,Down=false;
    public static int Mx,My;
    public static KeyLog Keys=new KeyLog();
}
#if !REAL_SERVICE
class EngineHost {
    public static int starts,ends;
    public EngineHost(Func<bool> stop){}
    public CameraService Open(){starts++;return new CameraService();}
    public void Activate(){}
    public bool Shutdown(){Thread.Sleep(70);ends++;return true;}
}
class CameraException:Exception {public int Code;public CameraException(string s,int n=4):base(s){Code=n;}}
class CameraHealth {public int Clients=0,Profile=5;public bool Module=true,Ready=true,Free;public double Zoom=1;public FlightStatus Flight=new FlightStatus();}
class CameraService {
    public readonly CameraHealth h=new CameraHealth();
    public CameraHealth Health(){return h;}
    public Channel Connect(){return new Channel(h);}
}
class Channel:IDisposable {
    public static bool collision,moved,stop,car,lift,recentered,strafed;
    public static double high=1,low=1;
    public static int releases;
    readonly CameraHealth h;
    readonly Stopwatch age=Stopwatch.StartNew();
    public Channel(CameraHealth v){h=v;}
    public bool Alive{get{return true;}}
    public void Send(string data){
        File.AppendAllText("sim-poses.jsonl",data+"\n");
        var obj=new JavaScriptSerializer().Deserialize<Dictionary<string,object>>(data);
        h.Free=(bool)obj["freecam"];h.Zoom=Convert.ToDouble(obj["zoom_free"]);
        if(!(bool)obj["tracking"]){releases++;return;}
        int cmd=Convert.ToInt32(obj["control_id"]),value=Convert.ToInt32(obj["value"]);
        if(h.Free){
            var p=(System.Collections.ArrayList)obj["position"];
            if(Convert.ToDouble(p[1])<1||Convert.ToDouble(p[2])<4)throw new InvalidDataException("spawn");
            h.Profile=LensProfile.Parse(null,(bool)obj["level"],(string)obj["stab"],(string)obj["handheld"],true);
            if(h.Profile<0)throw new InvalidDataException("free profile");
            if(cmd==5||cmd==3&&value==0)collision=true;
            bool exterior=age.ElapsedMilliseconds>=510;
            h.Flight=new FlightStatus{Fresh=true,WorldPose=true,Exterior=exterior,
                Calibrating=age.ElapsedMilliseconds<225,Target="follow_low",Desired="follow_low",Stage=exterior?"matched":"switching"};
            if(cmd==2)recentered=true;
            if(cmd==4){
                var m=(System.Collections.ArrayList)obj["movement"];
                double z=Convert.ToDouble(m[2]),x=Convert.ToDouble(m[0]),y=Convert.ToDouble(m[1]);
                if(!exterior&&(z!=0||x!=0||y!=0))collision=true;
                if(x<0)strafed=true;
                if(y>0)lift=true;
                if(z>0)moved=true;
                if(z==0&&moved)stop=true;
            }
            high=Math.Max(high,h.Zoom);low=Math.Min(low,h.Zoom);
        }else if(cmd==5){h.Profile=value;car=true;}
    }
    public void Dispose(){}
}
#endif
class Sim {
    static void Readiness(){
        var view=new Dictionary<string,object>{
            {"mode",1},{"angle",55.0},{"fresh",true},{"active_camera","follow_low"},
            {"active_camera_index",0},{"exterior_calibrated",true},{"offset",new object[]{0,2,-5.4}}};
        var sw=new Dictionary<string,object>{{"observedIndex",0},{"desired","follow_low"},{"state","matched"}};
        var health=new Dictionary<string,object>{{"cameraTarget","follow_low"},{"switcher",sw},{"view",view}};
        if(!FlightStatus.Read(health).Matched)throw new Exception("outside not recognized");
        view["active_camera_index"]=2;
        if(FlightStatus.Read(health).Matched)throw new Exception("driver accepted");
        view["active_camera_index"]=20;
        if(!FlightStatus.Read(health).Drone||FlightStatus.Read(health).Matched)throw new Exception("native conflict");
        view["active_camera_index"]=0;
        view["fresh"]=false;
        if(FlightStatus.Read(health).Matched)throw new Exception("stale reading");
        view["fresh"]=true;view["mode"]=0;
        if(FlightStatus.Read(health).Matched)throw new Exception("cockpit camera");
        view["mode"]=1;sw["state"]="switching";
        if(FlightStatus.Read(health).Matched)throw new Exception("unconfirmed switch");
        sw["state"]="matched";view["exterior_calibrated"]=false;
        if(FlightStatus.Read(health).Matched)throw new Exception("uncalibrated");
        Console.WriteLine("PASS cockpit, native drone, stale, unconfirmed and uncalibrated rejected");
    }
    public static int Main(string[] args){
        Readiness();
        Console.OutputEncoding=new System.Text.UTF8Encoding(false);
#if !REAL_SERVICE
        File.WriteAllText("sim-poses.jsonl","");
#endif
        var sw=Stopwatch.StartNew();
        using(var r=new Receiver{Mode=10,Testing=true,Height=720,Rate=60,Gain=10}){
            r.Start("127.0.0.1");
            string prev="";
            while(r.Running&&sw.ElapsedMilliseconds<42000){
                if(r.Pair.Length==6&&File.Exists(args[0])){
                    string t=File.ReadAllText(args[0]).Trim();if(r.Pair==t)r.Respond(true);
                }
                if(r.CameraNote!=prev){prev=r.CameraNote;Console.WriteLine("route "+r.Route+" "+prev);}
                Thread.Sleep(18);
            }
#if REAL_SERVICE
            return !r.Running&&Probe.Keys.held.Count==0&&!Probe.Down?0:3;
#else
            Console.WriteLine("engine starts {0}, stops {1}, releases {2}, change {3:F2}..{4:F2}, keys {5}",EngineHost.starts,EngineHost.ends,Channel.releases,Channel.low,Channel.high,string.Join(",",Probe.Keys.seen));
            bool ok=!r.Running&&EngineHost.starts==2&&EngineHost.ends==2&&Channel.releases==2&&
                Channel.recentered&&Channel.lift&&Channel.strafed&&!Channel.collision&&Channel.moved&&Channel.stop&&Channel.car&&Channel.high>1.25&&Channel.low<.92&&
                Probe.Keys.held.Count==0&&!Probe.Down&&Probe.Keys.seen.Contains(0x11)&&Probe.Keys.seen.Contains(0x20)&&Probe.Keys.seen.Contains(0x2c)&&Probe.Keys.seen.Contains(0x2e)&&Probe.Keys.seen.Contains(0x1c)&&Probe.Keys.seen.Contains(0x0e)&&Probe.Keys.seen.Contains(0x19);
            return ok?0:2;
#endif
        }
    }
}
}
