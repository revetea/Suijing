package cn.suijing.lens;

import android.content.*;
import android.graphics.Bitmap;
import android.media.*;
import android.net.Uri;
import android.opengl.*;
import android.os.ParcelFileDescriptor;
import android.provider.MediaStore;
import android.view.Surface;
import java.io.*;
import java.nio.*;
import java.text.SimpleDateFormat;
import java.util.*;

final class Album {
    private final ContentResolver cr;
    Album(Context c){cr=c.getApplicationContext().getContentResolver();}
    private Uri newEntry(boolean video)throws IOException{
        String stamp=new SimpleDateFormat("yyyyMMdd_HHmmss_SSS",Locale.US).format(new Date());
        ContentValues v=new ContentValues();
        v.put(MediaStore.MediaColumns.DISPLAY_NAME,"SJ_"+stamp+(video?".mp4":".jpg"));
        v.put(MediaStore.MediaColumns.MIME_TYPE,video?"video/mp4":"image/jpeg");
        v.put(MediaStore.MediaColumns.RELATIVE_PATH,"DCIM/Suijing");
        v.put(MediaStore.MediaColumns.IS_PENDING,1);
        Uri u=cr.insert(video?MediaStore.Video.Media.EXTERNAL_CONTENT_URI:MediaStore.Images.Media.EXTERNAL_CONTENT_URI,v);
        if(u==null)throw new IOException("MediaStore");
        return u;
    }
    private void finish(Uri u)throws IOException{
        ContentValues v=new ContentValues();v.put(MediaStore.MediaColumns.IS_PENDING,0);
        if(cr.update(u,v,null,null)!=1)throw new IOException("update");
    }
    private void discard(Uri u){if(u!=null)try{cr.delete(u,null,null);}catch(Exception ignored){}}
    void photo(byte[] jpg)throws IOException{
        Uri uri=newEntry(false);
        try{
            try(OutputStream s=cr.openOutputStream(uri,"w")){if(s==null)throw new IOException();s.write(jpg);}
            finish(uri);
        }catch(Exception ex){discard(uri);throw new IOException(ex);}
    }
    final class Film {
        Uri uri;
        ParcelFileDescriptor fd;
        MediaCodec codec;
        MediaMuxer mux;
        boolean started,done;
        Surface input;
        int track=-1,frames,w,h;
        long startNs=-1,previous=-1;
        long firstRealUs,firstSavedUs=-1,lastUs;
        int frameIntervalUs;
        GamePcm gameSound;
        long firstTick;
        GameTrack audio;
        boolean audioOK;
        void sound(GamePcm source,long tick){
            if(source==null)return;
            if(tick<=0){source.failed=true;return;}
            gameSound=source;firstTick=tick;
        }
        void muxSound(boolean finish){
            if(audio==null)return;
            try{
                audio.pump(lastUs+frameIntervalUs,finish);
                if(finish)audioOK=audio.written>0&&gameSound.signal&&!gameSound.failed;
            }catch(Exception error){
                gameSound.failed=true;audio.close();audio=null;
            }
        }
        final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
        EGLDisplay display=EGL14.EGL_NO_DISPLAY;
        EGLContext context=EGL14.EGL_NO_CONTEXT;
        EGLSurface surface=EGL14.EGL_NO_SURFACE;
        FloatBuffer quad;
        int texture,program;
        void startFile(boolean portrait)throws IOException{
            try{
                uri=newEntry(true);
                fd=cr.openFileDescriptor(uri,"rw");if(fd==null)throw new IOException();
                mux=new MediaMuxer(fd.getFileDescriptor(),MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
                if(portrait)mux.setOrientationHint(90);
            }catch(Exception ex){discard(uri);throw new IOException(ex);}
        }
        void cancelSetup(){dispose();discard(uri);}
        void afterWarmup(){
            firstRealUs=1000000L;
            android.os.Bundle key=new android.os.Bundle();
            key.putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME,0);
            codec.setParameters(key);
        }
        Film(int width,int height,int fps)throws IOException{this(width,height,fps,false);}
        Film(int width,int height,int fps,boolean external)throws IOException{
            try{
                w=external?height:(width+8)/16*16;h=external?width:(height+8)/16*16;
                frameIntervalUs=1000000/Math.max(24,Math.min(60,fps));
                if(!external)startFile(false);
                MediaFormat fmt=MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC,w,h);
                fmt.setInteger(MediaFormat.KEY_COLOR_FORMAT,MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
                fmt.setInteger(MediaFormat.KEY_BIT_RATE,(int)Math.min(72000000L,Math.max(4000000L,(long)w*h*(fps>=50?10:7))));
                fmt.setInteger(MediaFormat.KEY_PRIORITY,0);
                fmt.setInteger(MediaFormat.KEY_FRAME_RATE,Math.max(24,Math.min(60,fps)));
                fmt.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL,1);
                codec=VideoProfiles.encoder(fmt,w,h,fps);
                input=codec.createInputSurface();codec.start();
                if(!external)glSetup();
            }catch(Exception e){dispose();discard(uri);throw new IOException(e);}
        }
        void require(boolean ok){if(!ok)throw new IllegalStateException("video surface");}
        int shader(int type,String src){
            int s=GLES20.glCreateShader(type);GLES20.glShaderSource(s,src);GLES20.glCompileShader(s);
            int[] ok=new int[1];GLES20.glGetShaderiv(s,GLES20.GL_COMPILE_STATUS,ok,0);
            require(ok[0]!=0);return s;
        }
        void glSetup(){
            display=EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY);
            int[] temp=new int[2];require(EGL14.eglInitialize(display,temp,0,temp,1));
            int[] attr={EGL14.EGL_RENDERABLE_TYPE,EGL14.EGL_OPENGL_ES2_BIT,EGL14.EGL_RED_SIZE,8,EGL14.EGL_GREEN_SIZE,8,EGL14.EGL_BLUE_SIZE,8,EGL14.EGL_SURFACE_TYPE,EGL14.EGL_WINDOW_BIT,0x3142,1,EGL14.EGL_NONE};
            EGLConfig[] configs=new EGLConfig[1];
            require(EGL14.eglChooseConfig(display,attr,0,configs,0,1,temp,0)&&temp[0]>0);
            context=EGL14.eglCreateContext(display,configs[0],EGL14.EGL_NO_CONTEXT,new int[]{EGL14.EGL_CONTEXT_CLIENT_VERSION,2,EGL14.EGL_NONE},0);
            surface=EGL14.eglCreateWindowSurface(display,configs[0],input,new int[]{EGL14.EGL_NONE},0);
            require(EGL14.eglMakeCurrent(display,surface,surface,context));
            program=GLES20.glCreateProgram();
            int vs=shader(GLES20.GL_VERTEX_SHADER,"attribute vec4 coord; varying vec2 uv; void main(){gl_Position=vec4(coord.xy,0.0,1.0);uv=coord.zw;}");
            int fs=shader(GLES20.GL_FRAGMENT_SHADER,"precision mediump float; varying vec2 uv; uniform sampler2D frame; void main(){gl_FragColor=texture2D(frame,uv);}");
            GLES20.glAttachShader(program,vs);GLES20.glAttachShader(program,fs);
            GLES20.glBindAttribLocation(program,0,"coord");GLES20.glLinkProgram(program);
            GLES20.glGetProgramiv(program,GLES20.GL_LINK_STATUS,temp,0);require(temp[0]!=0);
            GLES20.glDeleteShader(vs);GLES20.glDeleteShader(fs);
            GLES20.glUseProgram(program);GLES20.glViewport(0,0,w,h);
            quad=ByteBuffer.allocateDirect(64).order(ByteOrder.nativeOrder()).asFloatBuffer();
            quad.put(new float[]{-1,1,0,0,-1,-1,0,1,1,1,1,0,1,-1,1,1});quad.position(0);
            GLES20.glEnableVertexAttribArray(0);GLES20.glVertexAttribPointer(0,4,GLES20.GL_FLOAT,false,0,quad);
            GLES20.glGenTextures(1,temp,0);texture=temp[0];GLES20.glBindTexture(GLES20.GL_TEXTURE_2D,texture);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MIN_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_MAG_FILTER,GLES20.GL_LINEAR);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_S,GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D,GLES20.GL_TEXTURE_WRAP_T,GLES20.GL_CLAMP_TO_EDGE);
            GLES20.glUniform1i(GLES20.glGetUniformLocation(program,"frame"),0);
        }
        void push(Bitmap bitmap)throws IOException{
            pull(false);
            if(previous<0)GLUtils.texImage2D(GLES20.GL_TEXTURE_2D,0,bitmap,0);
            else GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D,0,0,0,bitmap);
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP,0,4);
            require(GLES20.glGetError()==GLES20.GL_NO_ERROR);
            long now=System.nanoTime();if(startNs<0)startNs=now;
            previous=Math.max(previous+1000000,now-startNs);
            require(EGLExt.eglPresentationTimeANDROID(display,surface,previous));
            require(EGL14.eglSwapBuffers(display,surface));
        }
        void pull(boolean end)throws IOException{
            long until=System.nanoTime()+3000000000L;
            while(true){
                int idx=codec.dequeueOutputBuffer(info,end?10000:0);
                if(idx==MediaCodec.INFO_TRY_AGAIN_LATER){
                    if(!end)return;
                    if(System.nanoTime()>until)throw new IOException("encode timeout");
                }else if(idx==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                    track=mux.addTrack(codec.getOutputFormat());
                    if(gameSound!=null&&!gameSound.failed){
                        try{audio=new GameTrack(gameSound,firstTick,mux);}
                        catch(Exception error){gameSound.failed=true;audio=null;}
                    }
                    mux.start();started=true;
                }else if(idx>=0){
                    ByteBuffer data=codec.getOutputBuffer(idx);
                    if(data!=null&&info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0&&started
                        &&info.presentationTimeUs>=firstRealUs&&(frames>0||(info.flags&MediaCodec.BUFFER_FLAG_KEY_FRAME)!=0)){
                        if(firstSavedUs<0){
                            firstSavedUs=info.presentationTimeUs;
                            if(audio!=null)audio.align(Math.max(0,firstSavedUs-firstRealUs));
                        }
                        info.presentationTimeUs-=firstSavedUs;
                        data.position(info.offset);data.limit(info.offset+info.size);
                        mux.writeSampleData(track,data,info);frames++;lastUs=info.presentationTimeUs;
                        muxSound(false);
                    }
                    codec.releaseOutputBuffer(idx,false);
                    if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)return;
                }
            }
        }
        boolean save(){
            if(done)return false;
            done=true;boolean ok=false;
            try{
                codec.signalEndOfInputStream();pull(true);
                if(started&&frames>0){muxSound(true);mux.stop();ok=true;}
            }catch(Exception ignored){}finally{dispose();}
            if(ok)try{finish(uri);return true;}catch(Exception ignored){}
            discard(uri);return false;
        }
        private void dispose(){
            if(audio!=null){audio.close();audio=null;}
            if(display!=EGL14.EGL_NO_DISPLAY){
                try{
                    EGL14.eglMakeCurrent(display,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_SURFACE,EGL14.EGL_NO_CONTEXT);
                    if(surface!=EGL14.EGL_NO_SURFACE)EGL14.eglDestroySurface(display,surface);
                    if(context!=EGL14.EGL_NO_CONTEXT)EGL14.eglDestroyContext(display,context);
                    EGL14.eglReleaseThread();EGL14.eglTerminate(display);
                }catch(Exception ignored){}
            }
            if(input!=null)try{input.release();}catch(Exception ignored){}
            if(codec!=null){try{codec.stop();}catch(Exception ignored){}try{codec.release();}catch(Exception ignored){}}
            if(mux!=null)try{mux.release();}catch(Exception ignored){}
            if(fd!=null)try{fd.close();}catch(Exception ignored){}
        }
    }
}
