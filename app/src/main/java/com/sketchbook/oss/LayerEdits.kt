package com.sketchbook.oss

import android.graphics.*
import kotlin.math.*

/** Build replacement passes first, then publish the entire operation as a single undo step. */
internal object LayerEdits {
    val filters=listOf("Grayscale","Invert","More contrast","Less contrast","Brighten","Darken","More saturation","Warm","Cool","Tint with brush color")
    private fun matrix(which:Int,color:Int):ColorMatrix {
        fun levels(r:Float,g:Float,b:Float,delta:Float=0f)=ColorMatrix(floatArrayOf(
            r,0f,0f,0f,delta,0f,g,0f,0f,delta,0f,0f,b,0f,delta,0f,0f,0f,1f,0f))
        return when(which){
            0->ColorMatrix().apply{setSaturation(0f)}
            1->levels(-1f,-1f,-1f,255f)
            2->levels(1.25f,1.25f,1.25f,-32f)
            3->levels(.8f,.8f,.8f,25.5f)
            4->levels(1f,1f,1f,25f)
            5->levels(1f,1f,1f,-25f)
            6->ColorMatrix().apply{setSaturation(1.3f)}
            7->levels(1.1f,1f,.86f)
            8->levels(.86f,1f,1.1f)
            9->levels(0f,0f,0f).apply{array[4]=Color.red(color).toFloat();array[9]=Color.green(color).toFloat();array[14]=Color.blue(color).toFloat()}
            else->error("Unknown filter")
        }
    }
    fun adjust(doc:SketchProjectState,which:Int,color:Int){
        val l=doc.active
        check(!l.locked && doc.canAdd(l.passes.size))
        val filter=matrix(which,color)
        val paint=Paint().apply{colorFilter=ColorMatrixColorFilter(filter)}
        fun map(c:Int):Int{
            val m=filter.array
            fun channel(i:Int)=(m[i]*Color.red(c)+m[i+1]*Color.green(c)+m[i+2]*Color.blue(c)+m[i+4]).roundToInt().coerceIn(0,255)
            return Color.rgb(channel(0),channel(5),channel(10))
        }
        val changed=l.passes.map{p->
            if(p.op==2)p.snapshot() else{
                val b=Bitmap.createBitmap(doc.width,doc.height,Bitmap.Config.ARGB_8888)
                p.pixels?.let{Canvas(b).drawBitmap(it,0f,0f,paint)}
                val tracks=p.tracks.mapTo(ArrayList()){st->
                    if(st.isErase)st else st.copy(color=map(st.color),nodes=st.nodes.duplicate())
                }
                Pass(b,tracks,p.op)
            }
        }
        doc.pushUndoSnapshot()
        l.passes.clear();l.passes.addAll(changed)
        doc.select(doc.book.index);doc.isDirty=true
    }

    /** Fit inside the current page. Opening a project via the main menu keeps its editable stack. */
    fun insert(doc:SketchProjectState,name:String,data:ImportResult):Boolean{
        if(!doc.canAdd() || doc.book.layers.size>=128)return false
        val b=data.bitmap
        val scale=min(doc.width.toFloat()/b.width,doc.height.toFloat()/b.height)
        val dx=(doc.width-b.width*scale)/2
        val dy=(doc.height-b.height*scale)/2
        val target=Bitmap.createBitmap(doc.width,doc.height,Bitmap.Config.ARGB_8888)
        val c=Canvas(target)
        c.translate(dx,dy);c.scale(scale,scale);c.clipRect(0,0,b.width,b.height)
        if(data.book!=null || data.strokes.isNotEmpty()){
            val imported=SketchProjectState(name,b.width,b.height)
            if(data.book!=null)imported.book=data.book else{
                imported.canvasBitmap=b
                imported.temporalStrokes.addAll(data.strokes)
                imported.book.paper.visible=false
            }
            Layers.compose(c,imported,data.clock,BrushShaderVM())
        }else c.drawBitmap(b,0f,0f,Paint(Paint.FILTER_BITMAP_FLAG))
        doc.pushUndoSnapshot()
        doc.book.layers.add(ArtLayer(name.ifBlank{"Image"}.take(96),passes=mutableListOf(Pass(target))))
        doc.select(doc.book.layers.lastIndex);doc.isDirty=true
        return true
    }
}
