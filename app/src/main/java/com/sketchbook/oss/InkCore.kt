package com.sketchbook.oss

import android.graphics.*
import kotlin.math.*

internal object InkCore {
    val available by lazy {
        try { System.loadLibrary("sketch"); true }
        catch (e: LinkageError) { RunLog.error("native_load",e); false }
        catch (e: SecurityException) { RunLog.error("native_load",e); false }
    }
    external fun deposit(b:Bitmap,d:FloatArray,count:Int,color:Int,style:Int,erase:Boolean,
        hard:Float,grain:Float,ratio:Float,angle:Float,spacing:Float,carry:Int):Long
    external fun blend(dst:Bitmap,src:Bitmap,mode:Int,opacity:Int)
    external fun readTiff(path:String,target:Bitmap?):Long
}

// Each queue has a single owner. Undo captures all affected tiles before the native write.
internal class InkQueue {
    private val buf=FloatArray(256*5)
    private var count=0
    private var target:Bitmap?=null
    private var tool:SketchBrushItem?=null
    private var holder:IntArray?=null
    private var erase=false
    private var color=0
    private var mode=0
    private var broken=false
    var batches=0L
    var dabs=0L
    var nanos=0L

    private fun style(b:SketchBrushItem):Int = when (b.brushType) {
        SketchBrushType.SMUDGE -> 8
        SketchBrushType.ERASER -> 9
        else -> when(b.iconStyle) {
            BrushIconStyle.SOFT_ERASER,BrushIconStyle.HARD_ERASER -> 9
            BrushIconStyle.WOOD_PENCIL -> 1
            BrushIconStyle.CHISEL_MARKER -> 2
            BrushIconStyle.AIRBRUSH -> 3
            BrushIconStyle.ROUND_BRUSH -> 4
            BrushIconStyle.PASTEL_BLOCK,BrushIconStyle.CHARCOAL_STICK -> 5
            BrushIconStyle.FLAT_BRISTLE -> 6
            BrushIconStyle.FAN_BRUSH -> 7
            else -> if(b.brushType==SketchBrushType.MARKER) 2 else 0
        }
    }

    fun add(b:Bitmap,t:SketchBrushItem,x:Float,y:Float,r:Float,a:Int,p:Float,
            tint:Int,remove:Boolean,carry:IntArray?):Boolean {
        if (broken || !InkCore.available || !b.isMutable || b.config!=Bitmap.Config.ARGB_8888) return false
        if(count==256 || target!==b || tool!==t || tint!=color || erase!=remove || carry!==holder) flush()
        if(broken)return false
        if(count==0){
            target=b; tool=t; holder=carry; mode=style(t); color=tint; erase=remove
        }
        val j=count++*5
        buf[j]=x;buf[j+1]=y;buf[j+2]=r;buf[j+3]=a/255f;buf[j+4]=p
        return true
    }

    fun flush(){
        if(count==0)return
        val b=checkNotNull(target)
        val t=checkNotNull(tool)
        val start=System.nanoTime()
        val ratio=(t.roundness*.01f).coerceIn(.12f,1f)
        val result=try {
            InkCore.deposit(b,buf,count,color,mode,erase,t.hardness*.01f,t.grainStrength*.01f,
                ratio,t.rotation*.017453292f,t.spacing*.01f,holder?.get(0)?:color)
        } catch(e:LinkageError){ RunLog.error("ink_jni",e);-1L }
        if(result<0) {
            broken=true
            RunLog.event("ink unavailable, using Canvas")
            val c=Canvas(b)
            val paint=Paint(1).apply { color=this@InkQueue.color
                if(erase) xfermode=PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }
            for(i in 0 until count) {
                val j=5*i; val r=buf[j+2]
                paint.alpha=(buf[j+3]*255).roundToInt()
                c.save(); c.translate(buf[j],buf[j+1]); c.rotate(t.rotation)
                c.drawOval(-r,-r*ratio,r,r*ratio,paint);c.restore()
            }
        } else if(mode==8)holder?.set(0,result.toInt())
        dabs+=count; batches++; nanos+=System.nanoTime()-start
        count=0; target=null; tool=null; holder=null
    }
}
