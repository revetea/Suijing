package cn.suijing.lens;
import java.util.Arrays;

// A short ring indexed by the PC's clock, never by packet arrival time.
// PCM16LE stereo at 48 kHz. Gaps remain silent and cannot time-shift the clip.
final class GamePcm {
    static final int RATE=48000, CAPACITY=RATE*5;
    private final byte[] ring=new byte[CAPACITY*4];
    private long begin=-1,end=-1;
    final int serial;
    volatile boolean signal,failed;
    GamePcm(int serial){this.serial=serial;}
    synchronized void receive(long tick,byte[] block,int length){
        if(tick<=0||length<=0||(length&3)!=0||length>48000||length>block.length)return;
        int frames=length/4;
        if(end<0||tick-end>=CAPACITY)begin=end=tick;
        if(tick+frames<=end)return;
        if(tick>end){
            int start=(int)(end%CAPACITY);
            int gap=(int)(tick-end),n=Math.min(gap,CAPACITY-start);
            Arrays.fill(ring,start*4,(start+n)*4,(byte)0);
            if(gap>n)Arrays.fill(ring,0,(gap-n)*4,(byte)0);
        }
        int off=(int)Math.max(0,end-tick);int start=(int)((tick+off)%CAPACITY);
        int n=Math.min(frames-off,CAPACITY-start);
        System.arraycopy(block,off*4,ring,start*4,n*4);
        if(frames>n+off)System.arraycopy(block,(n+off)*4,ring,0,(frames-n-off)*4);
        end=tick+frames;begin=Math.max(begin,end-CAPACITY);
        if(!signal)for(int i=0;i<length;i+=2){
            if(Math.abs((int)(short)((block[i]&255)|(block[i+1]<<8)))>10){signal=true;break;}
        }
    }
    synchronized void read(long tick,byte[] dst){
        Arrays.fill(dst,(byte)0);
        long from=Math.max(tick,begin),to=Math.min(end,tick+dst.length/4);
        if(begin<0||to<=from)return;
        int start=(int)(from%CAPACITY),count=(int)(to-from),n=Math.min(count,CAPACITY-start);
        int out=(int)(from-tick)*4;
        System.arraycopy(ring,start*4,dst,out,n*4);
        if(count>n)System.arraycopy(ring,0,dst,out+n*4,(count-n)*4);
    }
}
