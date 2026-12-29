package cn.suijing.lens;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import java.io.IOException;
import java.util.ArrayList;

// Video surfaces are landscape even when the muxer writes a portrait display matrix.
final class VideoProfiles {
    static final int[] HEIGHTS={720,1080,1440,2160};
    static final String AVC=MediaFormat.MIMETYPE_VIDEO_AVC;
    private static MediaCodecInfo[] list(){
        try{return new MediaCodecList(MediaCodecList.REGULAR_CODECS).getCodecInfos();}
        catch(RuntimeException inaccessible){return new MediaCodecInfo[0];}
    }
    private static final MediaCodecInfo[] codecs=list();
    private static MediaCodecInfo.VideoCapabilities capabilities(MediaCodecInfo codec,boolean encoder){
        if(codec.isEncoder()!=encoder||codec.isAlias())return null;
        MediaCodecInfo.CodecCapabilities caps=codec.getCapabilitiesForType(AVC);
        if(encoder){
            boolean surface=false;
            for(int format:caps.colorFormats)if(format==MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)surface=true;
            if(!surface)return null;
        }
        return caps.getVideoCapabilities();
    }
    static boolean available(boolean encoder,int height,int fps){
        for(MediaCodecInfo codec:codecs)try{
            MediaCodecInfo.VideoCapabilities caps=capabilities(codec,encoder);
            if(caps!=null&&caps.areSizeAndRateSupported(height*16/9,height,fps))return true;
        }catch(RuntimeException unsupported){}
        return false;
    }
    static int stream(int height,int fps){
        for(int i=HEIGHTS.length-1;i>=0;i--){
            int h=HEIGHTS[i];
            if(h<=height&&available(false,h,Math.min(fps,60)))return h;
        }
        return 720;
    }
    static int[] recording(int ceiling,int fps){
        for(int i=HEIGHTS.length-1;i>=0;i--){
            int h=HEIGHTS[i];if(h>ceiling)continue;
            for(int f:new int[]{60,30,24})if(f<=fps&&available(true,h,f))return new int[]{h,f};
        }
        return new int[]{720,24};
    }
    static MediaCodec encoder(MediaFormat fmt,int width,int height,int fps)throws IOException{
        int rate=fmt.getInteger(MediaFormat.KEY_BIT_RATE);
        ArrayList<MediaCodecInfo> candidates=new ArrayList<>();
        for(MediaCodecInfo c:codecs)try{
            MediaCodecInfo.VideoCapabilities caps=capabilities(c,true);
            if(caps==null||!caps.areSizeAndRateSupported(width,height,fps))continue;
            if(c.isHardwareAccelerated())candidates.add(0,c);else candidates.add(c);
        }catch(RuntimeException unsupported){}
        for(MediaCodecInfo c:candidates){
            MediaCodec codec=null;
            try{
                fmt.setInteger(MediaFormat.KEY_BIT_RATE,capabilities(c,true).getBitrateRange().clamp(rate));
                codec=MediaCodec.createByCodecName(c.getName());
                codec.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);
                return codec;
            }catch(IOException|RuntimeException error){
                if(codec!=null)try{codec.release();}catch(Exception ignored){}
            }
        }
        // Some vendors omit valid surface modes from their capability tables.
        fmt.setInteger(MediaFormat.KEY_BIT_RATE,rate);
        MediaCodec codec=MediaCodec.createEncoderByType(AVC);
        try{codec.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);return codec;}
        catch(RuntimeException err){codec.release();throw new IOException(err);}
    }
}
