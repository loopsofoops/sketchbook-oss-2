package com.sketchbook.oss

import android.graphics.*
import android.os.Build
import kotlin.math.*

internal class Pass(var pixels:Bitmap?=null, val tracks:MutableList<TemporalAnimatedStroke> = ArrayList(),val op:Int=0) {
    fun snapshot()=Pass(pixels,ArrayList(tracks),op)
}
internal data class LayerGroup(val id:Int,var name:String="Group",var collapsed:Boolean=false)
internal data class ArtLayer(var name:String="Layer 1",var shown:Boolean=true,var locked:Boolean=false,
    var preserve:Boolean=false,var opacity:Int=100,var blend:Int=0,var label:Int=0,
    val passes:MutableList<Pass> = mutableListOf(Pass()),var clipping:Boolean=false,var groupId:Int=0) {
    fun snapshot()=copy(passes=passes.mapTo(ArrayList()){it.snapshot()})
    fun animated()=passes.any{it.tracks.isNotEmpty()}
}
internal data class Paper(var visible:Boolean=true,var color:Int=Color.WHITE,var pattern:Int=0,
    var pitch:Int=64,var strength:Int=20,var custom:Boolean=false)
internal data class Book(val layers:MutableList<ArtLayer> = mutableListOf(ArtLayer()),var index:Int=0,
    val paper:Paper=Paper(),val labels:MutableList<String> = MutableList(16){"Label ${it+1}"},
    val groups:MutableList<LayerGroup> = ArrayList()) {
    val active get()=layers[index]
    fun snapshot()=Book(layers.mapTo(ArrayList()){it.snapshot()},index,paper.copy(),ArrayList(labels),groups.mapTo(ArrayList()){it.copy()})
    fun bytes()=layers.sumOf{l->l.passes.sumOf{it.pixels?.allocationByteCount?.toLong()?:0L}}
    fun tracks()=layers.flatMap{l->l.passes.flatMap{it.tracks}}
}
internal object Papers {
    val names=arrayOf("Solid","Graph","Dots","Ruled","Isometric","Linen","Grain","Crosses","Blueprint","Diagonal")
    private val cache=object:ThreadLocal<Pair<Paper,Paint>>(){}
    private fun tile(p:Paper):Paint {
        cache.get()?.let{if(it.first==p)return it.second}
        val size=p.pitch
        val w=if(p.pattern==4)(size*1.732f).roundToInt() else size
        val b=Bitmap.createBitmap(w,size,Bitmap.Config.ARGB_8888)
        val c=Canvas(b)
        val ink=Paint(Paint.ANTI_ALIAS_FLAG).apply{
            color=if(Color.red(p.color)*3+Color.green(p.color)*6+Color.blue(p.color)<1300)Color.WHITE else Color.BLACK
            alpha=p.strength*255/100
            strokeWidth=max(1f,size*.018f)
            strokeCap=Paint.Cap.ROUND
        }
        val s=size.toFloat()
        fun line(a:Float,d:Float,e:Float,f:Float)=c.drawLine(a,d,e,f,ink)
        val m=w*.5f
        when(p.pattern){
            1,8->{line(1f,0f,1f,s);line(0f,1f,s,1f)
                if(p.pattern==8){ink.alpha/=3;for(i in 1..3){val t=i*s/4;line(t,0f,t,s);line(0f,t,s,t)}}}
            2->c.drawCircle(m,m,max(1.6f,s*.04f),ink)
            3->line(0f,m,s,m)
            4->{line(0f,0f,2*m,s);line(0f,s,2*m,0f);line(m,0f,m,s);line(0f,0f,0f,s);line(2*m,0f,2*m,s)}
            5->{ink.strokeWidth=1f;for(i in 0 until size step 4){val t=i.toFloat();line(0f,t,s,t);line(t,0f,t,s)}}
            6->{val rng=java.util.Random(43);repeat(size*size/3){ink.alpha=rng.nextInt(2*p.strength+1);c.drawPoint(s*rng.nextFloat(),s*rng.nextFloat(),ink)}}
            7->{line(.7f*m,m,1.3f*m,m);line(m,.7f*m,m,1.3f*m)}
            9->line(0f,s,s,0f)
        }
        return Paint(Paint.FILTER_BITMAP_FLAG).apply{
            shader=BitmapShader(b,Shader.TileMode.REPEAT,Shader.TileMode.REPEAT)
            cache.set(p.copy() to this)
        }
    }
    val checker by lazy{
        val b=Bitmap.createBitmap(32,32,Bitmap.Config.ARGB_8888)
        b.eraseColor(0xffeeeeee.toInt())
        val p=Paint().apply{color=0xffcccccc.toInt()}
        Canvas(b).run{drawRect(0f,0f,16f,16f,p);drawRect(16f,16f,32f,32f,p)}
        Paint().apply{shader=BitmapShader(b,Shader.TileMode.REPEAT,Shader.TileMode.REPEAT)}
    }
    fun draw(c:Canvas,p:Paper,w:Float,h:Float,tint:Int=Color.WHITE) {
        if(!p.visible)return
        c.drawRect(0f,0f,w,h,Paint().apply{color=if(p.custom)p.color else tint})
        if(p.pattern!=0)c.drawRect(0f,0f,w,h,tile(p))
    }
}

internal object Layers {
    val names=arrayOf("Normal","Alpha Mask","Inverse Alpha Mask","Darken","Multiply","Color Burn","Linear Burn","Lighten",
        "Screen","Color Dodge","Linear Dodge (Add)","Glow","Soft Glow","Overlay","Soft Light","Hard Light",
        "Hue","Saturation","Color","Luminosity","Difference","Exclusion")
    private fun paint(l:ArtLayer):Paint=Paint().apply{
        alpha=(l.opacity*255+50)/100
        if(Build.VERSION.SDK_INT>=29)blendMode=when(l.blend){
            1->BlendMode.DST_IN;2->BlendMode.DST_OUT;3->BlendMode.DARKEN;4->BlendMode.MULTIPLY
            5->BlendMode.COLOR_BURN;7->BlendMode.LIGHTEN;8->BlendMode.SCREEN;9->BlendMode.COLOR_DODGE
            10->BlendMode.PLUS;13->BlendMode.OVERLAY;14->BlendMode.SOFT_LIGHT;15->BlendMode.HARD_LIGHT
            16->BlendMode.HUE;17->BlendMode.SATURATION;18->BlendMode.COLOR;19->BlendMode.LUMINOSITY
            20->BlendMode.DIFFERENCE;21->BlendMode.EXCLUSION;else->BlendMode.SRC_OVER
        }else xfermode=PorterDuffXfermode(when(l.blend){
            1->PorterDuff.Mode.DST_IN;2->PorterDuff.Mode.DST_OUT;3,5,6->PorterDuff.Mode.DARKEN
            4->PorterDuff.Mode.MULTIPLY;7->PorterDuff.Mode.LIGHTEN;8,9,12->PorterDuff.Mode.SCREEN
            10,11->PorterDuff.Mode.ADD;13->PorterDuff.Mode.OVERLAY;else->PorterDuff.Mode.SRC_OVER
        })
    }
    fun layer(c:Canvas,p:SketchProjectState,l:ArtLayer,t:Float,vm:BrushShaderVM,
              mesh:MotionMesh?=null,scale:Float=1f,draw:((Bitmap)->Unit)?=null) {
        val w=p.width.toFloat();val h=p.height.toFloat()
        for(pass in l.passes){
            val save=if(pass.op==0)0 else c.saveLayer(0f,0f,w,h,Paint().apply{
                xfermode=PorterDuffXfermode(if(pass.op==1)PorterDuff.Mode.SRC_ATOP else PorterDuff.Mode.DST_OUT)})
            pass.pixels?.let{if(draw!=null)draw(it) else c.drawBitmap(it,0f,0f,null)}
            if(pass.tracks.isNotEmpty()){
                if(Build.VERSION.SDK_INT>=34 && mesh!=null)
                    mesh.render(c,pass.tracks,pass.pixels?:p.ensureCanvasBitmap(),t,scale,true)
                else vm.motion.render(c,null,pass.tracks,pass.pixels,t)
            }
            if(save!=0)c.restoreToCount(save)
        }
    }
    fun compose(c:Canvas,p:SketchProjectState,t:Float,vm:BrushShaderVM,tint:Int=Color.WHITE,mesh:MotionMesh?=null,
                scale:Float=1f,draw:((Bitmap)->Unit)?=null,output:Bitmap?=null) {
        val w=p.width.toFloat();val h=p.height.toFloat()
        val special=p.book.layers.any{it.shown && it.blend in specials}
        if(special && output==null){
            val image=p.compositeBuffer()
            image.eraseColor(0)
            compose(Canvas(image),p,t,vm,tint,output=image)
            if(draw!=null)draw(image) else c.drawBitmap(image,0f,0f,null)
            return
        }
        val isolate=output==null && p.book.layers.any{it.shown && it.blend!=0}
        val stack=if(isolate)c.saveLayer(0f,0f,w,h,null) else 0
        Papers.draw(c,p.book.paper,w,h,tint)
        var li=0
        while(li<p.book.layers.size){
            val l=p.book.layers[li++]
            if(!l.shown || l.opacity==0){
                while(li<p.book.layers.size && p.book.layers[li].clipping)li++
                continue
            }
            val hasClip=li<p.book.layers.size && p.book.layers[li].clipping
            if(output!=null && l.blend in specials && !hasClip){
                val src=effectBuffer(output)
                src.eraseColor(0)
                val sc=Canvas(src)
                sc.scale(output.width/w,output.height/h)
                layer(sc,p,l,t,vm)
                combine(output,src,l.blend,l.opacity)
                continue
            }
            val clipGroupSave=if(hasClip)c.saveLayer(0f,0f,w,h,null) else 0
            val solo=l.opacity!=100 || l.blend!=0 || l.passes.any{it.op!=0 || it.tracks.any{st->st.isErase}}
            val save=if(solo)c.saveLayer(0f,0f,w,h,paint(l)) else 0
            layer(c,p,l,t,vm,mesh,scale,draw)
            if(solo)c.restoreToCount(save)
            while(li<p.book.layers.size && p.book.layers[li].clipping){
                val cl=p.book.layers[li++]
                if(!cl.shown || cl.opacity==0)continue
                val cp=paint(cl).apply{xfermode=PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)}
                val cs=c.saveLayer(0f,0f,w,h,cp)
                layer(c,p,cl,t,vm,mesh,scale,draw)
                c.restoreToCount(cs)
            }
            if(hasClip)c.restoreToCount(clipGroupSave)
        }
        if(isolate)c.restoreToCount(stack)
    }
    private val specials=intArrayOf(6,11,12)
    private val scratch=ThreadLocal<java.lang.ref.WeakReference<Bitmap>>()
    private fun effectBuffer(dest:Bitmap):Bitmap{
        scratch.get()?.get()?.let{if(it.width==dest.width && it.height==dest.height && !it.isRecycled)return it}
        return Bitmap.createBitmap(dest.width,dest.height,Bitmap.Config.ARGB_8888).also{scratch.set(java.lang.ref.WeakReference(it))}
    }
    fun combine(dst:Bitmap,src:Bitmap,mode:Int,opacity:Int){
        if(InkCore.available){InkCore.blend(dst,src,mode,opacity);return}
        val a=IntArray(dst.width);val b=IntArray(dst.width)
        for(y in 0 until dst.height){
            dst.getPixels(a,0,a.size,0,y,a.size,1);src.getPixels(b,0,b.size,0,y,b.size,1)
            for(x in a.indices){
                val f=(b[x] ushr 24)*opacity/25500f
                if(f==0f)continue
                val d=(a[x] ushr 24)/255f;val alpha=f+d*(1-f)
                fun ch(shift:Int):Int{
                    val v=((a[x] ushr shift) and 255)/255f;val u=((b[x] ushr shift) and 255)/255f
                    val glow=min(1f,u*u/max(.001f,1-v))
                    val mix=when(mode){6->max(0f,u+v-1);11->glow;else->(glow+v+u-u*v)*.5f}
                    return (((1-f)*d*v+(1-d)*f*u+d*f*mix)*255/alpha).roundToInt().coerceIn(0,255) shl shift
                }
                a[x]=((alpha*255).roundToInt() shl 24) or ch(16) or ch(8) or ch(0)
            }
            dst.setPixels(a,0,a.size,0,y,a.size,1)
        }
    }
}

internal fun SketchProjectState.frame(b:Bitmap,t:Float,vm:BrushShaderVM,opaque:Boolean=false,tint:Int=Color.WHITE){
    b.eraseColor(0)
    val c=Canvas(b)
    c.scale(b.width.toFloat()/width,b.height.toFloat()/height)
    Layers.compose(c,this,t,vm,tint,output=b)
    if(opaque)c.drawColor(Color.WHITE,PorterDuff.Mode.DST_OVER)
}
