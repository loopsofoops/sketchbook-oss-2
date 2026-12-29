#include "ink.h"
#include <cassert>
#include <random>
#include <vector>
#include <cstdio>
int main(){
 std::mt19937 rnd(999);
 for(int i=0;i<10000;++i){
 uint8_t dst[1024],src[4],a[256],ref[1024];
 for(auto&x:dst)x=rnd();
 for(auto&x:src)x=rnd();
 for(auto&x:a)x=rnd();
 for(int j=0;j<1024;j++)ref[j]=(dst[j]*(255-a[j/4])+src[j%4]*a[j/4]+127)/255;
 ink::over(dst,src,a,256);assert(std::equal(dst,dst+1024,ref));
 }
 for(int k=0;k<10;k++){
 std::vector<uint8_t> data(251*163*4);
 float d[256*5];
 for(int j=0;j<256;j++){
 d[j*5]=(int(rnd()%501)-125);d[j*5+1]=int(rnd()%280)-70;
 d[j*5+2]=rnd()%75+1;d[j*5+3]=.8;d[j*5+4]=.8;
 }
 for(bool e:{false,true}){
 ink::paint({data.data(),251,163,251*4},d,256,0xffc9dd14,k,e,.87,.36,.34,.231,.12,0xff452adf);
 int sum=0;
 for(int i=0;i<251*163;i++){sum+=data[i*4+3];for(int c=0;c<3;c++)assert(data[i*4+c]<=data[i*4+3]);}
 if(!e) assert(sum>100);
 }
 }
 puts("coverage and clipping passed");
}
