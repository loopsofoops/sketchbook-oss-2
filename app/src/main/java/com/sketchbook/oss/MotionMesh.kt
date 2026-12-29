package com.sketchbook.oss

import android.annotation.TargetApi
import android.graphics.*
import android.graphics.MeshSpecification.*
import java.nio.*
import java.util.LinkedHashMap
import kotlin.math.*

/**
 * Immutable indexed quads. Keep a growing stroke separate from its sealed blocks. The only animated inputs are uniforms.
 * Keep compositing inside the workspace canvas so menus, transforms and mod overlays stay in order.
 */
@TargetApi(34)
internal class MotionMesh(private val vm:BrushShaderVM=BrushShaderVM()) {
    private class Chunk(val mesh:Mesh,val bounds:RectF,val count:Int,val revision:Int,val cost:Int)
    private val cache=LinkedHashMap<MotionNodes.Block,Chunk>(64,.75f,true)
    private var bytes=0
    private val paint=Paint().apply { color=Color.WHITE }
    private val specs=arrayOfNulls<MeshSpecification>(30)
    private val disabled=BooleanArray(30)
    private val clip=Rect()
    private val parts=intArrayOf(3,4,13,0,3,17,3,7,5,3,6,4,5,4,2,5,5,8,4,3,3,4,6,6,3,7,2,5,1,3)
    var submitted=0; private set
    var rebuilt=0; private set
    var fallback=0; private set
    var batches=0; private set
    fun clear(){cache.clear();bytes=0}

    private var budget=0L
    fun begin(){submitted=0;rebuilt=0;fallback=0;batches=0;budget=0L}
    fun render(c:Canvas,strokes:List<TemporalAnimatedStroke>,bitmap:Bitmap,time:Float,scale:Float,append:Boolean=false) {
        if(!append)begin()
        if(!c.getClipBounds(clip))return
        val px=1f/scale.coerceIn(.00001f,1e5f)
        for(n in strokes.indices){
            val s=strokes[n]
            val mode=s.kernel
            if(s.nodes.size==0)continue
            val cost=if(mode<0)0 else s.nodes.size.toLong()*parts[mode]*(if(mode==1)268L else 204L)
            if(mode<0 || parts[mode]==0 || disabled[mode] || cost+budget>36L*1024*1024){
                fallback+=s.nodes.size
                vm.motion.render(c,null,strokes,bitmap,time,n,n+1)
                continue
            }
            budget+=cost
            var drawn=false
            try {
                val spec=specs[mode] ?: specification(mode).also {
                    specs[mode]=it; RunLog.event("mesh ready kernel=$mode")
                }
                paint.blendMode=if(s.isErase) BlendMode.DST_OUT else BlendMode.SRC_OVER
                val blocks=s.nodes.blocks
                val extra=abs(s.waveAmp)+px*2
                var start=0
                while(start<blocks.size){
                    // Only the last 1–32 dabs change with input. Merge completed blocks by powers of two.
                    val full=s.nodes.size/32-start
                    val end=start+if(full>0)Integer.highestOneBit(min(full,8)) else 1
                    val key=blocks[start]
                    val count=32*(end-start-1)+blocks[end-1].count
                    var visible=false
                    for(j in start until end) if(blocks[j].visible(clip,extra)){ visible=true;break }
                    if(visible){
                        var entry=cache[key]
                        if(entry==null || entry.count!=count || entry.revision!=blocks[end-1].revision){
                            if(entry!=null)bytes-=cache.remove(key)!!.cost
                            entry=build(s,start,end,spec,count)
                            cache[key]=entry;bytes+=entry.cost
                            rebuilt+=count
                            while(bytes>40*1024*1024){
                                val iter=cache.entries.iterator()
                                bytes-=iter.next().value.cost;iter.remove()
                            }
                        }
                        entry.mesh.setFloatUniform("clockPx",time,px)
                        c.drawMesh(entry.mesh,BlendMode.DST,paint)
                        drawn=true;submitted+=count;batches++
                    }
                    start=end
                }
            } catch(e:Throwable){
                if(e is ThreadDeath)throw e
                disabled[mode]=true;clear();RunLog.error("mesh_$mode",e)
                // Do not double-composite a partial stroke. The next frame uses the reference engine.
                if(!drawn)vm.motion.render(c,null,strokes,bitmap,time,n,n+1)
                fallback+=s.nodes.size
            }
        }
    }

    private fun build(s:TemporalAnimatedStroke,start:Int,end:Int,spec:MeshSpecification,count:Int):Chunk {
        val blocks=s.nodes.blocks
        val quads=count*parts[s.kernel]
        val ribbon=s.kernel==1
        val stride=if(ribbon)64 else 48
        val verts=ByteBuffer.allocateDirect(quads*4*stride).order(ByteOrder.nativeOrder()).asFloatBuffer()
        val indices=ByteBuffer.allocateDirect(quads*12).order(ByteOrder.nativeOrder()).asShortBuffer()
        val bounds=RectF()
        var idx=0
        for(b in start until end){
            val block=blocks[b]
            bounds.union(block.left,block.top,block.right,block.bottom)
            val f=block.f
            for(k in 0 until block.count){
                val j=k*12
                val prev=if(k==0 && b>0) blocks[b-1].f else f
                val pj=if(k>0)j-12 else if(b==0)0 else 372
                val previousR=if(b==0 && k==0)0f else prev[pj+4]
                for(part in 0 until parts[s.kernel]){
                    for(v in 0..3){
                        verts.put(f,j,4)
                        verts.put(f[j+4]).put(f[j+5]).put(f[j+11]).put(if(ribbon)previousR else f[j+6])
                        verts.put(if(v==0||v==3)-1f else 1f).put(if(v<2)-1f else 1f)
                        verts.put(part.toFloat()).put(f[j+9])
                        if(ribbon) verts.put(prev[pj]).put(prev[pj+1]).put(prev[pj+2]).put(prev[pj+3])
                    }
                    indices.put(idx.toShort()).put((idx+1).toShort()).put((idx+2).toShort())
                    indices.put(idx.toShort()).put((idx+2).toShort()).put((idx+3).toShort())
                    idx+=4
                }
            }
        }
        val pad=4+abs(s.waveAmp)
        bounds.inset(-pad,-pad)
        verts.rewind();indices.rewind()
        val mesh=Mesh(spec,Mesh.TRIANGLES,verts,idx,indices,bounds)
        mesh.setFloatUniform("hsl",Color.red(s.color)/255f,Color.green(s.color)/255f,Color.blue(s.color)/255f)
        if(s.kernel==0)mesh.setFloatUniform("glow",s.speed,s.waveAmp,s.hueShift)
        return Chunk(mesh,bounds,count,blocks[end-1].revision,quads*(stride*4+12))
    }

    companion object {
        fun specification(mode:Int):MeshSpecification {
            val base=arrayOf(Attribute(TYPE_FLOAT4,0,"basis"),Attribute(TYPE_FLOAT4,16,"params"),
                Attribute(TYPE_FLOAT4,32,"quad"))
            val attrs=if(mode==1)base+Attribute(TYPE_FLOAT4,48,"previous") else base
            return make(attrs,attrs.size*16,
                arrayOf(Varying(TYPE_FLOAT4,"ink"),Varying(TYPE_FLOAT4,"metric"),Varying(TYPE_FLOAT3,"edge")),
                vertex(mode),fragment)
        }

        // Signed distances are in canvas pixels, with one screen pixel of edge coverage.
        const val fragment="""
            float2 main(const Varyings v, out float4 outColor) {
                float2 q=v.metric.xy;
                float len=v.metric.z;
                float rad=v.metric.w;
                float kind=v.edge.x;
                float dx=max(abs(q.x)-len,0.0);
                float dist=length(float2(dx,q.y))-rad;
                if(kind==1.0)dist=abs(length(q)-len)-rad;
                if(kind==2.0)dist=(length(q/float2(len,rad))-1.0)*rad;
                if(kind==3.0)dist=max(abs(q.y),dot(abs(q),float2(0.8660254,0.5)))-rad*0.8660254;
                if(kind==4.0)dist=-v.edge.y;
                if(kind==5.0) {
                    dist=abs(length(q)-len)-rad;
                    if(q.x< -0.34202014*length(q)){
                        dist=length(float2(q.x,abs(q.y))-float2(-0.34202014,0.93969262)*len)-rad;
                    }
                }
                float a=v.ink.a*clamp(0.5-dist/v.edge.y,0.0,1.0);
                float soft=v.edge.z;
                // Composite concentric soft deposits in a single fragment.
                if(soft>0.05 && rad>=2.0) {
                    float u=0.5-dist/v.edge.y;
                    float f=rad*soft/v.edge.y;
                    if(soft<=0.22){
                        a*=0.42;
                        a+=(1.0-a)*v.ink.a*0.86*clamp(u-0.65*f,0.0,1.0);
                    }else{
                        a*=0.24;
                        a+=(1.0-a)*v.ink.a*0.50*clamp(u-0.36*f,0.0,1.0);
                        a+=(1.0-a)*v.ink.a*0.86*clamp(u-0.72*f,0.0,1.0);
                    }
                }else if(kind==2.0 && len>=2.0){
                    a*=0.36;
                    a+=(1.0-a)*v.ink.a*0.85*clamp(0.5-(dist+rad*0.08)/v.edge.y,0.0,1.0);
                }
                outColor=float4(v.ink.rgb*a,a);
                return v.position;
            }
        """
        fun vertex(mode:Int):String {
            val body=when(mode){
            0->"""
              float phase=b.params.w;
              pt+=normal*sin(t*glow.x+phase)*glow.y;
              float g=max(1.5,r*(0.78+0.28*sin(t*glow.x*1.3+phase*1.7)));
              rad=g*(k<0.5?2.1:(k<1.5?1.25:0.42));
              rgb=k>1.5?float3(1.0):pigment(h+sin(t*2.0+phase)*glow.z,max(0.75,s),clamp(l,0.35,0.7));
              a=(k<0.5?clamp(floor(b.params.y*0.14),3.0,75.0):(k<1.5?clamp(floor(b.params.y*0.34),6.0,150.0):b.params.y))/255.0;
            """
            1->"""
              float ph=t*6.5-i*0.45;
              pt+=normal*sin(ph)*r*0.65;
              if(k<0.5){
                  kind=4.0;
                  float pr=b.params.w;
                  float2 back=b.previous.xy+b.previous.zw*sin(ph+0.45)*pr*0.65;
                  if(pr<=0.0)a=0.0;
                  special=(uv.x<0.0?back:pt)+uv.y*normal*0.275*(uv.x<0.0?pr:r);
                  rgb=pigment(h,s,l*0.45);
              }else if(k<1.5){
                  kind=3.0;rad=max(1.0,r*0.48);dir=axis(b.quad.w+cos(ph)*25.0);
                  rgb=pigment(h+i*4.0,s,clamp(l+0.15,0.15,0.90));
              }else{
                  float fin=(0.55+0.45*sin(t*8.0-i*0.5))*r*1.15;
                  float2 delta=normal*fin*(k<2.5?1.0:-1.0)-r*0.35*float2(normal.y,-normal.x);
                  pt+=delta*0.5;len=length(delta)*0.5;dir=delta/max(0.001,2.0*len);
                  rad=max(0.4,r*0.05);a*=0.85;rgb=pigment(h+45.0,0.95,0.75);
              }
            """
            2->"""
              float odd=fract(0.5*i)*2.0;
              float turn=t*95.0*(odd*2.0-1.0)+i*22.5;
              if(k<0.5){
                kind=1.0;len=max(1.0,r*0.68);rad=max(0.5,r*0.09);
                rgb=pigment(h+odd*35.0,s,clamp(l+0.10,0.2,0.85));
              }else if(k<8.5){
                dir=axis(turn+(k-1.0)*45.0);pt+=dir*r*0.75;len=r*0.2;rad=max(0.4,r*0.10);
                rgb=pigment(h+odd*35.0,s,clamp(l+0.20,0.25,0.92));
              }else if(k<11.5){
                dir=axis(turn+(k-9.0)*120.0);pt+=dir*r*0.31;len=r*0.31;rad=max(0.4,r*0.045);
                rgb=pigment(h,s*0.5,0.90);a*=0.85;
              }else{
                soft=0.10;rad=max(0.8,r*0.18);rgb=pigment(h,0.2,0.95);
              }
            """
            4->"""
              float ph=t*5.0+i*0.42;
              float d=sin(ph)*r*0.78;
              if(k<0.5){
                dir=normal;len=abs(d);rad=max(0.4,r*0.045);a*=0.55;rgb=pigment(h+60.0,0.5,0.85);
              }else{
                float side=k<1.5?1.0:-1.0;
                pt+=normal*d*side;
                soft=0.15;rad=max(0.8,r*(0.22+0.08*cos(ph)*side));
                rgb=pigment(h+(k<1.5?0.0:150.0),s,clamp(l+side*cos(ph)*0.22,0.15,0.95));
              }
            """
            5->"""
              rad=max(0.60,r*0.06);
              if(k<8.0){
                float outer=max(1.0,r*0.92);
                float2 nd=axis(t*65.0+i*15.0+(k+0.5)*45.0);
                pt+=nd*outer*0.92387953;dir=float2(-nd.y,nd.x);len=outer*0.38268343;a*=0.75;
                rgb=pigment(h,s,l);
              }else if(k<16.0){
                float side=max(1.0,r*0.68)*0.70710678;
                float2 nd=axis(-t*95.0+i*30.0+(k+0.5)*90.0+(k<12.0?0.0:45.0));
                pt+=nd*side;dir=float2(-nd.y,nd.x);len=side;a*=0.85;
                rgb=k<12.0?pigment(h+60.0,s,clamp(l+0.15,0.2,0.9)):pigment(h+120.0,s,clamp(l+0.2,0.2,0.95));
              }else{
                dir=axis(t*180.0+110.0);len=max(1.0,r*0.38);rad=max(0.5,r*0.06);kind=5.0;rgb=pigment(h,0.2,0.98);
              }
            """
            6->"""
              float amp=(0.15+0.85*abs(sin(t*7.5+i*0.55)*cos(t*4.2-i*0.3)))*r*1.25;
              if(k<0.5){
                  dir=normal;len=amp;rad=max(0.4,r*0.11);
                  rgb=pigment(h+amp*1.2,0.95,0.60);a*=0.85;
              }else{
                  float peak=amp+r*0.22+abs(sin(t*3.5+i*0.55))*r*0.25;
                  pt+=normal*peak*(k<1.5?1.0:-1.0);
                  rad=max(0.8,r*0.11);rgb=pigment(h,0.1,0.98);
              }
            """
            7->"""
              if(k<0.5){
                soft=0.35;rad=max(0.8,r*(0.24+0.06*sin(t*8.0+i)));rgb=pigment(h,s,0.92);
              }else{
                float m=floor((k-1.0)*0.5);
                dir=axis(b.quad.w+m*60.0);
                float rx=max(0.8,r*0.92);float ry=max(0.8,r*0.34);
                if(k<2.0+2.0*m){
                  kind=2.0;len=rx;rad=ry;rgb=pigment(h+m*45.0,s*0.8,0.65);a*=0.38;
                }else{
                  float ph=t*(6.0+m*1.5)+i+m*2.1;
                  pt+=dir*rx*cos(ph)+float2(-dir.y,dir.x)*ry*sin(ph);
                  soft=0.10;rad=max(0.8,r*0.14);rgb=pigment(h+m*45.0,0.2,0.98);
                }
              }
            """
            8->"""
              float pulse=0.8+0.25*sin(t*5.0+i*0.7);
              if(k<1.5){
                soft=k<0.5?0.45:0.20;rad=max(0.8,r*pulse*(k<0.5?0.55:0.28));
                rgb=k<0.5?pigment(h+sin(t*3.0+i)*20.0,0.98,0.48):pigment(h+35.0,0.95,0.82);
              }else{
                float m=k-2.0;
                float life=fract(t*(0.8+m*0.25)+i*0.19+m*0.33);
                pt+=r*float2(sin(life*6.28+i+m)*0.45,-life*1.85);
                soft=0.30;rad=max(0.8,r*0.22*(1.0-life*0.75));a*=1.0-life;
                rgb=pigment(h+life*50.0,0.95,0.75-life*0.35);
              }
            """
            9->"""
                float q=t*3.2+i*0.31+k*2.094;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.0)+normal*(0.0));
                float theta=0.0;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.52+0.39*sin(q));rad=max(0.5,r*(0.04));kind=1.0;a*=(0.64+0.3*cos(q));
            """
            10->"""
                float q=t*2.0+i*0.25+k*1.047;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.55*cos(q))+normal*(0.55*sin(q)));
                float theta=q+0.52;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.34);rad=max(0.5,r*(0.085));kind=0.0;a*=(1.0);
            """
            11->"""
                float q=t*4.0+k*1.57+i*0.76;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(k*0.32-0.48)+normal*(sin(q)));
                float theta=1.73;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.24);rad=max(0.5,r*(0.052));kind=0.0;a*=(0.52+0.47*cos(q));
            """
            12->"""
                float q=t*2.0+i*0.77+k*2.4;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(cos(q*1.4)*0.86)+normal*(sin(q)*1.12));
                float theta=0.0;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.0);rad=max(0.5,r*(0.13+0.09*cos(q*2.0)));kind=0.0;a*=(0.66+0.33*sin(q));
            """
            13->"""
                float q=t*4.8+i*0.22;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.0)+normal*(0.0));
                float theta=k*0.785+q*0.3;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.58+0.34*cos(q+k*1.57));rad=max(0.5,r*(0.065));kind=0.0;a*=(1.0);
            """
            14->"""
                float q=t*3.4+i*0.64+k*3.142;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.22*cos(q))+normal*(0.34*sin(q)));
                float theta=0.0;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.32+0.16*cos(q));rad=max(0.5,r*(0.075));kind=1.0;a*=(0.9);
            """
            15->"""
                float q=t*2.7+i*0.5+k*0.8;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.0)+normal*((k-2.0)*0.35+0.24*sin(q)));
                float theta=cos(q)*0.36;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.26);rad=max(0.5,r*(0.053));kind=0.0;a*=(0.76+0.24*cos(q));
            """
            16->"""
                float q=t*3.7+i*0.33;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.14*k)+normal*(0.0));
                float theta=0.85+0.6*sin(q+k*0.4);dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.86-0.13*k);rad=max(0.5,r*(0.053));kind=0.0;a*=(0.93);
            """
            17->"""
                float q=t*0.9+i*0.1+k*0.7854;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.85*cos(q))+normal*(0.85*sin(q)));
                float theta=0.0;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.1+0.06*sin(q*4.0));rad=max(0.5,r*(0.04));kind=1.0;a*=(1.0);
            """
            18->"""
                float q=t*4.0+i*0.913+k*2.4;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(cos(q)*0.6)+normal*(sin(q)*0.6));
                float theta=q;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.11+0.3*abs(sin(q*2.0)));rad=max(0.5,r*(0.07));kind=0.0;a*=(0.95);
            """
            19->"""
                float q=t*3.1+i*0.45+k*2.094;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.3*cos(q))+normal*(0.3*sin(q)));
                float theta=0.0;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.62);rad=max(0.5,r*(0.066));kind=1.0;a*=(0.77);
            """
            20->"""
                float q=t*5.0-i*0.65+k*1.71;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.0)+normal*(k*0.5-0.5));
                float theta=0.0;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.05+0.33*abs(cos(q)));rad=max(0.5,r*(0.093));kind=0.0;a*=(0.57+0.42*sin(q));
            """
            21->"""
                float q=t*1.7+i*0.27+k*1.5708;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(cos(q)*0.56)+normal*(sin(q)*0.56));
                float theta=q+1.5708;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.56);rad=max(0.5,r*(0.052));kind=0.0;a*=(1.0);
            """
            22->"""
                float q=t*2.8+i*0.51+k*1.047;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(sin(q)*0.85)+normal*(sin(q*2.0)*0.55));
                float theta=0.0;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.0);rad=max(0.5,r*(0.13));kind=0.0;a*=(0.93-0.115*k);
            """
            23->"""
                float q=t*4.1-i*0.25-k*0.35;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.72*cos(q))+normal*(0.72*sin(q)));
                float theta=0.0;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.0);rad=max(0.5,r*(0.255-k*0.036));kind=0.0;a*=(1.0-k*0.14);
            """
            24->"""
                float q=t*3.8+i*0.46+k*2.094;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(k*0.47-0.47)+normal*(0.65*cos(q)));
                float theta=0.0;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.19);rad=max(0.5,r*(0.061));kind=1.0;a*=(0.89);
            """
            25->"""
                float q=t*3.0+i*0.39;float v=(k-3.0)*(0.25+0.12*cos(q))+sin(q);
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.5*cos(v))+normal*(0.5*sin(v)));
                float theta=v;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.46);rad=max(0.5,r*(0.046));kind=0.0;a*=(0.99-k*0.08);
            """
            26->"""
                float q=t*3.0+i*0.38+k*3.14159;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.0)+normal*(sin(q)*0.84));
                float theta=q;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.44);rad=max(0.5,r*(0.11));kind=0.0;a*=(0.91);
            """
            27->"""
                float q=t*1.6+i*0.19+k*1.2566;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.54*cos(q))+normal*(0.54*sin(q)));
                float theta=0.0;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.26+0.09*sin(t*5.0+i));rad=max(0.5,r*(0.065));kind=1.0;a*=(1.0);
            """
            28->"""
                float q=t*3.6+i*0.35;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(0.0)+normal*(0.6*sin(q)));
                float theta=cos(q)*0.67;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.37);rad=max(0.5,r*(0.19+0.12*sin(q)));kind=0.0;a*=(1.0);
            """
            29->"""
                float q=t*2.8+i*0.45+k*2.0944;float v=0.0;
                float2 tangent=float2(normal.y,-normal.x);
                pt+=r*(tangent*(cos(q)*0.42)+normal*(sin(q)*0.42));
                float theta=q+1.5708;dir=tangent*cos(theta)+normal*sin(theta);
                len=r*(0.7275);rad=max(0.5,r*(0.104+0.041*cos(q)));kind=0.0;a*=(1.0);
            """
            else -> error("Use reference renderer")
            }
            return """
            uniform float2 clockPx;
            uniform float3 hsl;
            ${if(mode==0)"uniform float3 glow;" else ""}
            float3 pigment(float h,float s,float l) {
                float3 w=abs(fract(float3(h/360.0)+float3(0.0,0.66666667,0.33333333))*6.0-3.0);
                return float3(l)+(clamp(w-1.0,0.0,1.0)-0.5)*s*(1.0-abs(2.0*l-1.0));
            }
            float2 axis(float deg){float d=deg*0.01745329252;return float2(cos(d),sin(d));}
            Varyings main(const Attributes b) {
                float t=clockPx.x;
                float px=clockPx.y;
                float h=hsl.x; float s=hsl.y; float l=hsl.z;
                float i=b.params.z;float r=b.params.x;float a=clamp(b.params.y/255.0,0.02,1.0);
                float k=b.quad.z;float2 uv=b.quad.xy;
                float2 normal=b.basis.zw;float2 pt=b.basis.xy;
                float2 dir=float2(1.0,0.0);float2 special=pt;
                float3 rgb=float3(0.0);float kind=0.0;float rad=0.0;float len=0.0;float soft=0.0;
                { $body }
                float2 q=uv*(float2(kind==2.0?len:rad+len,kind==1.0||kind==5.0?rad+len:rad)+px);
                Varyings o;
                o.position=kind==4.0?special:pt+dir*q.x+float2(-dir.y,dir.x)*q.y;
                o.metric=float4(q,len,rad);o.ink=float4(hsl,a);o.edge=float3(kind,px,soft);
                return o;
            }
            """
        }
    }
}
