package com.sketchbook.oss

import android.content.Intent
import android.graphics.*
import android.media.MediaFormat
import android.view.*
import java.io.*
import kotlin.math.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StudioTest {
    @Test fun brushPortraits(){
        val renderer=BrushPortraits()
        val box=RectF(0f,0f,172f,172f)
        val preview=Bitmap.createBitmap(172,172,Bitmap.Config.ARGB_8888)
        val cv=Canvas(preview)
        val px=IntArray(172*172)
        val checks=mutableSetOf<Int>()
        for(set in DefaultBrushCatalog.createDefaultSets().take(2))for(brush in set.brushes){
            preview.eraseColor(0)
            check(renderer.draw(cv,box,brush.id))
            preview.getPixels(px,0,172,0,0,172,172)
            check(px.count{it!=0}>900 && checks.add(px.contentHashCode())){brush.name}
        }
        check(checks.size==39 && !renderer.draw(cv,box,"custom"))
        preview.recycle()
    }

    @Test fun insertAndEditWithUndo(){
        val doc=SketchProjectState("Page",192,192)
        val b=Bitmap.createBitmap(96,48,Bitmap.Config.ARGB_8888)
        b.eraseColor(Color.GREEN)
        check(LayerEdits.insert(doc,"Sample",ImportResult(b)))
        check(doc.book.layers.size==2 && doc.active.name=="Sample")
        check(doc.ensureCanvasBitmap().getPixel(30,20)==0 && doc.ensureCanvasBitmap().getPixel(64,60)==Color.GREEN)
        val st=DiagnosticsTests.sample(MotionSet.codes[29],24).copy(color=Color.RED)
        doc.temporalStrokes.add(st)
        for(i in LayerEdits.filters.indices){
            LayerEdits.adjust(doc,i,Color.CYAN)
            check(doc.temporalStrokes.single().nodes.size==24)
            check(doc.ensureCanvasBitmap().getPixel(30,20)==0)
            if(i==1)check(doc.temporalStrokes.single().color==Color.CYAN)
            if(i==9)check(doc.temporalStrokes.single().color==Color.CYAN && doc.ensureCanvasBitmap().getPixel(64,60)==Color.CYAN)
            check(doc.undo())
            check(doc.ensureCanvasBitmap().getPixel(64,60)==Color.GREEN && doc.temporalStrokes.single().color==Color.RED)
        }
        check(doc.undo() && doc.book.layers.size==1)
        check(doc.redo() && doc.book.layers.size==2)
        doc.releaseAll();b.recycle()
    }
    @Test fun allMotionInLayeredProject(){
        val f=File.createTempFile("motion-",".tif",ctx.cacheDir)
        val doc=SketchProjectState("Page",192,192)
        try{
            doc.ensureCanvasBitmap()
            val base=doc.compositeBuffer()
            doc.book.paper.apply{custom=true;pattern=4;pitch=96;color=Color.CYAN}
            for((i,code) in MotionSet.codes.withIndex()){
                if(i%10==9)check(doc.addLayer())
                doc.temporalStrokes.add(DiagnosticsTests.sample(code,26))
            }
            doc.active.apply{opacity=77;blend=11;locked=true;label=16}
            val vm=BrushShaderVM()
            doc.frame(base,.7f,vm)
            ProjectReader.saveBook(f,base,doc,.7f)
            val load=ProjectReader.decode(f)
            val other=SketchProjectState("Copy",192,192)
            other.book=checkNotNull(load.book)
            check(other.book.tracks().map{it.kernel}==(0..29).toList())
            check(other.active.locked && other.active.opacity==77 && other.active.label==16 && other.active.blend==11)
            check(other.book.paper==doc.book.paper)
            val result=other.compositeBuffer()
            other.frame(result,load.clock,vm)
            check(result.sameAs(base))
            other.releaseAll()
        }finally{f.delete();doc.releaseAll()}
    }
    private val ctx get()=RuntimeEnvironment.getApplication()
    @Test fun mixedOrderAndLayeredTiff(){
        val f=File.createTempFile("layers-",".tif",ctx.cacheDir)
        try{DiagnosticsTests.layerProbe(f)}finally{f.delete()}
    }
    @Test fun motionPalette(){
        val doc=SketchProjectState("Pigment",192,192)
        val b=doc.ensureCanvasBitmap()
        val vm=BrushShaderVM()
        val data=IntArray(192*192)
        val signatures=HashSet<Int>()
        check(MotionSet.create().brushes.size==30)
        for((i,code)in MotionSet.codes.withIndex()){
            val st=DiagnosticsTests.sample(code,45).copy(color=Color.MAGENTA)
            check(st.kernel==i){"Wrong program $i"}
            fun sample(time:Float):Int{
                b.eraseColor(0)
                vm.motion.render(Canvas(b),null,listOf(st),null,time)
                b.getPixels(data,0,192,0,0,192,192)
                val solid=data.filter{Color.alpha(it)>64}
                check(solid.isNotEmpty()){"Empty $i"}
                check(solid.all{Color.red(it)>=253 && Color.blue(it)>=253 && Color.green(it)<=2}){"Recolored $i"}
                return data.contentHashCode()
            }
            val h=sample(.15f)
            check(signatures.add(h)){"Duplicate $i"}
            check(h!=sample(.86f)){"Static $i"}
        }
        doc.releaseAll()
    }
    @Test fun blendsAndPaper(){
        val doc=SketchProjectState("Blends",126,122)
        val out=doc.compositeBuffer()
        val vm=BrushShaderVM()
        doc.ensureCanvasBitmap().eraseColor(Color.rgb(33,192,123))
        check(doc.addLayer())
        doc.ensureCanvasBitmap().eraseColor(Color.rgb(179,78,23))
        for(i in Layers.names.indices){
            doc.active.blend=i
            doc.frame(out,0f,vm)
            val v=out.getPixel(80,50)
            check(Color.alpha(v)==if(i==2)0 else 255){"Blend $i"}
            if(i==4)check(Color.red(v) in 22..24)
            if(i==6)check(Color.red(v)==0)
        }
        doc.book.layers.forEach{it.shown=false}
        val set=HashSet<Int>()
        for(i in Papers.names.indices){
            doc.book.paper.pattern=i
            doc.frame(out,0f,vm)
            val data=IntArray(126*122)
            out.getPixels(data,0,126,0,0,126,122)
            check(set.add(data.contentHashCode())){"Duplicate $i"}
        }
        doc.releaseAll()
    }
    @Test fun privateShareAndPng(){
        val p=SketchProjectState("Clip",128,128)
        p.book.paper.visible=false
        p.ensureCanvasBitmap().setPixel(12,10,Color.BLUE)
        for(fmt in listOf("PNG","TIF")){
            StudioShare.begin(true)
            ProjectStorageManager.exportStaticFormatToDevice(ctx,p,fmt).getOrThrow()
            val file=checkNotNull(StudioShare.finish())
            try {
                val intent=StudioShare.intent(ctx,file)
                check(intent.action==Intent.ACTION_SEND && intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION!=0)
                check(intent.clipData!!.getItemAt(0).uri.authority==ctx.packageName+".share")
                if(fmt=="PNG"){
                    val b=BitmapFactory.decodeFile(file.first.path)
                    check(b.getPixel(1,1)==0 && b.getPixel(12,10)==Color.BLUE)
                    b.recycle()
                }else check(ProjectReader.decode(file.first).book!=null)
            }finally{file.first.delete()}
        }
    }
    @Test fun videoParameters(){
        val m=MediaFormat()
        val packet=byteArrayOf(1,0,0,0,1,103,23,0,0,0,1,104,12,0,0,0,1,101,45)
        check(SoftMovie.slice(packet,m)==13)
        check(m.getByteBuffer("csd-0")!!.remaining()==6 && m.getByteBuffer("csd-1")!!.remaining()==6)
        check(runCatching{SoftMovie.slice(packet.copyOf(10),m)}.isFailure)
    }
    @Test fun panelTapsAndLiveBackground(){
        val ctrl=Robolectric.buildActivity(android.app.Activity::class.java)
        val old=Thread.getDefaultUncaughtExceptionHandler()
        try{
            val a=ctrl.setup().get()
            val view=SketchWorkspaceView(a,object:SketchWorkspaceView.HostCallbacks{
                override fun onRequestImportImage(){}
                override fun onBeginInlineEdit(field:InlineEditField,bounds:RectF,initialText:String,numeric:Boolean,centered:Boolean,textSizePx:Float,textColor:Int,bgColor:Int){}
                override fun onEndInlineEdit(){}
            })
            view.project=SketchProjectState("Panel",1080,2408)
            view.layout(0,0,1080,2408)
            val b=Bitmap.createBitmap(1080,2408,Bitmap.Config.ARGB_8888)
            val c=Canvas(b)
            var t=100L
            fun tap(x:Int,y:Int){
                view.draw(c)
                for(action in listOf(MotionEvent.ACTION_DOWN,MotionEvent.ACTION_UP)){
                    val e=MotionEvent.obtain(t,t+action*30L,action,x.toFloat(),y.toFloat(),0)
                    view.onTouchEvent(e);e.recycle()
                }
                view.draw(c);t+=80L
            }
            tap(875,60);check(view.studio.open)
            tap(948,187);check(view.project.book.index==1)
            val l=view.project.active
            check(l.passes.first().pixels!!.getPixel(10,10)==0)
            tap(858,1652);check(!l.shown)
            tap(858,1652);check(l.shown)
            tap(858,1804);check(l.preserve)
            tap(858,1804);check(!l.preserve)
            tap(836,150);tap(543,1200);check(view.studio.open)
            tap(836,150);tap(543,1200);check(!view.studio.open)
            val modal=view.brushAndColorModal
            val brush=modal.colorState.currentColor
            modal.paperMenu();modal.colorState.setFromColorInt(Color.CYAN,true)
            view.draw(c);check(view.project.book.paper.color==Color.CYAN)
            view.popupState=TopPopupState.NONE
            view.draw(c);check(modal.colorState.currentColor==brush)
            b.recycle()
        }finally{ctrl.pause().stop().destroy();Thread.setDefaultUncaughtExceptionHandler(old)}
    }
}
