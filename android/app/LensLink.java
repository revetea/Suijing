package cn.suijing.lens;

import java.io.*;
import java.net.*;
import java.security.*;
import java.security.cert.X509Certificate;
import java.util.*;
import javax.net.ssl.*;

final class LensLink implements Runnable {
    static final int PORT=49832;
    static final String[] MODES={"驾驶舱","摄影鼠标","试拍场景","桌面取景","摄影按键","独立","车内","双轴","驾驶 FOV","FOV 试拍","原生无人机","随镜无人机","仅取景","环视","游戏菜单"};
    final DrivingLens lens=new DrivingLens();
    volatile boolean drone,flying,arrowKeys=true,verticalFlip,zoomFlip,approved;
    volatile int selection=12,initial;
    private long zoomUntil,navUntil;
    private int navMask;
    synchronized void navigate(int bit){
        if(!hub()||selection!=14||!enable||bit<0||bit>9||(navUntil!=0&&System.nanoTime()<navUntil+18000000L))return;
        navMask=1<<bit;navUntil=System.nanoTime()+66000000L;
    }
    private int zoomPulse;
    private int stickX,stickForward;
    volatile int flightSpeed;
    volatile boolean nativeFast;
    boolean canFly(){return air()?lens.ready():drone&&flying&&lens.state==9;}
    synchronized void stick(float right,float forward){
        if(!enable||!canFly()){
            stickX=stickForward=0;return;
        }
        stickX=Math.round(127*Math.max(-1,Math.min(1,right)));
        stickForward=Math.round(127*Math.max(-1,Math.min(1,forward)));
    }
    private void clearHeld(){
        stickX=stickForward=keys=0;zoomUntil=navUntil=0;
    }
    boolean hub(){return mode==10;}
    boolean direct(){return hub()||mode==9;}
    boolean hl(){return hub()&&(selection==8||selection==11);}
    boolean air(){return hub()&&selection==11;}
    boolean optical(){return hl()||mode==9;}
    boolean localCrop(){return hub()&&(selection==5||selection==6||selection==7||selection==13);}
    int routeId(){return hub()?selection:mode;}
    synchronized void select(int pick,boolean consent){
        if(!hub()||pick<0||pick>14||pick==2||pick==3||pick==9)return;
        boolean nextHL=pick==8||pick==11;
        if(nextHL&&!consent)return;
        approved=nextHL&&consent;
        selection=pick;drone=pick==10;flying=false;
        optics.free=pick!=5&&pick!=6&&pick!=13;
        optics.wide=optics.free||pick==13;
        center();lens.feedback(7<<24);
    }
    synchronized void zoomKey(boolean in){
        if(!drone||!flying||!enable)return;
        zoomPulse=(in!=zoomFlip)?128:256;
        zoomUntil=System.nanoTime()+75000000L;
    }
    synchronized void arm(boolean on){
        if(!drone)return;
        flying=on&&lens.state==8;center();
    }
    synchronized void steer(boolean arrows,boolean invert){
        arrowKeys=arrows;verticalFlip=invert;center();
    }
    boolean localLens(){return mode==2||mode==5||mode==6||mode==7||direct();}
    String viewName(){return MODES[routeId()];}
    volatile int requestedHeight,sourceWidth,sourceHeight,frameMode;
    volatile long frameTick;
    volatile boolean audioCapable;
    volatile GamePcm recording;
    private int take;
    private final byte[] pcm=new byte[48000];
    boolean gameAudio(){return mode!=2&&mode!=3&&mode!=9;}
    synchronized GamePcm startSound(){
        if(!audioCapable||!gameAudio())return null;
        recording=new GamePcm(++take&7);return recording;
    }
    synchronized void endSound(){recording=null;}
    void readSound(DataInputStream in)throws IOException{
        int flags=in.readUnsignedByte();
        long stamp=in.readLong(),at=in.readLong();int bytes=in.readInt();
        if(stamp<=0||stamp>Long.MAX_VALUE/2||bytes<0||bytes>pcm.length||(bytes&3)!=0||
            (flags&224)!=0||(bytes!=0&&((flags&3)!=2||at<=0||Math.abs(stamp-at)>96000)))throw new IOException("sound frame");
        frameTick=stamp;audioCapable=true;
        if(bytes>0)in.readFully(pcm,0,bytes);
        GamePcm track=recording;
        if(track!=null&&(flags>>2)==track.serial){
            if((flags&3)==3)track.failed=true;
            if(bytes>0)track.receive(at,pcm,bytes);
        }
    }
    volatile float frameYaw,framePitch;
    volatile boolean avc,compat;
    final LensGeometry optics=new LensGeometry();
    volatile int lensFov=55;
    interface Events {
        void pairing(LensLink l,String code,int mode);
        void accepted(LensLink l);
        void frame(LensLink l,int state,int id,byte[] buffer,int count) throws Exception;
        void ended(LensLink l,String why);
    }
    final Events events;
    final String ip;
    final int w,h;
    volatile boolean closed,active;
    volatile int mode,frameHeight,fps,received;
    volatile Socket socket;
    private float dx,dy,zoom=1f,pan;
    private boolean enable=true,reset;
    private int keys;
    private volatile String writeError;
    private Thread sender;
    LensLink(String ip,int width,int height,Events e){this.ip=ip;w=width;h=height;events=e;}
    static boolean validIP(String ip){
        if(ip.equals("127.0.0.1"))return true;
        if(!ip.matches("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))return false;
        String[] parts=ip.split("\\.");
        for(String s:parts)if(Integer.parseInt(s)>255||(s.length()>1&&s.charAt(0)=='0'))return false;
        int a=Integer.parseInt(parts[0]),b=Integer.parseInt(parts[1]);
        return a==10||(a==172&&b>=16&&b<=31)||(a==192&&b==168)||(a==169&&b==254)||(a==100&&b>=64&&b<=127);
    }
    static Map<String,String> find(){
        LinkedHashMap<String,String> ips=new LinkedHashMap<>();
        try(DatagramSocket s=new DatagramSocket()){
            s.setBroadcast(true);s.setSoTimeout(110);
            byte[] discover="SJ-FIND-05".getBytes("US-ASCII");
            Set<InetAddress> targets=new HashSet<>();targets.add(InetAddress.getByName("255.255.255.255"));
            try{
                for(NetworkInterface it: Collections.list(NetworkInterface.getNetworkInterfaces()))
                    for(InterfaceAddress addr:it.getInterfaceAddresses())
                        if(addr.getBroadcast()!=null)targets.add(addr.getBroadcast());
            }catch(Exception ignored){}
            DatagramSocket listen=null;
            try{
                try{listen=new DatagramSocket(PORT+1);listen.setSoTimeout(90);}catch(Exception ignored){}
                for(int n=0;n<12&&ips.size()<16;n++){
                    if(n%3==0)for(InetAddress addr:targets)try{s.send(new DatagramPacket(discover,discover.length,addr,PORT));}catch(IOException ignored){}
                    receive(s,ips);if(listen!=null)receive(listen,ips);
                    if(n>=4&&!ips.isEmpty())break;
                }
            }finally{if(listen!=null)listen.close();}
        }catch(Exception ignored){}
        return ips;
    }
    static void receive(DatagramSocket socket,Map<String,String> ips){
        try{
            DatagramPacket p=new DatagramPacket(new byte[128],128);socket.receive(p);
            String b=new String(p.getData(),0,p.getLength(),"UTF-8");
            String ip=p.getAddress().getHostAddress();
            if(validIP(ip)&&b.startsWith("SJ-HERE-05 ")&&!ip.equals("127.0.0.1")){
                String name=b.substring(11).replaceAll("[^\\p{L}\\p{N}_.-]","");
                ips.put(ip,name.length()==0?"随镜电脑":name.substring(0,Math.min(name.length(),28)));
            }
        }catch(IOException ignored){}
    }
    public synchronized void move(float x,float y){
        if(!active||!enable)return;
        if(localLens()){optics.drag(x,y);return;}dx+=x;dy+=y;
    }
    public synchronized void field(float z,float p){if(direct())return;zoom=z;pan=p;optics.zoom=z;}
    public synchronized void center(){reset=true;dx=dy=0;clearHeld();optics.zero();if(direct())lens.reset();}
    public synchronized void control(boolean value){enable=value;dx=dy=0;clearHeld();if(!value)flying=false;}
    public synchronized void key(int bit,boolean down){
        if(bit<0||bit>=10){clearHeld();return;}
        if(down&&enable)keys|=1<<bit;else keys&=~(1<<bit);
    }
    private synchronized void packet(DataOutputStream out) throws IOException{
        GamePcm takeNow=recording;
        int sound=gameAudio()?8:0;
        if(sound!=0&&takeNow!=null&&!takeNow.failed)sound|=16|(takeNow.serial<<5);
        boolean armed=drone&&flying&&enable;
        boolean active=enable&&(!hub()||selection!=12);
        out.writeByte((active?1:0)|(reset?2:0)|(compat?4:0)|sound);
        out.writeInt(received);out.writeFloat(localLens()?optics.azimuth():dx);out.writeFloat(localLens()?optics.elevation():dy);
        if(direct()){out.writeFloat(lens.target());out.writeFloat(optics.bank());}
        else{out.writeFloat(zoom);out.writeFloat(pan);}
        int quality=requestedHeight==720?4:requestedHeight==2160?3:requestedHeight==1440?2:requestedHeight==1080?1:0;
        out.writeInt(localLens()?((routeId()<<24)|(quality<<16)|(mode<<8)|lens.profile()):keys);
        boolean moving=air()&&active&&approved&&lens.ready();
        int held=active&&(!air()||moving)?keys:0;
        if(drone){
            if(!armed)held=0;
            else{
                held|=System.nanoTime()<zoomUntil?zoomPulse:0;
                if(stickX>32)held|=8;else if(stickX< -32)held|=4;
                if(stickForward>32)held|=1;else if(stickForward< -32)held|=2;
                if((held&63)!=0&&nativeFast)held|=64;
            }
        }
        if(hub()&&selection==14)held=active&&System.nanoTime()<navUntil?navMask:0;
        out.writeShort(held);
        out.writeByte((armed?1:0)|(arrowKeys?2:0)|(verticalFlip?4:0));
        out.writeByte(hl()&&approved?0xa6:0);
        out.writeByte(moving?stickX:0);
        out.writeByte(moving?stickForward:0);
        out.writeByte(moving?flightSpeed:0);
        reset=false;dx=dy=0;
    }
    private void send(final SSLSocket s){
        try{
            DataOutputStream out=new DataOutputStream(new BufferedOutputStream(s.getOutputStream(),64));
            while(!closed&&active){
                packet(out);out.flush();
                Thread.sleep(8);
            }
        }catch(Exception e){if(!closed){writeError="电脑已断开";close();}}
    }
    void close(){
        closed=true;active=false;endSound();
        try{Socket s=socket;if(s!=null)s.close();}catch(IOException ignored){}
    }
    private static String pin(X509Certificate leaf,byte[] nonce)throws Exception{
        MessageDigest md=MessageDigest.getInstance("SHA-256");
        md.update(leaf.getEncoded());
        byte[] sum=md.digest(nonce);
        long num=0;for(int i=0;i<4;i++)num=(num<<8)|(sum[i]&255);
        return String.format(Locale.US,"%06d",num%1000000);
    }
    public void run(){
        String why="连接已结束";
        try{
            if(closed)return;
            Socket raw=new Socket();socket=raw;
            raw.connect(new InetSocketAddress(ip,PORT),5000);
            raw.setTcpNoDelay(true);raw.setSoTimeout(7000);
            // Local, ephemeral identity. The owner verifies the code on both screens before any frame or control.
            SSLContext ctx=SSLContext.getInstance("TLS");
            ctx.init(null,new TrustManager[]{new X509TrustManager(){
                public void checkClientTrusted(X509Certificate[] c,String a)throws java.security.cert.CertificateException{throw new java.security.cert.CertificateException();}
                public void checkServerTrusted(X509Certificate[] c,String a)throws java.security.cert.CertificateException{
                    if(c==null||c.length!=1)throw new java.security.cert.CertificateException();
                    try{c[0].verify(c[0].getPublicKey());}catch(Exception e){throw new java.security.cert.CertificateException(e);}
                }
                public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
            }},new SecureRandom());
            SSLSocket tls=(SSLSocket)ctx.getSocketFactory().createSocket(raw,ip,PORT,true);
            socket=tls;if(closed)return;
            tls.setEnabledProtocols(new String[]{"TLSv1.2"});tls.setSoTimeout(8000);
            tls.startHandshake();
            byte[] nonce=new byte[16];new SecureRandom().nextBytes(nonce);
            X509Certificate leaf=(X509Certificate)tls.getSession().getPeerCertificates()[0];
            String digits=pin(leaf,nonce);
            DataOutputStream out=new DataOutputStream(new BufferedOutputStream(tls.getOutputStream()));
            DataInputStream in=new DataInputStream(new BufferedInputStream(tls.getInputStream(),65536));
            out.writeBytes("SJLENS08");out.write(nonce);out.writeInt(w);out.writeInt(h);out.flush();
            mode=in.readUnsignedByte();frameHeight=in.readUnsignedShort();fps=in.readUnsignedByte();lensFov=in.readUnsignedByte();initial=in.readUnsignedByte();
            if(mode>=MODES.length||initial>=MODES.length||(frameHeight!=720&&frameHeight!=1080&&frameHeight!=1440&&frameHeight!=2160)||fps<24||fps>120)throw new IOException("protocol");
            requestedHeight=frameHeight;frameMode=mode;
            optics.live=localLens();optics.free=mode==7||mode==2||direct();optics.wide=optics.free;
            if(direct())lens.start(lensFov);
            if(hub())select(initial==8?12:initial,false);
            events.pairing(this,digits,hub()?initial:mode);tls.setSoTimeout(45000);
            if(in.readUnsignedByte()!=1){why="配对未获确认或已超时";return;}
            tls.setSoTimeout(12000);active=true;
            sender=new Thread(()->send(tls),"sj-pose");sender.setDaemon(true);sender.start();
            events.accepted(this);
            byte[] buf=new byte[200000];
            while(!closed){
                int id=in.readInt(),n=in.readInt(),status=in.readUnsignedByte();int aux=in.readInt();
                sourceWidth=in.readUnsignedShort();sourceHeight=in.readUnsignedShort();
                int newHeight=in.readUnsignedShort();
                if(newHeight!=720&&newHeight!=1080&&newHeight!=1440&&newHeight!=2160)throw new IOException("resolution");
                frameHeight=newHeight;
                if((status&64)!=0)readSound(in);
                else{frameTick=0;if(audioCapable)throw new IOException("missing sound header");}
                frameMode=(status>>2)&15;avc=(status&128)!=0;status&=3;
                if(hub()){
                    synchronized(this){
                        int code=aux>>>24;
                        if(status!=0){flying=false;clearHeld();lens.feedback(0);}
                        else if(frameMode!=selection){
                            lens.feedback(frameMode==12&&code==11?11<<24:7<<24);
                        }else if(localCrop()){
                            frameYaw=(short)(aux>>>16)/100f;framePitch=(short)aux/100f;
                            lens.feedback(12<<24);
                        }else{
                            if(drone&&(code==10||code==11)){flying=false;clearHeld();}
                            if(air()&&code!=2)clearHeld();
                            lens.feedback(aux);
                        }
                    }
                }else if(direct()){
                    if(frameMode!=mode)throw new IOException("lens mode");
                    lens.feedback(status==0?aux:0);
                }else if(optics.live){frameYaw=(short)(aux>>>16)/100f;framePitch=(short)aux/100f;}
                if(n<0||n>4000000||id<=received||status>2||(status==0&&n<(avc?4:40)))throw new IOException("frame");
                if(n>buf.length)buf=new byte[n];
                in.readFully(buf,0,n);events.frame(this,status,id,buf,n);received=id;
            }
        }catch(SocketTimeoutException e){why=active?"画面超时，请检查网络":"连接超时，请检查地址和专用网络防火墙";}
        catch(ConnectException e){why="电脑没有响应，请确认已点「开始等待」";}
        catch(SSLException e){why="安全连接中断，请检查两端版本并重试";}
        catch(Exception e){why=active?"连接已断开":"连接未完成，请检查同一 Wi-Fi 和电脑地址";}
        finally{
            if(writeError!=null)why=writeError;
            close();events.ended(this,why);
        }
    }
}
