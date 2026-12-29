using System;
using System.Threading;
namespace Suijing {
// The form never waits for WASAPI. Media and audio share the authenticated TLS
// session. Both timestamps are positions on the PC's monotonic 48 kHz clock.
sealed class GameSound:IDisposable {
    readonly object gate=new object();
    readonly byte[] pending=new byte[48000];
    public readonly byte[] Frame=new byte[40+48000];
    readonly Receiver host;
    readonly Func<bool> lost;
    long first,until,lastRx,lastFrame;
    int count,state,request;
    uint pid;
    Thread worker;
    bool quit;
    public volatile bool negotiated;
    public GameSound(Receiver receiver,Func<bool> done){host=receiver;lost=done;}
    static void Put64(byte[] b,int p,long x){Wire.Put(b,p,(int)(x>>32));Wire.Put(b,p+4,(int)x);}
    public void Control(byte flags){
        if((flags&8)==0)return;
        negotiated=true;
        lock(gate){
            if(quit)return;
            lastRx=ProcessLoopback.Now();
            int next=(flags&16)==0?0:((flags>>5)&7)+1;
            if(request!=next){
                request=next;count=0;first=until=0;state=next==0?0:1;
                pid=0;host.Sound=0;
            }
        }
    }
    bool Valid(int id,uint target){
        lock(gate){
            long now=ProcessLoopback.Now();
            return !quit&&!lost()&&request==id&&target!=0&&target==pid&&now-lastRx<24000&&
                now-lastFrame<24000&&WindowApi.ForegroundGameId()==target;
        }
    }
    void Run(int id,uint target){
        try{
            if(!Valid(id,target))return;
            using(var input=new ProcessLoopback()){
                input.Open(target);
                if(!Valid(id,target))return;
                lock(gate){if(request==id&&pid==target)state=2;}
                Action<long,byte[],int> packet=(tick,pcm,len)=>{
                    lock(gate){
                        if(quit||request!=id||pid!=target)return;
                        // Preserve packet sample counts. Only resync on a real discontinuity.
                        if(until==0||Math.Abs(tick-until)>960){count=0;until=tick;}
                        if(count+len>pending.Length)count=0;
                        if(count==0)first=until;
                        Buffer.BlockCopy(pcm,0,pending,count,len);count+=len;until+=len/4;
                    }
                };
                while(Valid(id,target))input.Read(packet);
            }
        }catch(Exception ex){
            host.Log("audio: "+ex.GetType().Name);
            lock(gate){if(request==id&&pid==target)state=3;}
        }finally{
            lock(gate){
                if(request==id&&pid==target&&state!=3){state=1;count=0;until=0;}
                worker=null;
            }
        }
    }
    // 19 original header bytes followed by flags, two 64-bit clocks and PCM size.
    public int Pack(byte[] header,long video,bool ok){
        Buffer.BlockCopy(header,0,Frame,0,19);
        Frame[8]|=64;
        lock(gate){
            long now=ProcessLoopback.Now();
            uint target=ok&&request!=0&&!quit&&now-lastRx<24000&&!host.Chart&&host.Mode!=3
                ?WindowApi.ForegroundGameId():0;
            if(target!=pid){pid=target;state=request==0?0:1;count=0;until=0;}
            if(target!=0){
                lastFrame=now;
                if(worker==null&&state!=3){
                    int id=request;
                    worker=new Thread(()=>Run(id,target)){IsBackground=true,Name="Suijing game sound"};
                    worker.SetApartmentState(ApartmentState.MTA);worker.Start();
                }
            }
            int size=state==2&&target!=0?count:0;
            int status=target==0?0:state;
            host.Sound=status;
            Frame[19]=(byte)(status|(request==0?0:(request-1)<<2));
            Put64(Frame,20,video);Put64(Frame,28,size==0?0:first);Wire.Put(Frame,36,size);
            if(size>0)Buffer.BlockCopy(pending,0,Frame,40,size);
            count=0;
            return 40+size;
        }
    }
    public void Dispose(){
        Thread t;
        lock(gate){quit=true;request=0;pid=0;host.Sound=0;t=worker;}
        if(t!=null)t.Join(180);
    }
}
}
