#include <codec_api.h>
#include <vpx/vpx_encoder.h>
#include <vpx/vp8cx.h>
#include <algorithm>
#include <vector>
#include <cstdint>
#include <memory>

class Writer {
    ISVCEncoder* h264=nullptr;
    vpx_codec_ctx_t vp{};
    vpx_image_t img{};
    bool ready=false;
    int w,h,fps;
    std::vector<uint8_t> yuv;
    void convert(const uint8_t* p,int stride) {
        // Android RGBA is premultiplied. Composite uncovered pixels onto white for opaque video.
        auto* Y=yuv.data();auto* U=Y+w*h;auto* V=U+w*h/4;
        for(int y=0;y<h;y+=2)for(int x=0;x<w;x+=2){
            int r=0,g=0,b=0;
            for(int j=0;j<2;++j)for(int i=0;i<2;++i){
                const auto* q=p+(y+j)*stride+4*(x+i);
                int a=255-q[3],R=q[0]+a,G=q[1]+a,B=q[2]+a;
                Y[(y+j)*w+x+i]=16+((66*R+129*G+25*B+128)>>8);
                r+=R;g+=G;b+=B;
            }
            *U++=128+((-38*r-74*g+112*b+512)>>10);
            *V++=128+((112*r-94*g-18*b+512)>>10);
        }
    }
public:
    std::vector<uint8_t> packet;
    bool key=false;
    ~Writer(){
        if(h264){h264->Uninitialize();WelsDestroySVCEncoder(h264);}
        if(ready)vpx_codec_destroy(&vp);
    }
    bool open(bool web,int width,int height,int rate){
        w=width;h=height;fps=rate;
        if(w<16||h<16||w>8192||h>8192||((w|h)&1)||w*h>9437184||fps<1||fps>60)return false;
        const int kbps=std::clamp(int(0.00019*w*h*fps),3000,64000);
        yuv.resize(w*h*3/2);
        if(web){
            vpx_codec_enc_cfg_t cfg{};
            if(vpx_codec_enc_config_default(vpx_codec_vp8_cx(),&cfg,0))return false;
            cfg.g_w=w;cfg.g_h=h;cfg.g_timebase={1,fps};cfg.g_threads=4;cfg.g_lag_in_frames=0;
            cfg.rc_target_bitrate=kbps; cfg.rc_dropframe_thresh=0;cfg.rc_resize_allowed=0;
            cfg.kf_max_dist=fps; cfg.rc_end_usage=VPX_VBR;cfg.rc_min_quantizer=3;cfg.rc_max_quantizer=38;
            if(vpx_codec_enc_init(&vp,vpx_codec_vp8_cx(),&cfg,0))return false;
            ready=true;
            vpx_codec_control(&vp,VP8E_SET_CPUUSED,6);
            return vpx_img_wrap(&img,VPX_IMG_FMT_I420,w,h,1,yuv.data())!=nullptr;
        }
        if(WelsCreateSVCEncoder(&h264)!=0||!h264)return false;
        SEncParamExt par{};
        if(h264->GetDefaultParams(&par))return false;
        par.iUsageType=CAMERA_VIDEO_REAL_TIME;par.iPicWidth=w;par.iPicHeight=h;
        par.fMaxFrameRate=fps;par.iTargetBitrate=kbps*1000;par.iRCMode=RC_BITRATE_MODE;
        par.iTemporalLayerNum=1;par.iSpatialLayerNum=1;par.bEnableFrameSkip=false;
        par.bEnableDenoise=false;par.bEnableFrameCroppingFlag=true;par.uiIntraPeriod=fps;
        par.iMultipleThreadIdc=1;par.iComplexityMode=LOW_COMPLEXITY;
        par.eSpsPpsIdStrategy=CONSTANT_ID;
        par.iMaxBitrate=par.iTargetBitrate;
        par.bEnableSSEI=false;
        par.bEnableSceneChangeDetect=false;
        par.iEntropyCodingModeFlag=0;
        par.iMinQp=10;par.iMaxQp=51;
        auto &l=par.sSpatialLayers[0];l.iVideoWidth=w;l.iVideoHeight=h;l.fFrameRate=fps;
        l.iSpatialBitrate=par.iTargetBitrate;l.iMaxSpatialBitrate=par.iTargetBitrate;
        l.uiProfileIdc=PRO_BASELINE;l.sSliceArgument.uiSliceMode=SM_SINGLE_SLICE;
        return h264->InitializeExt(&par)==0;
    }
    bool frame(const uint8_t* rgba,int stride,int width,int height,int n){
        if(width!=w||height!=h||stride<w*4||!rgba||n<0)return false;
        packet.clear();key=false;
        convert(rgba,stride);
        if(h264){
            SSourcePicture in{};in.iColorFormat=videoFormatI420;in.iPicWidth=w;in.iPicHeight=h;
            in.iStride[0]=w;in.iStride[1]=in.iStride[2]=w/2;
            in.pData[0]=yuv.data();in.pData[1]=in.pData[0]+w*h;in.pData[2]=in.pData[1]+w*h/4;
            in.uiTimeStamp=n*1000LL/fps;
            SFrameBSInfo out{};
            if(h264->EncodeFrame(&in,&out)!=0)return false;
            key=out.eFrameType==videoFrameTypeIDR;
            for(int i=0;i<out.iLayerNum;++i){
                auto& l=out.sLayerInfo[i];int size=0;
                for(int j=0;j<l.iNalCount;++j)size+=l.pNalLengthInByte[j];
                packet.insert(packet.end(),l.pBsBuf,l.pBsBuf+size);
            }
        }else{
            if(vpx_codec_encode(&vp,&img,n,1,0,VPX_DL_REALTIME))return false;
            vpx_codec_iter_t it=nullptr;
            while(auto* p=vpx_codec_get_cx_data(&vp,&it))if(p->kind==VPX_CODEC_CX_FRAME_PKT){
                const auto* q=(const uint8_t*)p->data.frame.buf;
                packet.insert(packet.end(),q,q+p->data.frame.sz);
                key=(p->data.frame.flags&VPX_FRAME_IS_KEY)!=0;
            }
        }
        return !packet.empty();
    }
};
#ifdef __ANDROID__
#include <jni.h>
#include <android/bitmap.h>
extern "C" JNIEXPORT jlong JNICALL Java_com_sketchbook_oss_SoftMovie_start(JNIEnv*,jobject,jboolean web,jint w,jint h,jint fps){
    try{auto enc=std::make_unique<Writer>();if(enc->open(web,w,h,fps))return (jlong)enc.release();}catch(...){}
    return 0;
}
extern "C" JNIEXPORT void JNICALL Java_com_sketchbook_oss_SoftMovie_close(JNIEnv*,jobject,jlong id){delete (Writer*)id;}
extern "C" JNIEXPORT jbyteArray JNICALL Java_com_sketchbook_oss_SoftMovie_put(JNIEnv* e,jobject,jlong id,jobject b,jint n){
    Writer* enc=(Writer*)id; AndroidBitmapInfo info{};void* p=nullptr;
    if(!enc||AndroidBitmap_getInfo(e,b,&info)||info.format!=ANDROID_BITMAP_FORMAT_RGBA_8888||AndroidBitmap_lockPixels(e,b,&p))return nullptr;
    bool ok=false;
    try{ok=enc->frame((uint8_t*)p,info.stride,info.width,info.height,n);}catch(...){}
    AndroidBitmap_unlockPixels(e,b);
    if(!ok)return nullptr;
    auto data=e->NewByteArray(enc->packet.size()+1);
    if(data){
        jbyte k=enc->key?1:0;e->SetByteArrayRegion(data,0,1,&k);
        e->SetByteArrayRegion(data,1,enc->packet.size(),(jbyte*)enc->packet.data());
    }
    return data;
}
#endif
