package cn.suijing.lens;

import android.media.*;
import java.io.IOException;
import java.nio.ByteBuffer;

// Owned exclusively by the existing MP4 writer thread. This encoder has no
// microphone, speaker or media projection dependency.
final class GameTrack {
    static final int RATE=GamePcm.RATE, COUNT=1024;
    final GamePcm source;
    final MediaMuxer mux;
    final byte[] pcm=new byte[COUNT*4];
    final MediaCodec.BufferInfo info=new MediaCodec.BufferInfo();
    private MediaCodec codec;
    private int index;
    private long pts=-1,sent,origin;
    private boolean ended;
    int written;

    GameTrack(GamePcm input,long base,MediaMuxer output)throws IOException{
        source=input;origin=base;mux=output;
        try{
            MediaFormat fmt=MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC,RATE,2);
            fmt.setInteger(MediaFormat.KEY_AAC_PROFILE,MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            fmt.setInteger(MediaFormat.KEY_BIT_RATE,192000);
            fmt.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE,pcm.length);
            codec=MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC);
            codec.configure(fmt,null,null,MediaCodec.CONFIGURE_FLAG_ENCODE);codec.start();
            // MPEG-4 AudioSpecificConfig: AAC LC (2), sampling index 3, stereo.
            // Both tracks must exist before MediaMuxer.start(), including on a cold encoder.
            ByteBuffer config=ByteBuffer.allocateDirect(2);
            config.put((byte)0x11).put((byte)0x90);config.flip();fmt.setByteBuffer("csd-0",config);
            index=mux.addTrack(fmt);
        }catch(Exception ex){close();throw new IOException("AAC",ex);}
    }
    void align(long offsetUs){origin+=offsetUs*RATE/1000000L;}
    void drain(long waitUs,long capUs)throws IOException{
        for(int guard=0;guard<32&&!ended;guard++){
            int ix=codec.dequeueOutputBuffer(info,waitUs);waitUs=0;
            if(ix==MediaCodec.INFO_TRY_AGAIN_LATER)return;
            if(ix==MediaCodec.INFO_OUTPUT_FORMAT_CHANGED){
                MediaFormat actual=codec.getOutputFormat();
                if(actual.getInteger(MediaFormat.KEY_SAMPLE_RATE)!=RATE||actual.getInteger(MediaFormat.KEY_CHANNEL_COUNT)!=2)
                    throw new IOException("AAC format");
                continue;
            }
            if(ix<0)continue;
            try{
                if(info.size>0&&(info.flags&MediaCodec.BUFFER_FLAG_CODEC_CONFIG)==0&&
                    info.presentationTimeUs>=-1000&&info.presentationTimeUs<capUs){
                    ByteBuffer data=codec.getOutputBuffer(ix);
                    if(data==null)throw new IOException("AAC data");
                    data.position(info.offset);data.limit(info.offset+info.size);
                    info.presentationTimeUs=Math.max(pts+1,info.presentationTimeUs);
                    mux.writeSampleData(index,data,info);pts=info.presentationTimeUs;written++;
                }
                if((info.flags&MediaCodec.BUFFER_FLAG_END_OF_STREAM)!=0)ended=true;
            }finally{codec.releaseOutputBuffer(ix,false);}
        }
    }
    void pump(long durationUs,boolean finish)throws IOException{
        // Write slightly behind video to absorb WASAPI and network jitter.
        long span=finish?durationUs:Math.max(0,durationUs-115000);
        long samples=(span*RATE+999999)/1000000;
        long timeout=System.nanoTime()+1500000000L;
        int limit=finish?Integer.MAX_VALUE:8;
        boolean eos=false;
        while(!ended&&limit-->0){
            if(finish&&System.nanoTime()>timeout)throw new IOException("AAC finish");
            drain(eos?5000:0,finish?durationUs:Long.MAX_VALUE);
            if(ended||eos)continue;
            if(!finish&&sent+COUNT>samples)break;
            int ix=codec.dequeueInputBuffer(finish?4000:0);
            if(ix<0){if(finish)continue;break;}
            long stamp=sent*1000000L/RATE;
            if(sent>=samples){
                codec.queueInputBuffer(ix,0,0,stamp,MediaCodec.BUFFER_FLAG_END_OF_STREAM);eos=true;
            }else{
                source.read(origin+sent,pcm);
                ByteBuffer input=codec.getInputBuffer(ix);
                if(input==null||input.capacity()<pcm.length)throw new IOException("AAC capacity");
                int n=(int)Math.min(COUNT,samples-sent);
                input.clear();input.put(pcm,0,n*4);
                codec.queueInputBuffer(ix,0,n*4,stamp,0);sent+=n;
            }
        }
    }
    void close(){
        if(codec!=null){
            try{codec.stop();}catch(Exception ignored){}
            try{codec.release();}catch(Exception ignored){}
            codec=null;
        }
    }
}
