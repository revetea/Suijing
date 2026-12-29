package cn.suijing.lens;

import android.graphics.*;
import android.media.*;
import android.opengl.*;
import android.os.*;
import android.view.*;
import java.io.*;
import java.nio.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import java.util.concurrent.locks.LockSupport;

// Display and recording share the same external decoder texture and homography.
// No readback or Bitmap allocations on the live H.264 path. Only stills are read back.
final class GpuView implements Runnable {
    final MainActivity.Camera camera;
    final LensLink link;
    final Album album;
    final MainActivity app;
    static final int EXT=GLES11Ext.GL_TEXTURE_EXTERNAL_OES;
    EGLDisplay display;
    EGLConfig config;
    EGLContext ctx;
    EGLSurface preview,encoder;
    int ext,jpg,videoShader,imageShader,screenW,screenH;
    SurfaceTexture stream;
    Surface input;
    final AtomicBoolean fresh=new AtomicBoolean();
    final float[] st=new float[16],identity=new float[16],corners=new float[8],m=new float[9],column=new float[9];
    final float[] menuRay={1,0,0,0,1,0,0,0,1};
    final float[] rect={0,0,1,0,1,1,0,1};
    final android.graphics.Matrix project=new android.graphics.Matrix();
    final FloatBuffer vertices=ByteBuffer.allocateDirect(32).order(ByteOrder.nativeOrder()).asFloatBuffer();
    final Object lock=new Object();
    static final class Packet {byte[] data;int id,len,height,mode;long tick;float yaw,pitch;}
    static final class Pose {int id,height,mode;long tick;float yaw,pitch;}
    final Pose[] poses=new Pose[128];
    final ArrayBlockingQueue<Packet> queue=new ArrayBlockingQueue<>(4),pool=new ArrayBlockingQueue<>(6);
    volatile boolean active=true,available;
    volatile int released,cut=-1;
    volatile boolean hasJpeg;
    volatile float jpegYaw,jpegPitch;
    Bitmap jpeg,old;
    int width,height,lastId,photoW,photoH;
    double yaw,pitch;
    long nextRec,previous,epoch,shownTick,jpegTick;
    Album.Film warm;
    int warmFps,warmFrames;
    long warmAfter;
    Thread worker;
    GpuView(MainActivity app,MainActivity.Camera camera){
        this.camera=camera;this.app=app;this.album=app.album;link=camera.link;
        width=link.frameHeight*16/9;height=link.frameHeight;
        for(int i=0;i<poses.length;i++)poses[i]=new Pose();
        vertices.put(new float[]{-1,-1,1,-1,-1,1,1,1}).position(0);
        android.opengl.Matrix.setIdentityM(identity,0);
    }
    void post(String s){camera.ui(()->app.say(s));}
    void failover(String msg){if(!link.compat){link.compat=true;post(msg);}}
    void pause(int id){cut=id;available=false;fresh.set(false);hasJpeg=false;}
    void accept(int id,byte[] data,int n)throws Exception{
        if(link.avc){
            if(link.compat)return;
            Packet p=pool.poll();if(p==null)p=new Packet();
            if(p.data==null||p.data.length<n)p.data=new byte[Math.max(131072,n)];
            p.id=id;p.tick=link.frameTick;p.len=n;p.yaw=link.frameYaw;p.pitch=link.framePitch;p.height=link.frameHeight;p.mode=link.frameMode;
            System.arraycopy(data,0,p.data,0,n);
            if(!queue.offer(p,1200,TimeUnit.MILLISECONDS))failover("视频解码等待过长，已切换兼容模式");
        }else{
            synchronized(lock){
                BitmapFactory.Options opt=camera.opts;
                opt.inBitmap=old!=null&&old.getHeight()==link.frameHeight?old:null;
                BitmapFactory.Options peek=new BitmapFactory.Options();peek.inJustDecodeBounds=true;
                BitmapFactory.decodeByteArray(data,0,n,peek);
                if(peek.outWidth!=link.frameHeight*16/9||peek.outHeight!=link.frameHeight)throw new IOException("dimensions");
                Bitmap b=BitmapFactory.decodeByteArray(data,0,n,opt);
                if(b==null)throw new IOException("JPEG");
                old=jpeg;jpeg=b;jpegTick=link.frameTick;jpegPitch=link.framePitch;jpegYaw=link.frameYaw;hasJpeg=true;
            }
        }
    }
    static ByteBuffer nal(byte[] data,int length,int type){
        int from=-1;
        for(int i=0;i+4<length;i++){
            if(data[i]!=0||data[i+1]!=0)continue;
            int j=data[i+2]==1?i+3:(data[i+2]==0&&data[i+3]==1?i+4:0);
            if(j==0)continue;
            if(from>=0){
                ByteBuffer b=ByteBuffer.allocate(i-from+4);b.putInt(1).put(data,from,i-from);b.flip();return b;
            }
            if((data[j]&31)==type)from=j;
            i=j;
        }
        return null;
    }
    void decode(){
        MediaCodec dec=null;
        try{
            MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
            Packet packet=null;
            int queued=0,rendered=0,decH=0;
            while(active&&camera.rendering&&!link.compat){
                if(packet==null)packet=queue.poll(dec==null?30:1,TimeUnit.MILLISECONDS);
                if(packet!=null&&dec!=null&&packet.height!=decH){
                    dec.stop();dec.release();dec=null;queued=rendered=0;
                }
                if(dec==null){
                    if(packet==null)continue;
                    ByteBuffer sps=nal(packet.data,packet.len,7),pps=nal(packet.data,packet.len,8);
                    if(sps==null||pps==null){pool.offer(packet);packet=null;continue;}
                    decH=packet.height;int decW=decH*16/9;
                    stream.setDefaultBufferSize(decW,decH);
                    MediaFormat fmt=MediaFormat.createVideoFormat("video/avc",decW,decH);
                    fmt.setByteBuffer("csd-0",sps);fmt.setByteBuffer("csd-1",pps);
                    fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,Math.max(1500000,decW*decH/2));
                    fmt.setInteger(MediaFormat.KEY_PRIORITY,0);
                    fmt.setInteger(MediaFormat.KEY_FRAME_RATE,link.fps);
                    dec=MediaCodec.createDecoderByType("video/avc");
                    if(Build.VERSION.SDK_INT>=30&&dec.getCodecInfo().getCapabilitiesForType("video/avc").isFeatureSupported("low-latency"))
                        fmt.setInteger(MediaFormat.KEY_LOW_LATENCY,1);
                    dec.configure(fmt,input,null,0);dec.start();
                }
                if(packet!=null){
                    int idx=dec.dequeueInputBuffer(800);
                    if(idx>=0){
                        ByteBuffer buf=dec.getInputBuffer(idx);buf.clear();buf.put(packet.data,0,packet.len);
                        int id=packet.id;
                        synchronized(poses){Pose p=poses[id&127];p.id=id;p.tick=packet.tick;p.yaw=packet.yaw;p.pitch=packet.pitch;p.height=packet.height;p.mode=packet.mode;}
                        dec.queueInputBuffer(idx,0,packet.len,id*1000000L/link.fps,0);
                        pool.offer(packet);packet=null;queued++;
                    }
                }
                for(int n=0;n<8;n++){
                    int out=dec.dequeueOutputBuffer(info,n==0?600:0);
                    if(out==MediaCodec.INFO_TRY_AGAIN_LATER)break;
                    if(out<0)continue;
                    int id=(int)((info.presentationTimeUs*link.fps+500000L)/1000000L);
                    boolean use=id>cut&&info.size>0;
                    if(use){released=id;rendered++;}
                    dec.releaseOutputBuffer(out,use);
                }
                if(queued>35&&rendered==0&&cut<0)throw new IOException("decoder");
            }
        }catch(InterruptedException ignored){}
        catch(Exception ex){if(active)failover("手机切换至兼容解码");}
        finally{if(dec!=null){try{dec.stop();}catch(Exception ignored){}dec.release();}}
    }
    static void require(boolean ok){if(!ok)throw new IllegalStateException("display");}
    int compile(int type,String text){
        int shader=GLES20.glCreateShader(type);GLES20.glShaderSource(shader,text);GLES20.glCompileShader(shader);
        int[] ok={0};GLES20.glGetShaderiv(shader,GLES20.GL_COMPILE_STATUS,ok,0);require(ok[0]!=0);
        return shader;
    }
    int program(boolean external){
        int vs=compile(GLES20.GL_VERTEX_SHADER,
            "attribute vec2 pos;uniform int viewMode;varying highp vec2 coord;void main(){gl_Position=vec4(pos,0.,1.);vec2 u=pos*.5+.5;coord=viewMode==1?u.yx:(viewMode==2?u:vec2(u.x,1.-u.y));}");
        int fs=compile(GLES20.GL_FRAGMENT_SHADER,
            (external?"#extension GL_OES_EGL_image_external : require\n":"")+"precision highp float;varying highp vec2 coord;uniform mat3 ray;uniform mat4 trans;uniform "+
            (external?"samplerExternalOES":"sampler2D")+" tex;uniform vec2 pixel;uniform float sharp;void main(){vec3 p=ray*vec3(coord,1.);vec2 uv=p.xy/p.z;"+
            (external?"uv.y=1.-uv.y;":"")+"vec2 tc=(trans*vec4(uv,0.,1.)).xy;vec3 c=texture2D(tex,tc).rgb;"+
            "vec2 x=vec2(pixel.x,0.);vec2 y=vec2(0.,pixel.y);vec3 b=.25*(texture2D(tex,tc+x).rgb+texture2D(tex,tc-x).rgb+texture2D(tex,tc+y).rgb+texture2D(tex,tc-y).rgb);"+
            "float d=dot(c-b,vec3(.2126,.7152,.0722));float s=clamp(d*sharp,-.052,.052)*smoothstep(.002,.017,abs(d));gl_FragColor=vec4(clamp(c+s,0.,1.),1.);}");
        int program=GLES20.glCreateProgram();GLES20.glAttachShader(program,vs);GLES20.glAttachShader(program,fs);
        GLES20.glBindAttribLocation(program,0,"pos");GLES20.glLinkProgram(program);
        int[] ok={0};GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,ok,0);require(ok[0]!=0);
        GLES20.glDeleteShader(vs);GLES20.glDeleteShader(fs);return program;
    }
    int texture(int target){
        int[] one=new int[1];GLES20.glGenTextures(1,one,0);GLES20.glBindTexture(target,one[0]);
        GLES20.glTexParameteri(target,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
        GLES20.glTexParameteri(target,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
        GLES20.glTexParameteri(target,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
        GLES20.glTexParameteri(target,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);return one[0];
    }
    EGLSurface target(Surface surface){
        EGLSurface s=EGL14.eglCreateWindowSurface(display,config,surface,new int[]{EGL14.EGL_NONE},0);
        require(s!=null&&s!=EGL14.EGL_NO_SURFACE);return s;
    }
    void use(EGLSurface s){require(EGL14.eglMakeCurrent(display,s,s,ctx));}
    void prepare(){
        display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);int[] count={0};
        require(EGL14.eglInitialize(display,count,0,count,0));
        int[] attr={EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT,EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,
           EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT|EGL14.EGL_PBUFFER_BIT,0x3142,1,EGL14.EGL_NONE};
        EGLConfig[] cc=new EGLConfig[1];require(EGL14.eglChooseConfig(display,attr,0,cc,0,1,count,0)&&count[0]>0);
        config=cc[0];ctx=EGL14.eglCreateContext(display,config,EGL14.EGL_NO_CONTEXT,new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE},0);
        Surface surface=camera.holder.getSurface();
        if(Build.VERSION.SDK_INT>=30)try{surface.setFrameRate(Math.max(60,link.fps),Surface.FRAME_RATE_COMPATIBILITY_DEFAULT);}catch(Exception ignored){}
        preview=target(surface);use(preview);
        EGL14.eglQuerySurface(display,preview,EGL14.EGL_WIDTH,count,0);screenW=count[0];
        EGL14.eglQuerySurface(display,preview,EGL14.EGL_HEIGHT,count,0);screenH=count[0];
        videoShader=program(true);imageShader=program(false);
        ext=texture(EXT);jpg=texture(GLES20.GL_TEXTURE_2D);
        stream=new SurfaceTexture(ext);stream.setDefaultBufferSize(width,height);
        stream.setOnFrameAvailableListener(t->fresh.set(true),app.main);input=new Surface(stream);
        worker=new Thread(this::decode,"sj-decoder");worker.start();
    }
    boolean external;
    void newest(){
        if(hasJpeg){
            synchronized(lock){
                if(jpeg!=null){
                    width=jpeg.getWidth();height=jpeg.getHeight();
                    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,jpg);GLUtils.texImage2D(GLES20.GL_TEXTURE_2D,0,jpeg,0);
                    yaw=jpegYaw;pitch=jpegPitch;shownTick=jpegTick;external=false;available=true;
                }
                hasJpeg=false;
            }
        }else if(fresh.getAndSet(false)&&link.avc){
            stream.updateTexImage();stream.getTransformMatrix(st);
            int id=(int)Math.round(stream.getTimestamp()*link.fps/1e9);
            if(id<=0||Math.abs(id-released)>24)id=released;
            if(id<=cut||id<lastId)return;
            synchronized(poses){
                Pose pose=poses[id&127];if(pose.id!=id||pose.mode!=link.routeId())return;
                height=pose.height;width=height*16/9;
                yaw=pose.yaw;pitch=pose.pitch;shownTick=pose.tick;
            }
            external=true;available=true;lastId=id;
        }
    }
    boolean geometry(long now){
        LensGeometry g=link.optics;
        if(link.direct()&&!link.localCrop()){
            DrivingLens.frame(width,height,corners);
        }else{
            synchronized(g){
                g.driveYaw=Math.toRadians(yaw);g.drivePitch=Math.toRadians(pitch);
                g.advance(now);
                if(!g.compute(width,height,9,16,link.lensFov,corners))return false;
            }
            for(int i=0;i<8;i+=2){corners[i]/=width;corners[i+1]/=height;}
        }
        if(!project.setPolyToPoly(rect,0,corners,0,4))return false;
        project.getValues(m);
        for(int i=0;i<3;i++)for(int j=0;j<3;j++)column[i*3+j]=m[j*3+i];
        return true;
    }
    void draw(int w,int h,int mode){
        boolean menu=mode==0&&link.hub()&&link.selection==14;
        if(menu){
            GLES20.glClearColor(0,0,0,1);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
            int fh=Math.min(h,w*9/16);
            GLES20.glViewport(0,(h-fh)/2,w,fh);
        }else GLES20.glViewport(0,0,w,h);
        int p=external?videoShader:imageShader;
        GLES20.glUseProgram(p);GLES20.glActiveTexture(GLES20.GL_TEXTURE0);
        GLES20.glBindTexture(external?EXT:GLES20.GL_TEXTURE_2D,external?ext:jpg);
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p,"tex"),0);
        GLES20.glUniform2f(GLES20.glGetUniformLocation(p,"pixel"),1f/width,1f/height);
        GLES20.glUniform1f(GLES20.glGetUniformLocation(p,"sharp"),Math.min(.87f,.32f+.21f*link.optics.zoom));
        GLES20.glUniform1i(GLES20.glGetUniformLocation(p,"viewMode"),mode);
        GLES20.glUniformMatrix4fv(GLES20.glGetUniformLocation(p,"trans"),1,false,external?st:identity,0);
        GLES20.glUniformMatrix3fv(GLES20.glGetUniformLocation(p,"ray"),1,false,menu?menuRay:column,0);
        vertices.position(0);GLES20.glEnableVertexAttribArray(0);GLES20.glVertexAttribPointer(0,2,GLES20.GL_FLOAT,false,0,vertices);
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);
    }
    void photo(){
        int w=camera.output,h=w*16/9;
        EGLSurface tmp=EGL14.eglCreatePbufferSurface(display,config,new int[]{EGL14.EGL_WIDTH,w,EGL14.EGL_HEIGHT,h,EGL14.EGL_NONE},0);
        try{
            use(tmp);draw(w,h,2);
            ByteBuffer raw=ByteBuffer.allocateDirect(w*h*4).order(ByteOrder.nativeOrder());
            GLES20.glReadPixels(0,0,w,h,GLES20.GL_RGBA,GLES20.GL_UNSIGNED_BYTE,raw);
            require(GLES20.glGetError()==GLES20.GL_NO_ERROR);
            new Thread(()->{
                Bitmap pic=null;
                try{
                    pic=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);raw.position(0);pic.copyPixelsFromBuffer(raw);
                    ByteArrayOutputStream out=new ByteArrayOutputStream();
                    if(!pic.compress(Bitmap.CompressFormat.JPEG,96,out))throw new IOException();
                    album.photo(out.toByteArray());post("照片已保存 · "+w+" × "+h);
                }catch(Exception e){post("照片保存失败");}
                finally{if(pic!=null)pic.recycle();}
            },"sj-save").start();
        }catch(Exception ex){post("请降低照片分辨率后重试");}
        finally{use(preview);EGL14.eglDestroySurface(display,tmp);}
    }
    void cancelWarm(){
        if(warm==null)return;
        if(encoder!=null){use(preview);EGL14.eglDestroySurface(display,encoder);encoder=null;}
        warm.cancelSetup();warm=null;warmFrames=0;
    }
    void prepareFilm(){
        if(warm!=null&&(!app.movie||warm.h!=camera.output||warmFps!=camera.recordFps))cancelWarm();
        if(!app.movie||!available||camera.record||camera.film!=null||System.nanoTime()<warmAfter)return;
        try{
            if(warm==null){
                int w=camera.output;warmFps=camera.recordFps;
                warm=album.new Film(w,w*16/9,warmFps,true);
                encoder=target(warm.input);
            }
            // Only clear buffers. No live image is sent to the encoder or file before the shutter.
            if(warmFrames<5){
                use(encoder);GLES20.glClearColor(0,0,0,1);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);
                require(EGLExt.eglPresentationTimeANDROID(display,encoder,(warmFrames+1)*1000000000L/warmFps));
                require(EGL14.eglSwapBuffers(display,encoder));use(preview);warmFrames++;
            }
        }catch(Exception e){use(preview);cancelWarm();warmAfter=System.nanoTime()+10000000000L;}
    }
    void finish(){
        cancelWarm();
        if(encoder!=null){use(preview);EGL14.eglDestroySurface(display,encoder);encoder=null;}
        camera.stopFilm();nextRec=0;
    }
    void record(long now){
        if(!camera.record||now<nextRec)return;
        try{
            if(camera.film==null){
                int w=camera.output;
                if(warm!=null&&(warm.h!=w||warmFps!=camera.recordFps))cancelWarm();
                if(warm!=null){
                    camera.film=warm;warm=null;
                    if(warmFrames>0)camera.film.afterWarmup();
                    warmFrames=0;
                }else{
                    camera.film=album.new Film(w,w*16/9,camera.recordFps,true);
                    encoder=target(camera.film.input);
                }
                camera.film.startFile(true);
                camera.film.sound(camera.takeSound,shownTick);
                epoch=now=System.nanoTime();previous=-1000000L;
            }
            Album.Film film=camera.film;
            film.pull(false);use(encoder);draw(film.w,film.h,1);
            previous=Math.max(previous+1000000L,now-epoch);
            require(EGLExt.eglPresentationTimeANDROID(display,encoder,previous+film.firstRealUs*1000L));
            require(EGL14.eglSwapBuffers(display,encoder));use(preview);
            long step=1000000000L/camera.recordFps;
            nextRec=nextRec==0?now+step:Math.max(nextRec+step,now+step/2);
        }catch(Exception e){
            camera.stopRecording();use(preview);finish();
            camera.ui(()->{app.updateKeys();app.say("录像未完成，请试 1080p 或 30 帧");});
        }
    }
    void shutdown(){
        active=false;
        if(worker!=null){worker.interrupt();try{worker.join(1200);}catch(Exception ignored){}}
        if(input!=null)input.release();
        if(stream!=null)stream.release();
        if(display!=null&&display!=EGL14.EGL_NO_DISPLAY){
            EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);
            if(preview!=null)EGL14.eglDestroySurface(display,preview);
            if(ctx!=null)EGL14.eglDestroyContext(display,ctx);
            EGL14.eglReleaseThread();EGL14.eglTerminate(display);
        }
    }
    public void run(){
        try{
            while(camera.rendering&&(camera.holder==null||!camera.holder.getSurface().isValid()))SystemClock.sleep(5);
            if(!camera.rendering)return;
            prepare();
            android.os.Process.setThreadPriority(android.os.Process.THREAD_PRIORITY_DISPLAY);
            boolean clear=true;
            long step=1000000000L/Math.max(60,link.fps),due=0;
            while(camera.rendering&&camera.holder!=null&&app.current==camera){
                if(!camera.record&&(camera.film!=null||camera.saving))finish();
                newest();
                prepareFilm();
                long now=System.nanoTime();
                if(available&&geometry(now)){
                    clear=true;draw(screenW,screenH,0);require(EGL14.eglSwapBuffers(display,preview));
                    if(camera.shoot.getAndSet(false))photo();
                    record(now);
                }else if(clear){
                    GLES20.glClearColor(0,0,0,1);GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT);EGL14.eglSwapBuffers(display,preview);clear=false;
                }
                due=Math.max(now-step/3,due)+step;long wait=due-System.nanoTime();
                if(wait>0)LockSupport.parkNanos(wait);
            }
        }catch(Exception e){
            if(camera.rendering&&app.current==camera){
                android.util.Log.w("SuijingGpu","preview",e);post("取景已中断，重新连接后再试");link.close();
            }
        }finally{try{finish();}finally{shutdown();}}
    }
}
