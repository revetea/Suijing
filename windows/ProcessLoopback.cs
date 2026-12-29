using System;
using System.Diagnostics;
using System.Runtime.InteropServices;
using System.Threading;

namespace Suijing {
[Guid("72A22D78-CDE4-431D-B8CC-843A71199B6D"),ComImport,InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface IAudioActivation {
    [PreserveSig] int GetActivateResult(out int code,[MarshalAs(UnmanagedType.IUnknown)]out object result);
}
[ComVisible(true),Guid("41D949AB-9862-444A-80F6-C261334DA5EB"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface IAudioActivationCallback {
    [PreserveSig] int ActivateCompleted(IAudioActivation operation);
}
[ComVisible(true),Guid("94EA2B94-E9CC-49E0-C0FF-EE64CA8F5B90"),InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
public interface IAgileAudioCallback {}
[ComVisible(true),ClassInterface(ClassInterfaceType.None)]
public sealed class AudioActivationCallback:IAudioActivationCallback,IAgileAudioCallback {
    internal readonly ManualResetEvent Finished=new ManualResetEvent(false);
    public int ActivateCompleted(IAudioActivation operation){Finished.Set();return 0;}
}
[StructLayout(LayoutKind.Sequential,Pack=2)]
struct WaveFormat {
    public ushort format,channels;
    public uint rate,bytes;
    public ushort align,bits,extra;
}
[Guid("1CB9AD4C-DBFA-4C32-B178-C2F568A703B2"),ComImport,InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
interface IRenderAudio {
    [PreserveSig] int Initialize(int shareMode,uint flags,long duration,long period,ref WaveFormat fmt,IntPtr session);
    [PreserveSig] int GetBufferSize(out uint n);
    [PreserveSig] int GetStreamLatency(out long n);
    [PreserveSig] int GetCurrentPadding(out uint n);
    [PreserveSig] int IsFormatSupported(int mode,IntPtr format,IntPtr closest);
    [PreserveSig] int GetMixFormat(out IntPtr format);
    [PreserveSig] int GetDevicePeriod(out long standard,out long minimum);
    [PreserveSig] int Start();
    [PreserveSig] int Stop();
    [PreserveSig] int Reset();
    [PreserveSig] int SetEventHandle(IntPtr h);
    [PreserveSig] int GetService(ref Guid iid,[MarshalAs(UnmanagedType.IUnknown)]out object service);
}
[Guid("C8ADBD64-E71E-48A0-A4DE-185C395CD317"),ComImport,InterfaceType(ComInterfaceType.InterfaceIsIUnknown)]
interface IAudioPackets {
    [PreserveSig] int GetBuffer(out IntPtr bytes,out uint frames,out uint flags,out ulong deviceTime,out ulong qpc);
    [PreserveSig] int ReleaseBuffer(uint frames);
    [PreserveSig] int GetNextPacketSize(out uint frames);
}

// Windows application loopback. Only the specified process tree is ever selected.
// A failure never retries against the default device or a microphone.
sealed class ProcessLoopback:IDisposable {
    [StructLayout(LayoutKind.Explicit,Size=24)]
    struct Variant {
        [FieldOffset(0)] public ushort type;
        [FieldOffset(8)] public uint length;
        [FieldOffset(16)] public IntPtr data;
    }
    [DllImport("Mmdevapi.dll",CharSet=CharSet.Unicode,ExactSpelling=true)]
    static extern int ActivateAudioInterfaceAsync(string path,ref Guid iid,ref Variant options,
        IAudioActivationCallback listener,out IAudioActivation operation);
    IRenderAudio client;
    IAudioPackets packets;
    readonly AutoResetEvent ready=new AutoResetEvent(false);
    readonly byte[] buffer=new byte[48000];
    static void Check(int hr){if(hr<0)Marshal.ThrowExceptionForHR(hr);}
    public void Open(uint pid){
        if(pid==0||IntPtr.Size!=8)throw new ArgumentException();
        var observer=new AudioActivationCallback();
        var iid=typeof(IRenderAudio).GUID;
        var blob=new Variant{type=65,length=12,data=Marshal.AllocHGlobal(12)};
        IAudioActivation op=null;
        try{
            // AUDIOCLIENT_ACTIVATION_TYPE_PROCESS_LOOPBACK / INCLUDE_TARGET_PROCESS_TREE
            Marshal.WriteInt32(blob.data,0,1);
            Marshal.WriteInt32(blob.data,4,unchecked((int)pid));
            Marshal.WriteInt32(blob.data,8,0);
            Check(ActivateAudioInterfaceAsync(@"VAD\Process_Loopback",ref iid,ref blob,observer,out op));
            if(!observer.Finished.WaitOne(3000))throw new TimeoutException("loopback");
            object instance;int hr;
            Check(op.GetActivateResult(out hr,out instance));Check(hr);
            client=(IRenderAudio)instance;
        }finally{
            if(op!=null)Marshal.ReleaseComObject(op);
            Marshal.FreeHGlobal(blob.data);
            GC.KeepAlive(observer);
        }
        var fmt=new WaveFormat{format=1,channels=2,rate=48000,bytes=192000,align=4,bits=16};
        const uint Loopback=0x20000,Events=0x40000,AutoConvert=0x80000000;
        Check(client.Initialize(0,Loopback|Events|AutoConvert,0,0,ref fmt,IntPtr.Zero));
        Check(client.SetEventHandle(ready.SafeWaitHandle.DangerousGetHandle()));
        var capture=typeof(IAudioPackets).GUID;
        object raw;Check(client.GetService(ref capture,out raw));packets=(IAudioPackets)raw;
        Check(client.Start());
    }
    public static long Now(){
        long ticks=Stopwatch.GetTimestamp(),freq=Stopwatch.Frequency;
        return ticks/freq*48000+(ticks%freq)*48000/freq;
    }
    public void Read(Action<long,byte[],int> onPacket){
        ready.WaitOne(24);
        for(int i=0;i<20;i++){
            uint frames,flags;ulong pos,qpc;IntPtr ptr;
            Check(packets.GetNextPacketSize(out frames));if(frames==0)break;
            int hr=packets.GetBuffer(out ptr,out frames,out flags,out pos,out qpc);
            Check(hr);if(hr==0x8890001)break;
            try{
                if(frames==0||frames>buffer.Length/4)continue;
                int len=(int)frames*4;
                if((flags&2)!=0||ptr==IntPtr.Zero)Array.Clear(buffer,0,len);
                else Marshal.Copy(ptr,buffer,0,len);
                long tick=(long)(qpc/10000000)*48000+(long)(qpc%10000000)*48000/10000000;
                long fallback=Now()-frames;
                if((flags&4)!=0||Math.Abs(tick-fallback)>12000)tick=fallback;
                onPacket(tick,buffer,len);
            }finally{Check(packets.ReleaseBuffer(frames));}
        }
    }
    public void Dispose(){
        if(client!=null)try{client.Stop();}catch{}
        if(packets!=null){Marshal.ReleaseComObject(packets);packets=null;}
        if(client!=null){Marshal.ReleaseComObject(client);client=null;}
        ready.Dispose();
    }
}
}
