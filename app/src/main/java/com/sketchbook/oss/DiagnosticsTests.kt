package com.sketchbook.oss

import android.annotation.TargetApi
import android.content.Context
import android.graphics.*
import android.os.Build
import android.media.ImageReader
import java.io.*
import kotlin.math.*

/** All checks own their buffers, VMs and file handles. No calls to gallery publication. */
internal object DiagnosticsTests {
    internal fun codes()=ModCoreEngine.DEFAULT_MULTI_BUNDLE_SCRIPT.lineSequence()
        .filter{it.contains("mode=\"vm_anim\"")}
        .map{it.substringAfter("code=\"").substringBefore("\"")}.toList()
    fun sample(code:String,n:Int):TemporalAnimatedStroke {
        val stroke=TemporalAnimatedStroke(0xff9738e0.toInt(),3.6f,8f,2,45f,code)
        repeat(n){ i->
            val a=i*.3f
            stroke.nodes.add(TemporalDabNode(14f+(i%20)*9f,20f+((i/20)%10)*14f,
                -sin(a),cos(a),9f+i%4,193,i*.35f,cos(a),sin(a),a*57.29578f,.75f,i))
        }
        return stroke
    }
    internal fun layerProbe(tmp:File) {
        val doc=SketchProjectState("Layer check",192,192)
        val b=Bitmap.createBitmap(192,192,Bitmap.Config.ARGB_8888)
        val vm=BrushShaderVM()
        val ink=Color.rgb(35,78,224)
        val t=.65f
        try{
            doc.book.paper.visible=false
            doc.book.labels[2]="Foreground"
            doc.active.label=3
            doc.ensureCanvasBitmap()
            check(doc.beginPaint(true,false))
            doc.temporalStrokes.add(sample(MotionSet.codes[2],12).copy(color=ink))
            doc.frame(b,t,vm)
            val pixels=IntArray(192*192)
            b.getPixels(pixels,0,192,0,0,192,192)
            val k=pixels.indexOfFirst{Color.alpha(it)>140}
            check(k>=0)
            val x=k%192;val y=k/192
            check(Color.blue(pixels[k])>200)
            check(doc.beginPaint(false,false))
            doc.history.disc(x.toFloat(),y.toFloat(),2f)
            doc.canvasBitmap!!.setPixel(x,y,Color.RED)
            fun pixel():Int{doc.frame(b,t,vm);return b.getPixel(x,y)}
            check(pixel()==Color.RED)
            check(doc.undo() && pixel()==pixels[k] && doc.redo() && pixel()==Color.RED)
            doc.active.preserve=true
            check(!doc.beginPaint(false,true))
            check(doc.beginPaint(false,false))
            doc.raster().drawColor(Color.GREEN)
            check(pixel()==Color.GREEN && b.getPixel(191,191)==0)
            doc.active.preserve=false
            check(doc.beginPaint(false,true))
            doc.canvasBitmap!!.setPixel(x,y,Color.WHITE)
            check(pixel()==0)
            check(doc.undo() && pixel()==Color.GREEN)
            check(doc.addLayer() && doc.book.index==1 && pixel()==Color.GREEN)
            doc.active.name="Overlay"
            doc.canvasBitmap!!.setPixel(x,y,Color.BLUE)
            check(pixel()==Color.BLUE)
            doc.active.shown=false
            check(!doc.beginPaint(false,false) && pixel()==Color.GREEN)
            ProjectReader.saveBook(tmp,b,doc,t)
            val loaded=ProjectReader.decode(tmp)
            val copy=SketchProjectState("Copy",192,192)
            copy.book=checkNotNull(loaded.book)
            check(copy.book.layers.size==2 && copy.book.index==1 && !copy.active.shown)
            check(copy.active.name=="Overlay" && copy.book.layers.first().label==3 && copy.book.labels[2]=="Foreground")
            check(copy.book.tracks().single().color==ink && !copy.book.paper.visible)
            val second=copy.compositeBuffer()
            copy.frame(second,t,vm)
            check(second.sameAs(b))
            copy.releaseAll()
            RandomAccessFile(tmp,"rw").use{it.seek(it.length()-16);it.writeLong(-1)}
            val damaged=ProjectReader.decode(tmp,logFailure=false)
            check(damaged.book==null && damaged.strokes.isEmpty() && damaged.bitmap.getPixel(x,y)==Color.GREEN)
            damaged.bitmap.recycle()
        }finally{b.recycle();doc.releaseAll()}
    }

    fun run(ctx:Context,deep:Boolean):String {
        var passed=0;var failed=0
        fun test(label:String,f:()->Unit){
            val start=System.nanoTime()
            try {
                f()
                RunLog.event("TEST PASS $label us=${(System.nanoTime()-start)/1000}");passed++
            }catch(t:Throwable){
                RunLog.error("TEST FAIL $label",t);failed++
            }
        }
        val p=SketchProjectState("Self-test",192,192)
        val b=p.ensureCanvasBitmap()
        val out=Bitmap.createBitmap(192,192,Bitmap.Config.ARGB_8888)
        val vm=BrushShaderVM()
        val codes=codes()
        val tmp=File.createTempFile("check-", ".tif",ctx.cacheDir)
        try{
            test("Layer order, lock, undo and TIFF"){layerProbe(tmp)}
            test("history"){
                p.pushUndoSnapshot();p.history.disc(10f,20f,10f)
                b.setPixel(10,20,Color.BLUE)
                check(p.undo() && b.getPixel(10,20)==0 && p.redo() && b.getPixel(10,20)==Color.BLUE)
            }
            val catalog=DefaultBrushCatalog.createDefaultSets().first().brushes
            test("sampling"){
                val sampler=StrokeSampler();sampler.reset(.1f)
                var count=0
                sampler.segment(0.0,0.0,30.0,10.0,120.0,42.0,1f,catalog.first(),false){x,y,u,v,q->
                    check(x.isFinite() && y.isFinite() && abs(u*u+v*v-1f)<.001f && q in 0f..1f);count++
                };check(count>20)
            }
            val q=InkQueue()
            val black=0xff000000.toInt()
            val carry=intArrayOf(black)
            if(!InkCore.available) test("native load"){error("Missing native engine")}
            else {
                for(brush in catalog)test("native ${brush.id} ${brush.iconStyle}"){
                    val remove=brush.brushType==SketchBrushType.ERASER
                    out.eraseColor(if(remove) Color.WHITE else Color.TRANSPARENT)
                    repeat(if(deep)96 else 5){i->
                        check(q.add(out,brush,94f+i%5,92f+i%7,13f,220,.9f,black,remove,carry))
                    }
                    q.flush()
                    val points=IntArray(15*15)
                    out.getPixels(points,0,15,88,88,15,15)
                    check(points.any { if(remove)Color.alpha(it)<255 else Color.alpha(it)>0 })
                }
                RunLog.event("TEST ${catalog.size} tools calls=${q.batches} stamps=${q.dabs} us=${q.nanos/1000}")
            }
            test("built-in motion"){check(codes.size==8 && MotionSet.codes.distinct().size==30)}
            val tracks=MotionSet.codes.map{sample(it,if(deep)96 else 12)}
            for((index,st) in tracks.withIndex())test("motion $index"){
                check(st.kernel==index)
                out.eraseColor(0)
                vm.motion.render(Canvas(out),null,listOf(st),b,.65f)
                val data=IntArray(192*192);out.getPixels(data,0,192,0,0,192,192)
                check(data.any{it!=0})
                if(deep && index in 1..8){
                    out.eraseColor(0)
                    vm.motion.render(Canvas(out),null,listOf(st.copy(vmCode=st.vmCode+" ")),b,.65f)
                    val ref=IntArray(data.size);out.getPixels(ref,0,192,0,0,192,192)
                    var diff=0L;var total=0L
                    for(i in data.indices){diff+=abs((data[i] ushr 24)-(ref[i] ushr 24));total+=ref[i] ushr 24}
                    RunLog.event("TEST mode=$index VM alphaDeltaPermille=${diff*1000/max(1L,total)}")
                    check(total>0 && diff*10<total)
                }
            }
            test("flat TIFF"){
                b.setPixel(100,19,0x8000ff00.toInt())
                tmp.outputStream().use{ProjectStorageManager.writeSketchbookTiff(b,it,b.width,b.height)}
                val copy=ProjectReader.decode(tmp)
                try{check(copy.bitmap.sameAs(b))}finally{copy.bitmap.recycle()}
            }
            test("editable TIFF"){
                ProjectReader.save(tmp,out,b,tracks,1.25f)
                val saved=ProjectReader.decode(tmp)
                try{
                    check(saved.bitmap.sameAs(b) && saved.clock==1.25f && saved.strokes.size==tracks.size)
                    for(i in tracks.indices) {
                        val st=saved.strokes[i]
                        check(st.kernel==i && st.nodes.size==tracks[i].nodes.size)
                        for(j in 0 until st.nodes.size)check(st.nodes[j]==tracks[i].nodes[j])
                    }
                }finally{saved.bitmap.recycle()}
            }
            if(deep) {
                test("libtiff"){
                    check(InkCore.available)
                    check(InkCore.readTiff(tmp.absolutePath,null)==(192L shl 32)+192)
                    check(InkCore.readTiff(tmp.absolutePath,b)!=0L)
                    check(b.sameAs(out))
                }
                test("corrupted trailer"){
                    RandomAccessFile(tmp,"rw").use{it.seek(it.length()-16);it.writeLong(-1L)}
                    val result=ProjectReader.decode(tmp,logFailure=false)
                    try{check(result.strokes.isEmpty() && result.bitmap.sameAs(out))}finally{result.bitmap.recycle()}
                }
                test("animated GIF"){
                    ProjectStorageManager.writeGif(tmp,192,192,8,5,b,tracks,Color.WHITE,0f,20){_,_->}
                    val decoded=checkNotNull(BitmapFactory.decodeFile(tmp.absolutePath))
                    try{check(decoded.width==192 && decoded.height==192)}finally{decoded.recycle()}
                }
                if(Build.VERSION.SDK_INT>=34)test("hardware mesh"){exerciseMesh(tracks)}
                for(web in listOf(false,true))test(if(web)"WebM" else "MP4"){
                    ProjectStorageManager.encodeHighBitrateVideo(ctx,"check",192,192,b,tracks,Color.WHITE,
                        0f,.5f,web,{_,_->},true).getOrThrow()
                }
                for(web in listOf(false,true)) test(if(web)"screen-size WebM" else "screen-size MP4"){
                    val (w,h)=SketchProjectState.getHardwareScreenResolution(ctx)
                    val doc=SketchProjectState("Probe",w,h)
                    try{
                        doc.temporalStrokes.add(tracks.first())
                        ProjectStorageManager.encodeHighBitrateVideo(ctx,"probe",w,h,doc.ensureCanvasBitmap(),doc.temporalStrokes,
                            Color.WHITE,0f,.1f,web,{_,_->},true,doc).getOrThrow()
                    }finally{doc.releaseAll()}
                }
            }
        }finally{tmp.delete();out.recycle();p.releaseAll()}
        return "$passed passed • $failed failed"
    }

    internal fun stressScene(tracks:List<TemporalAnimatedStroke>)=List(16){ col ->
        val mode=if(col%2==0)2 else 6
        val track=tracks[mode].copy(color=Color.HSVToColor(floatArrayOf(27f*col,.8f,.92f)),nodes=MotionNodes())
        for(i in 0 until 192){
            val phase=i*.074f+col*.66f
            val dx=5.4f*cos(phase)
            val norm=hypot(dx,11.8f)
            val tx=dx/norm;val ty=11.8f/norm
            track.nodes.add(TemporalDabNode(100f+col*58f+73f*sin(phase),72f+i*11.8f,
                -ty,tx,24f+(i%5),211,i*.35f,tx,ty,atan2(ty,tx)*57.29578f,.85f,i))
        }
        track
    }

    @TargetApi(34)
    private fun exerciseMesh(tracks:List<TemporalAnimatedStroke>) {
        val w=864;val h=1920
        val reader=ImageReader.newInstance(w,h,PixelFormat.RGBA_8888,3)
        val renderer=HardwareRenderer()
        val node=RenderNode("Sketch check")
        val mesh=MotionMesh()
        val empty=Bitmap.createBitmap(192,192,Bitmap.Config.ARGB_8888)
        try {
            node.setPosition(0,0,w,h);renderer.setSurface(reader.surface)
            renderer.setContentRoot(node);renderer.setOpaque(false)
            val dense=stressScene(tracks)
            val times=LongArray(24)
            var prev=0L
            for(frame in 0 until times.size+2){
                val t=System.nanoTime()
                val c=node.beginRecording()
                try{
                    c.drawColor(Color.TRANSPARENT,PorterDuff.Mode.CLEAR)
                    val scale=if(frame==0)2f else .72f
                    if(frame>0){c.translate(43f,93f);c.rotate(1.5f,389f,867f)}
                    c.scale(scale,scale)
                    mesh.render(c,if(frame==0)tracks else dense,empty,frame*.035f,scale)
                } finally{node.endRecording()}
                val flags=renderer.createRenderRequest().setWaitForPresent(true).syncAndDraw()
                check(flags and HardwareRenderer.SYNC_LOST_SURFACE_REWARD_IF_FOUND==0)
                val cost=(System.nanoTime()-t)/1000
                var image=reader.acquireLatestImage()
                for(retry in 1..25){
                    if(image!=null) break
                    Thread.sleep(2);image=reader.acquireLatestImage()
                }
                var painted=0
                val sum=checkNotNull(image).use{
                    val plane=it.planes.first();val bytes=plane.buffer
                    var hash=7L
                    for(y in 0 until h step 7)for(x in 0 until w step 7) {
                        val alpha=bytes.get(y*plane.rowStride+x*plane.pixelStride+3)
                        if(alpha.toInt()!=0)painted++
                        hash=hash*31+alpha
                    }
                    hash
                }
                RunLog.event("TEST GPU frame=$frame offscreenUs=$cost nodes=${mesh.submitted} reference=${mesh.fallback} built=${mesh.rebuilt} flags=$flags")
                check(painted>0)
                if(frame==0)check(mesh.submitted==tracks.filter{it.kernel!=3}.sumOf{it.nodes.size})
                if(frame>1) {
                    times[frame-2]=cost
                    check(mesh.submitted==3072 && mesh.rebuilt==0 && sum!=prev)
                }
                prev=sum
            }
            times.sort()
            RunLog.event("TEST zoomed out 1080x2408 scale=0.72 nodes=3072 offscreenCpuAndPresentUs median=${times[12]} p95=${times[22]} max=${times.last()}")
        } finally{
            renderer.destroy();reader.close();node.discardDisplayList();mesh.clear();empty.recycle()
        }
    }
}
