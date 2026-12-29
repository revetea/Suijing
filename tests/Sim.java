package cn.suijing.lens;
import java.nio.file.*;
import java.util.function.*;
public final class Sim implements LensLink.Events {
    String path; volatile boolean connected,done,closing;int frames; volatile boolean waited,exterior;
    LensLink l;
    public void pairing(LensLink l,String code,int mode){try{Files.write(Paths.get(path),code.getBytes());}catch(Exception e){throw new AssertionError(e);}}
    public void accepted(LensLink l){connected=true;}
    public void frame(LensLink l,int state,int id,byte[] data,int n){if(n>0)frames++;if(l.selection==11&&(l.lens.state==13||l.lens.state==14))waited=true;if(l.selection==11&&l.lens.ready())exterior=true;}
    public void ended(LensLink l,String why){done=true;if(!closing)System.out.println(why);}
    void await(BooleanSupplier condition)throws Exception{
        long t=System.nanoTime();
        while(!condition.getAsBoolean()){
            if(done||System.nanoTime()-t>15_000_000_000L)throw new AssertionError("wanted "+l.selection+" got "+l.frameMode+" code "+l.lens.state+" frames="+frames);
            Thread.sleep(12);
        }
    }
    void pick(int m,int code)throws Exception{
        l.select(m,true);
        await(()->l.frameMode==m&&l.lens.state==code);
        System.out.println("ok "+m+" state "+l.lens.state);
    }
    void run()throws Exception{
        l=new LensLink("127.0.0.1",1440,3200,this);
        Thread worker=new Thread(l);worker.start();
        try{
            await(()->connected&&l.lens.state==8);l.select(11,false);
            if(l.selection==11)throw new AssertionError("no permission");
            l.arm(true);await(()->l.lens.state==9);
            l.stick(1,1);Thread.sleep(190);l.stick(0,0);Thread.sleep(60);
            l.zoomKey(true);Thread.sleep(145);l.zoomKey(false);Thread.sleep(145);
            l.arm(false);pick(14,12);l.navigate(1);Thread.sleep(145);l.navigate(8);Thread.sleep(145);l.navigate(9);Thread.sleep(145);
            pick(11,2);
            float base=l.lens.target();
            l.lens.multiply(2);if(l.lens.target()>=base)throw new AssertionError("pinch out");
            l.lens.multiply(.5);if(Math.abs(l.lens.target()-base)>.01)throw new AssertionError("pinch in");
            if(!waited||!exterior)throw new AssertionError("reported ready with no switch");
            l.stick(0,1);l.lens.slide(-220,1000);Thread.sleep(470);l.stick(0,0);
            l.key(4,true);l.stick(1,0);Thread.sleep(440);l.stick(0,0);l.key(4,false);
            l.lens.slide(440,1000);Thread.sleep(620);
            l.center();Thread.sleep(300);
            pick(8,2);l.lens.configure(1);await(()->l.lens.confirmed==1);
            pick(12,5);pick(5,12);pick(6,12);pick(13,12);pick(7,12);pick(0,12);pick(1,12);pick(4,12);
            pick(11,2);l.flightSpeed=2;l.stick(0,-1);Thread.sleep(360);l.stick(0,0);Thread.sleep(250);pick(10,8);
            System.out.println("PASS single TLS session frames "+frames);
        }finally{closing=true;l.close();worker.join(1000);}
    }
    public static void main(String[] args)throws Exception{Sim t=new Sim();t.path=args[0];t.run();}
}
