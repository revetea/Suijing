using System;
using System.IO;
using System.IO.Compression;
using System.Reflection;
using System.Security.Cryptography;
using System.Collections.Generic;
using System.Diagnostics;
using System.Text;
using System.Text.RegularExpressions;

namespace Suijing {
// Single owner for the private, short-lived upstream application session.
sealed class EngineHost:IDisposable {
    Process proc;
    CameraService service;
    readonly Func<bool> cancel;
    public EngineHost(Func<bool> stop){cancel=stop;}
    static string Hash(Stream stream){
        using(var h=SHA256.Create())return BitConverter.ToString(h.ComputeHash(stream)).Replace("-","").ToLowerInvariant();
    }
    static void Guard(string path){
        if((File.GetAttributes(path)&FileAttributes.ReparsePoint)!=0)throw new InvalidDataException("redirected path");
    }
    static string SafeName(string prefix,string key){
        if(key.Contains(":")||key.Contains("\\")||key.Contains("..")||Path.IsPathRooted(key))throw new InvalidDataException();
        var dest=Path.GetFullPath(Path.Combine(prefix,key));
        if(!dest.StartsWith(prefix+Path.DirectorySeparatorChar,StringComparison.OrdinalIgnoreCase))throw new InvalidDataException();
        return dest;
    }
    static int Verify(string root,string path,Dictionary<string,string> map){
        Guard(path);int total=0;
        foreach(string dir in Directory.GetDirectories(path))total+=Verify(root,dir,map);
        foreach(string file in Directory.GetFiles(path)){
            Guard(file);
            string key=file.Substring(root.Length+1).Replace('\\','/'),sum;
            if(!map.TryGetValue(key,out sum))throw new InvalidDataException("unexpected file");
            using(var fs=File.OpenRead(file))if(Hash(fs)!=sum)throw new InvalidDataException("checksum");
            total++;
        }
        return total;
    }
    static string Prepare(){
        var asm=Assembly.GetExecutingAssembly();
        string version;
        var map=new Dictionary<string,string>(StringComparer.OrdinalIgnoreCase);
        using(var stream=asm.GetManifestResourceStream("EngineHashes")){
            version=Hash(stream).Substring(0,12);stream.Position=0;
            using(var sr=new StreamReader(stream,Encoding.ASCII)){
                string line;while((line=sr.ReadLine())!=null)map.Add(line.Substring(65),line.Substring(0,64));
            }
        }
        string dir=Path.Combine(Path.GetDirectoryName(asm.Location),"Suijing-Lens-2.8-"+version);
        if(!Directory.Exists(dir)){
            string stage=dir+"."+Guid.NewGuid().ToString("N").Substring(0,12);
            Directory.CreateDirectory(stage);Guard(stage);
            using(var stream=asm.GetManifestResourceStream("SuijingEngine"))
            using(var zip=new ZipArchive(stream,ZipArchiveMode.Read)){
                foreach(var entry in zip.Entries){
                    if(!map.ContainsKey(entry.FullName))throw new InvalidDataException();
                    string path=SafeName(stage,entry.FullName);
                    Directory.CreateDirectory(Path.GetDirectoryName(path));
                    using(var input=entry.Open())using(var output=new FileStream(path,FileMode.CreateNew,FileAccess.Write))
                        input.CopyTo(output);
                }
            }
            if(Verify(stage,stage,map)!=map.Count)throw new InvalidDataException();
            Directory.Move(stage,dir);
        }
        if(Verify(dir,dir,map)!=map.Count)throw new InvalidDataException();
        return dir;
    }
    void Check(){if(cancel())throw new OperationCanceledException();}
    string Response(int ms){
        var task=proc.StandardOutput.ReadLineAsync();
        var watch=Stopwatch.StartNew();
        while(!task.Wait(50)){
            Check();
            if(watch.ElapsedMilliseconds>ms)throw new CameraException("镜头服务启动超时 · 请停止后重试",6);
        }
        Check();
        if(task.Result==null||task.Result.Length>180||task.Result.StartsWith("ERROR"))throw new CameraException("本机镜头服务未能启动",6);
        return task.Result;
    }
    public CameraService Open(){
        Check();
#if FAKE_INPUT
        const string option="--test-service";
#else
        const string option="--session";
        var running=Process.GetProcessesByName("HorizonLens");
        foreach(var other in running)other.Dispose();
        if(running.Length>0)throw new CameraException("请先退出独立版 HorizonLens 再重连",6);
#endif
        string dir;
        try{dir=Prepare();}
        catch(InvalidDataException){throw new CameraException("镜头库校验失败 · 请换空目录重试",6);}
        catch(Exception){throw new CameraException("请将随镜放在可写的本地目录",6);}
        Check();
        var psi=new ProcessStartInfo{
            FileName=Path.Combine(dir,"python.exe"),WorkingDirectory=dir,
            Arguments="-I -B -u -X utf8 host.py "+option,
            RedirectStandardInput=true,RedirectStandardOutput=true,RedirectStandardError=true,
            UseShellExecute=false,CreateNoWindow=true,WindowStyle=ProcessWindowStyle.Hidden
        };
        proc=Process.Start(psi);
        proc.ErrorDataReceived+=(a,b)=>{};proc.BeginErrorReadLine();
        proc.StandardInput.AutoFlush=true;
        proc.StandardInput.WriteLine("SUijing local camera 23");
        string[] hello=Response(18000).Split(' ');
        int port;
        if(hello.Length!=4||hello[0]!="SESSION"||!int.TryParse(hello[1],out port)||port<1024||port>65535||
            !Regex.IsMatch(hello[2],@"\A[A-F0-9]{64}\z"))throw new CameraException("本机会话验证失败",6);
        service=new CameraService(port,hello[2]);
        service.Inspect();Check();service.Pair(hello[3]);Check();
        return service;
    }
    public void Activate(){
        Check();
#if FAKE_INPUT
        proc.StandardInput.WriteLine("CHECK");
        if(Response(2000)!="TEST-ONLY")throw new InvalidOperationException("not an isolated test");
#else
        proc.StandardInput.WriteLine("CAMERA");
        if(Response(30000)!="READY")throw new CameraException("游戏镜头不可用 · 请检查游戏版本",6);
#endif
    }
    public void Dispose(){Shutdown();}
    public bool Shutdown(){
        if(service!=null){service.Forget();service=null;}
        if(proc==null)return true;
        bool stopped=false;
        try{proc.StandardInput.WriteLine("END");proc.StandardInput.Close();}catch{}
        try{stopped=proc.WaitForExit(4800)&&proc.ExitCode==0;}catch{}
        proc.Dispose();proc=null;return stopped;
    }
}
}
