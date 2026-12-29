#define COBJMACROS
#define INITGUID
#define WIN32_LEAN_AND_MEAN
#include <windows.h>
#include <d3d11.h>
#include <d3dcompiler.h>
#include <dxgi1_2.h>
#include "nvEncodeAPI.h"
#define API __declspec(dllexport)
#define DROP(x) do{if(x){(x)->lpVtbl->Release(x);x=NULL;}}while(0)
#define GO(step,expr) do{HRESULT result=(expr);if(FAILED(result)){s->hr=result;return -(step);}}while(0)
#define NV(step,func) do{NVENCSTATUS status=(func);if(status!=NV_ENC_SUCCESS){s->hr=status;return -(step);}}while(0)
#define MW 640
#define MH 360
typedef struct {
  ID3D11Device *dev;
  ID3D11DeviceContext *ctx;
  IDXGIOutput1 *out;
  IDXGIOutputDuplication *dup;
  RECT rect;
  ID3D11Texture2D *rgb,*scratch,*frame,*small,*read;
  ID3D11ShaderResourceView *sr;
  ID3D11RenderTargetView *target,*meter;
  ID3D11SamplerState *sampler;
  ID3D11VertexShader *vs;
  ID3D11PixelShader *ps;
  HMODULE lib;
  NV_ENCODE_API_FUNCTION_LIST nv;
  void *encoder;
  NV_ENC_REGISTERED_PTR reg;
  NV_ENC_OUTPUT_PTR bits;
  int w,h,sw,sh,hr,ready,count,force;
} Lens;

static const char *shader=
 "Texture2D scene:register(t0);SamplerState filter0:register(s0);"
 "struct P{float4 pos:SV_POSITION;float2 uv:TEXCOORD0;};"
 "P vert(uint n:SV_VertexID){P p;p.uv=float2((n<<1)&2,n&2);p.pos=float4(p.uv*float2(2,-2)+float2(-1,1),0,1);return p;}"
 "float4 color(P p):SV_Target{return float4(scene.Sample(filter0,p.uv).rgb,1.0);}";

static HRESULT tex(Lens *s,int w,int h,int flags,ID3D11Texture2D **t){
  D3D11_TEXTURE2D_DESC desc={0};
  desc.Width=w;desc.Height=h;desc.MipLevels=1;desc.ArraySize=1;
  desc.Format=DXGI_FORMAT_B8G8R8A8_UNORM;desc.SampleDesc.Count=1;
  desc.Usage=flags?D3D11_USAGE_DEFAULT:D3D11_USAGE_STAGING;
  desc.BindFlags=flags;desc.CPUAccessFlags=flags?0:D3D11_CPU_ACCESS_READ;
  return ID3D11Device_CreateTexture2D(s->dev,&desc,NULL,t);
}
static int device(Lens *s,int x,int y){
  IDXGIFactory1 *factory=NULL;
  GO(1,CreateDXGIFactory1(&IID_IDXGIFactory1,(void**)&factory));
  for(UINT n=0;!s->dev;n++){
    IDXGIAdapter1 *ad=NULL;
    if(FAILED(IDXGIFactory1_EnumAdapters1(factory,n,&ad)))break;
    for(UINT j=0;!s->dev;j++){
      IDXGIOutput *out=NULL;
      if(FAILED(IDXGIAdapter1_EnumOutputs(ad,j,&out)))break;
      DXGI_OUTPUT_DESC d={0};
      if(SUCCEEDED(IDXGIOutput_GetDesc(out,&d))&&d.AttachedToDesktop&&
         x>=d.DesktopCoordinates.left&&x<d.DesktopCoordinates.right&&y>=d.DesktopCoordinates.top&&y<d.DesktopCoordinates.bottom){
        s->rect=d.DesktopCoordinates;
        HRESULT hr=D3D11CreateDevice((IDXGIAdapter*)ad,D3D_DRIVER_TYPE_UNKNOWN,NULL,D3D11_CREATE_DEVICE_BGRA_SUPPORT,NULL,0,D3D11_SDK_VERSION,&s->dev,NULL,&s->ctx);
        if(SUCCEEDED(hr))IDXGIOutput_QueryInterface(out,&IID_IDXGIOutput1,(void**)&s->out);
        s->hr=hr;
      }
      DROP(out);
    }
    DROP(ad);
  }
  DROP(factory);
  if(!s->dev||!s->out)return -2;
  ID3DBlob *v=NULL,*p=NULL;
  GO(3,D3DCompile(shader,strlen(shader),NULL,NULL,NULL,"vert","vs_5_0",D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&v,NULL));
  HRESULT hr=ID3D11Device_CreateVertexShader(s->dev,ID3D10Blob_GetBufferPointer(v),ID3D10Blob_GetBufferSize(v),NULL,&s->vs);
  DROP(v);GO(4,hr);
  GO(5,D3DCompile(shader,strlen(shader),NULL,NULL,NULL,"color","ps_5_0",D3DCOMPILE_OPTIMIZATION_LEVEL3,0,&p,NULL));
  hr=ID3D11Device_CreatePixelShader(s->dev,ID3D10Blob_GetBufferPointer(p),ID3D10Blob_GetBufferSize(p),NULL,&s->ps);
  DROP(p);GO(6,hr);
  D3D11_SAMPLER_DESC desc={0};
  desc.Filter=D3D11_FILTER_MIN_MAG_MIP_LINEAR;
  desc.AddressU=desc.AddressV=desc.AddressW=D3D11_TEXTURE_ADDRESS_CLAMP;
  desc.ComparisonFunc=D3D11_COMPARISON_NEVER;desc.MaxLOD=D3D11_FLOAT32_MAX;
  GO(7,ID3D11Device_CreateSamplerState(s->dev,&desc,&s->sampler));
  GO(8,tex(s,s->w,s->h,D3D11_BIND_RENDER_TARGET|D3D11_BIND_SHADER_RESOURCE,&s->frame));
  GO(9,ID3D11Device_CreateRenderTargetView(s->dev,(ID3D11Resource*)s->frame,NULL,&s->target));
  GO(10,tex(s,MW,MH,D3D11_BIND_RENDER_TARGET,&s->small));
  GO(11,ID3D11Device_CreateRenderTargetView(s->dev,(ID3D11Resource*)s->small,NULL,&s->meter));
  GO(12,tex(s,MW,MH,0,&s->read));
  return 0;
}
static int initEncoder(Lens *s,int fps,int kb){
  s->lib=LoadLibraryExW(L"nvEncodeAPI64.dll",NULL,LOAD_LIBRARY_SEARCH_SYSTEM32);
  if(!s->lib)return -13;
  typedef NVENCSTATUS (NVENCAPI *createfn)(NV_ENCODE_API_FUNCTION_LIST*);
  createfn create=(createfn)GetProcAddress(s->lib,"NvEncodeAPICreateInstance");
  if(!create)return -14;
  s->nv.version=NV_ENCODE_API_FUNCTION_LIST_VER;
  NV(15,create(&s->nv));
  NV_ENC_OPEN_ENCODE_SESSION_EX_PARAMS o={0};
  o.version=NV_ENC_OPEN_ENCODE_SESSION_EX_PARAMS_VER;o.apiVersion=NVENCAPI_VERSION;
  o.device=s->dev;o.deviceType=NV_ENC_DEVICE_TYPE_DIRECTX;
  NV(16,s->nv.nvEncOpenEncodeSessionEx(&o,&s->encoder));
  NV_ENC_INITIALIZE_PARAMS init={0};
  init.version=NV_ENC_INITIALIZE_PARAMS_VER;
  init.encodeGUID=NV_ENC_CODEC_H264_GUID;init.presetGUID=NV_ENC_PRESET_P3_GUID;
  init.tuningInfo=NV_ENC_TUNING_INFO_ULTRA_LOW_LATENCY;
  init.encodeWidth=init.darWidth=s->w;init.encodeHeight=init.darHeight=s->h;
  init.frameRateNum=fps;init.frameRateDen=1;
  init.enablePTD=1;init.enableEncodeAsync=0;
  NV_ENC_PRESET_CONFIG pc={0};pc.version=NV_ENC_PRESET_CONFIG_VER;pc.presetCfg.version=NV_ENC_CONFIG_VER;
  NV(17,s->nv.nvEncGetEncodePresetConfigEx(s->encoder,init.encodeGUID,init.presetGUID,init.tuningInfo,&pc));
  NV_ENC_CONFIG cfg=pc.presetCfg;cfg.version=NV_ENC_CONFIG_VER;
  cfg.profileGUID=NV_ENC_H264_PROFILE_HIGH_GUID;
  cfg.gopLength=fps*2;cfg.frameIntervalP=1;
  cfg.rcParams.rateControlMode=NV_ENC_PARAMS_RC_CBR;
  cfg.rcParams.averageBitRate=cfg.rcParams.maxBitRate=kb*1000;
  cfg.rcParams.vbvBufferSize=cfg.rcParams.vbvInitialDelay=2*kb*1000/fps;
  cfg.rcParams.enableLookahead=0;cfg.rcParams.enableAQ=1;cfg.rcParams.multiPass=NV_ENC_MULTI_PASS_DISABLED;
  NV_ENC_CONFIG_H264 *c=&cfg.encodeCodecConfig.h264Config;
  c->idrPeriod=cfg.gopLength;c->repeatSPSPPS=1;c->outputAUD=1;c->chromaFormatIDC=1;
  c->maxNumRefFrames=1;c->sliceMode=3;c->sliceModeData=1;
  init.encodeConfig=&cfg;
  NV(18,s->nv.nvEncInitializeEncoder(s->encoder,&init));
  NV_ENC_REGISTER_RESOURCE reg={0};reg.version=NV_ENC_REGISTER_RESOURCE_VER;
  reg.resourceType=NV_ENC_INPUT_RESOURCE_TYPE_DIRECTX;
  reg.width=s->w;reg.height=s->h;reg.resourceToRegister=s->frame;reg.bufferFormat=NV_ENC_BUFFER_FORMAT_ARGB;reg.bufferUsage=NV_ENC_INPUT_IMAGE;
  NV(19,s->nv.nvEncRegisterResource(s->encoder,&reg));s->reg=reg.registeredResource;
  NV_ENC_CREATE_BITSTREAM_BUFFER b={0};b.version=NV_ENC_CREATE_BITSTREAM_BUFFER_VER;
  NV(20,s->nv.nvEncCreateBitstreamBuffer(s->encoder,&b));s->bits=b.bitstreamBuffer;
  return 0;
}
API void sj_close(Lens *s){
  if(!s)return;
  if(s->encoder){
    if(s->bits)s->nv.nvEncDestroyBitstreamBuffer(s->encoder,s->bits);
    if(s->reg)s->nv.nvEncUnregisterResource(s->encoder,s->reg);
    s->nv.nvEncDestroyEncoder(s->encoder);
  }
  if(s->lib)FreeLibrary(s->lib);
  if(s->ctx)ID3D11DeviceContext_ClearState(s->ctx);
  DROP(s->dup);DROP(s->out);DROP(s->vs);DROP(s->ps);DROP(s->sampler);
  DROP(s->sr);DROP(s->rgb);DROP(s->target);DROP(s->frame);DROP(s->meter);DROP(s->small);DROP(s->read);
  DROP(s->ctx);DROP(s->dev);free(s);
}
API Lens* sj_open(int x,int y,int w,int h,int fps,int kb,int *step,int *hr){
  Lens *s=calloc(1,sizeof(Lens));if(!s)return NULL;
  s->w=w;s->h=h;s->force=1;
  int r=device(s,x,y);
  if(!r)r=initEncoder(s,fps,kb);
  *step=r;*hr=s->hr;if(r){sj_close(s);return NULL;}return s;
}
static void scale(Lens *s,ID3D11RenderTargetView *target,int w,int h){
  ID3D11DeviceContext *c=s->ctx;
  D3D11_VIEWPORT vp={0,0,(float)w,(float)h,0,1};
  ID3D11DeviceContext_RSSetViewports(c,1,&vp);
  ID3D11DeviceContext_OMSetRenderTargets(c,1,&target,NULL);
  ID3D11DeviceContext_IASetPrimitiveTopology(c,D3D11_PRIMITIVE_TOPOLOGY_TRIANGLELIST);
  ID3D11DeviceContext_VSSetShader(c,s->vs,NULL,0);
  ID3D11DeviceContext_PSSetShader(c,s->ps,NULL,0);
  ID3D11DeviceContext_PSSetSamplers(c,0,1,&s->sampler);
  ID3D11DeviceContext_PSSetShaderResources(c,0,1,&s->sr);
  ID3D11DeviceContext_Draw(c,3,0);
  ID3D11ShaderResourceView *none=NULL;
  ID3D11DeviceContext_PSSetShaderResources(c,0,1,&none);
  ID3D11DeviceContext_OMSetRenderTargets(c,0,NULL,NULL);
}
static int grab(Lens *s,int x,int y,int w,int h,const unsigned char *pixels,int stride){
  if(!s->rgb||w!=s->sw||h!=s->sh){
    DROP(s->sr);DROP(s->rgb);s->ready=0;
    GO(21,tex(s,w,h,D3D11_BIND_SHADER_RESOURCE,&s->rgb));
    GO(22,ID3D11Device_CreateShaderResourceView(s->dev,(ID3D11Resource*)s->rgb,NULL,&s->sr));
    s->sw=w;s->sh=h;
  }
  if(pixels){
    ID3D11DeviceContext_UpdateSubresource(s->ctx,(ID3D11Resource*)s->rgb,0,NULL,pixels,stride,0);
    s->ready=1;return 1;
  }
  if(!s->dup){
    GO(23,IDXGIOutput1_DuplicateOutput(s->out,(IUnknown*)s->dev,&s->dup));
    s->force=1;
  }
  x-=s->rect.left;y-=s->rect.top;
  if(x<0||y<0||x+w>s->rect.right-s->rect.left||y+h>s->rect.bottom-s->rect.top)return -24;
  DXGI_OUTDUPL_FRAME_INFO info;IDXGIResource *desk=NULL;
  HRESULT hr=IDXGIOutputDuplication_AcquireNextFrame(s->dup,5,&info,&desk);
  if(hr==DXGI_ERROR_WAIT_TIMEOUT)return s->ready;
  if(FAILED(hr)){DROP(s->dup);s->ready=0;s->hr=hr;return -25;}
  ID3D11Texture2D *img=NULL;
  hr=IDXGIResource_QueryInterface(desk,&IID_ID3D11Texture2D,(void**)&img);
  if(SUCCEEDED(hr)){
    D3D11_BOX box={(UINT)x,(UINT)y,0,(UINT)(x+w),(UINT)(y+h),1};
    ID3D11DeviceContext_CopySubresourceRegion(s->ctx,(ID3D11Resource*)s->rgb,0,0,0,0,(ID3D11Resource*)img,0,&box);
    s->ready=1;DROP(img);
  }
  DROP(desk);IDXGIOutputDuplication_ReleaseFrame(s->dup);GO(26,hr);
  return 1;
}
API void sj_pause(Lens *s){
  if(s){DROP(s->dup);s->ready=0;s->force=1;}
}
API int sj_frame(Lens *s,int x,int y,int w,int h,const unsigned char *pixels,int stride,unsigned char *dst,int limit,unsigned char *measure){
  if(!s||!dst||w<32||h<32||w>10000||h>10000)return -27;
  int got=grab(s,x,y,w,h,pixels,stride);if(got<1)return got;
  scale(s,s->target,s->w,s->h);
  if(measure){
    scale(s,s->meter,MW,MH);
    ID3D11DeviceContext_CopyResource(s->ctx,(ID3D11Resource*)s->read,(ID3D11Resource*)s->small);
  }
  NV_ENC_MAP_INPUT_RESOURCE map={0};map.version=NV_ENC_MAP_INPUT_RESOURCE_VER;map.registeredResource=s->reg;
  NV(28,s->nv.nvEncMapInputResource(s->encoder,&map));
  NV_ENC_PIC_PARAMS p={0};p.version=NV_ENC_PIC_PARAMS_VER;
  p.inputBuffer=map.mappedResource;p.bufferFmt=map.mappedBufferFmt;p.inputWidth=s->w;p.inputHeight=s->h;
  p.outputBitstream=s->bits;p.pictureStruct=NV_ENC_PIC_STRUCT_FRAME;
  p.frameIdx=s->count;p.inputTimeStamp=++s->count;
  if(s->force)p.encodePicFlags=NV_ENC_PIC_FLAG_FORCEIDR|NV_ENC_PIC_FLAG_OUTPUT_SPSPPS;
  NVENCSTATUS status1=s->nv.nvEncEncodePicture(s->encoder,&p);
  if(status1){s->nv.nvEncUnmapInputResource(s->encoder,map.mappedResource);s->hr=status1;return -29;}
  if(measure){
    D3D11_MAPPED_SUBRESOURCE bits;
    if(SUCCEEDED(ID3D11DeviceContext_Map(s->ctx,(ID3D11Resource*)s->read,0,D3D11_MAP_READ,0,&bits))){
      for(int i=0;i<MH;i++)memcpy(measure+i*MW*4,(unsigned char*)bits.pData+i*bits.RowPitch,MW*4);
      ID3D11DeviceContext_Unmap(s->ctx,(ID3D11Resource*)s->read,0);
    }
  }
  NV_ENC_LOCK_BITSTREAM lock={0};lock.version=NV_ENC_LOCK_BITSTREAM_VER;lock.outputBitstream=s->bits;
  NVENCSTATUS status2=s->nv.nvEncLockBitstream(s->encoder,&lock);
  int len=-30;
  if(status2==NV_ENC_SUCCESS){
    len=(int)lock.bitstreamSizeInBytes;
    if(len>0&&len<=limit)memcpy(dst,lock.bitstreamBufferPtr,len);else len=-31;
    s->nv.nvEncUnlockBitstream(s->encoder,s->bits);s->force=0;
  }
  s->nv.nvEncUnmapInputResource(s->encoder,map.mappedResource);
  return len;
}
