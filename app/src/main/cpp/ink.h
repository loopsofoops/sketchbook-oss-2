#pragma once
#include <cmath>
#include <cstdint>
#include <algorithm>
#ifdef __ARM_NEON
#include <arm_neon.h>
#endif
namespace ink {
inline float sat(float x) {return std::clamp(x,0.f,1.f);}
inline float noise(unsigned x,unsigned y){
    unsigned v=x*0x8da6b343u ^ y*0xd8163841u;
    v=(v^(v>>16))*0x7feb352du; v=(v^(v>>15))*0x846ca68bu;
    return float((v^(v>>16))>>8)*0x1p-24f;
}
// A single rounded integer interpolation in premultiplied RGBA. The eraser's source is zero.
inline void over(uint8_t* dst,const uint8_t* src,const uint8_t* coverage,int n){
    int i=0;
#ifdef __ARM_NEON
    for(;i+8<=n;i+=8){
        auto a=vld1_u8(coverage+i);
        auto pixel=vld4_u8(dst+4*i);
        for(int c=0;c<4;c++){
            auto mix=vmlal_u8(vmull_u8(pixel.val[c],vmvn_u8(a)),a,vdup_n_u8(src[c]));
            auto bias=vaddq_u16(mix,vdupq_n_u16(128));
            pixel.val[c]=vshrn_n_u16(vaddq_u16(bias,vshrq_n_u16(bias,8)),8);
        }
        vst4_u8(dst+4*i,pixel);
    }
#endif
    for(;i<n;i++){
        int a=coverage[i]; if(!a) continue;
        for(int c=0;c<4;c++){
            auto& d=dst[i*4+c];
            d=(d*(255-a)+src[c]*a+127)/255;
        }
    }
}
struct Image {uint8_t* data;int w,h,stride;};
inline int paint(Image im,const float* d,int count,uint32_t color,int mode,bool erase,
                 float hardness,float grain,float ratio,float angle,float spacing,uint32_t carry){
    float cs=std::cos(angle),sn=std::sin(angle);
    uint8_t src[]={uint8_t(color>>16),uint8_t(color>>8),uint8_t(color),255};
    if(erase) std::fill_n(src,4,0);
    uint8_t cov[256];
    for(int k=0;k<count;k++,d+=5){
        const float x=d[0],y=d[1],r=d[2],p=d[4];
        if(!(r>=.25f && r<=32768 && x>=-r-2 && x<im.w+r+2 && y>=-r-2 && y<im.h+r+2))continue;
        const float minor=std::max(.45f,ratio*r), invR=1/r, invM=1/minor;
        float flow=d[3];
        if(mode==1)flow*=std::clamp(spacing*1.9f,.075f,.8f);
        if(mode==2)flow*=std::clamp(spacing*1.65f,.09f,.60f);
        if(mode==3)flow*=std::clamp(spacing*1.45f,.04f,.65f);
        if(mode==4)flow*=std::clamp(spacing*1.3f,.08f,.65f);
        if(mode==5)flow*=std::clamp(spacing*2.6f,.15f,.9f);
        if(mode==6 || mode==7)flow*=std::clamp(spacing*2.8f,.14f,.85f);
        if(mode==8 && !erase){
            // Carry paint forward with a pressure-dependent pickup from a five-point footprint.
            int sum[4]={}; int step=std::max(1,int(r*.33f));
            for(int t=0;t<5;t++){
                int u=std::clamp(int(x)+(t==1?step:t==2?-step:0),0,im.w-1);
                int v=std::clamp(int(y)+(t==3?step:t==4?-step:0),0,im.h-1);
                auto pix=im.data+im.stride*v+4*u;
                for(int c=0;c<4;c++)sum[c]+=pix[c];
            }
            uint32_t next=0xff000000u;
            for(int c=0;c<3;c++){
                int shift=16-8*c,old=(carry>>shift)&255;
                const float pickup=.12f+.18f*p;
                src[c]=sum[3]<40?old:int(old*(1-pickup)+std::min(255.f,sum[c]*255.f/sum[3])*pickup+.5f);
                next|=uint32_t(src[c])<<shift;
            }
            carry=next;flow*=.36f;
        }
        if(mode==9 && hardness<.8f)flow*=.31f;
        const float invEdge=1/std::max(.0001f,1-hardness);
        const int l=std::max(0,int(x-r-1)),rr=std::min(im.w,int(x+r+2));
        const int top=std::max(0,int(y-r-1)),bot=std::min(im.h,int(y+r+2));
        for(int row=top;row<bot;row++){
            const float dy=row+.5f-y;
            for(int begin=l;begin<rr;begin+=256){
                const int n=std::min(rr-begin,256);
                for(int i=0;i<n;i++){
                    const int col=begin+i;
                    const float dx=col+.5f-x,u=(dx*cs+dy*sn)*invR,v=(dy*cs-dx*sn)*invM;
                    // Rounded square chisel, broad bristles and dry sticks. Normalize
                    // the footprint to stay inside the radius recorded by tile history.
                    const float u2=u*u,v2=v*v;
                    float dist;
                    if(mode==2 || mode==5 || mode==6){
                        const float q=std::sqrt(std::sqrt(u2*u2+v2*v2));
                        const float edge=q*1.1892071f;
                        dist=mode==5 ? .56f*edge+.44f*std::sqrt(u2+v2) : edge;
                    }else if(mode==7){
                        const float spread=std::max(.45f,.75f+.25f*v);
                        dist=std::sqrt(u2/(spread*spread)+v2);
                    }else dist=std::sqrt(u2+v2);
                    const float aa=sat((1-dist)*minor+.5f);
                    if(!aa){cov[i]=0;continue;}
                    const float z=sat((1-dist)*invEdge);
                    float w=hardness>=.95f?aa:std::min(aa,z*z*(3-2*z));
                    if(mode==3){float f=sat(1-dist*dist);w*=f*f;}
                    if(mode==4)w*=.65f+.35f*sat(1-std::abs(dist-.72f)*7);
                    if(mode==6||mode==7){
                        float strand=(u/(mode==7?std::max(.45f,.75f+.25f*v):1.f)+2.f)*std::min(80.f,r*.85f);
                        unsigned lane=unsigned(std::max(0.f,strand));
                        float t=strand-std::floor(strand);
                        float stripe=noise(lane,91)*(1-t)+noise(lane+1,91)*t;
                        w*=.08f+.92f*sat((stripe-.18f)*1.45f);
                    }
                    if(grain>0.f||mode==1||mode==5||mode==4){
                        const float paper=noise(col,row)*.67f+noise(col/3,row/3)*.23f+noise(col/8,row/8)*.10f;
                        const float tooth=sat((paper-.44f+.24f*p)*3.8f);
                        const float strength=mode==4?.27f:std::min(1.f,grain*1.5f);
                        w*=1+strength*(tooth-1);
                    }
                    cov[i]=uint8_t(sat(w*flow)*255+.5f);
                }
                over(im.data+row*im.stride+begin*4,src,cov,n);
            }
        }
    }
    return int(carry);
}
}
