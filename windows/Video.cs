using System;
using System.IO;
using System.Runtime.InteropServices;
using System.Diagnostics;
using System.Drawing;
using System.Drawing.Imaging;
using System.Reflection;
namespace Suijing {
sealed class Video : IDisposable {
    // Only the embedded, locally built D3D11/NVENC bridge is loaded.
    [DllImport("kernel32.dll",SetLastError=true,CharSet=CharSet.Unicode)]
    static extern IntPtr LoadLibraryEx(string path,IntPtr h,uint flags);
    [DllImport("kernel32.dll",ExactSpelling=true,CharSet=CharSet.Ansi)] static extern IntPtr GetProcAddress(IntPtr h,string name);
    [DllImport("kernel32.dll")] static extern bool FreeLibrary(IntPtr h);
    delegate IntPtr Open(int x,int y,int w,int h,int fps,int kb,out int status,out int hr);
    delegate int Encode(IntPtr session,int x,int y,int w,int h,IntPtr pix,int stride,IntPtr bytes,int size,IntPtr meter);
    delegate void Close(IntPtr session);
    IntPtr module,session;
    string path;
    Encode encode;
    Close close,pause;
    FileStream guard;
    public byte[] Bytes=new byte[4000000];
    public Bitmap Sample=new Bitmap(640,360,PixelFormat.Format32bppRgb);
    public int LastError;
    public string Status="";
    public bool Ready{get{return session!=IntPtr.Zero;}}
    Delegate Func(string name,Type t){return Marshal.GetDelegateForFunctionPointer(GetProcAddress(module,name),t);}
    public Video(Rectangle rect,int w,int h,int rate){
        try{
            var source=Assembly.GetExecutingAssembly().GetManifestResourceStream("LensVideo.dll");
            if(source==null){Status="no bridge";return;}
            path=Path.Combine(Path.GetTempPath(),"Suijing-"+Guid.NewGuid().ToString("N")+".dll");
            using(source)using(var tmp=new FileStream(path,FileMode.CreateNew,FileAccess.Write,FileShare.None)){source.CopyTo(tmp);}
            guard=new FileStream(path,FileMode.Open,FileAccess.Read,FileShare.Read);
            module=LoadLibraryEx(path,IntPtr.Zero,0x800);
            if(module==IntPtr.Zero){Status="D3D "+Marshal.GetLastWin32Error();return;}
            var open=(Open)Func("sj_open",typeof(Open));
            encode=(Encode)Func("sj_frame",typeof(Encode));
            pause=(Close)Func("sj_pause",typeof(Close));close=(Close)Func("sj_close",typeof(Close));
            int stage,hr;
            int kb=h>=2160?57000:h>=1440?31000:h>=1080?18500:10500;
            session=open(rect.X+rect.Width/2,rect.Y+rect.Height/2,w,h,rate,rate>60?kb*5/4:kb,out stage,out hr);
            Status=Ready?"NVENC":"硬件编码不可用 "+stage+" "+hr;
        }catch(Exception e){Status=e.GetType().Name;}
    }
    public unsafe int Grab(Rectangle rect,Bitmap src,bool measure){
        BitmapData pixels=null,thumb=null;
        try{
            if(src!=null){rect=new Rectangle(0,0,src.Width,src.Height);pixels=src.LockBits(rect,ImageLockMode.ReadOnly,PixelFormat.Format32bppRgb);}
            if(measure)thumb=Sample.LockBits(new Rectangle(0,0,640,360),ImageLockMode.WriteOnly,PixelFormat.Format32bppRgb);
            fixed(byte* data=Bytes){
                int len=encode(session,rect.X,rect.Y,rect.Width,rect.Height,pixels==null?IntPtr.Zero:pixels.Scan0,pixels==null?0:pixels.Stride,(IntPtr)data,Bytes.Length,measure?thumb.Scan0:IntPtr.Zero);
                LastError=len<0?len:0;return len;
            }
        }finally{
            if(pixels!=null)src.UnlockBits(pixels);
            if(thumb!=null)Sample.UnlockBits(thumb);
        }
    }
    public void Pause(){if(Ready)pause(session);}
    public void Dispose(){
        if(Ready){close(session);session=IntPtr.Zero;}
        if(module!=IntPtr.Zero){FreeLibrary(module);module=IntPtr.Zero;}
        if(guard!=null){guard.Dispose();guard=null;}
        if(path!=null){try{File.Delete(path);}catch{}path=null;}
        Sample.Dispose();
    }
}
}
