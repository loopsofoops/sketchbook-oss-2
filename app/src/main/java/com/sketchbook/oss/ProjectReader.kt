package com.sketchbook.oss

import android.content.Context
import android.graphics.*
import android.net.Uri
import java.io.*
import java.nio.*
import java.util.zip.*
import kotlin.math.*

internal data class ImportResult(val bitmap:Bitmap,val strokes:List<TemporalAnimatedStroke> = emptyList(),
    val clock:Float=0f,val status:String="Image",val book:Book?=null,val isTiff:Boolean=false)

/**
 * The leading standard TIFF image opens in other viewers. Project saves also contain a bounded,
 * versioned deflate stream of the transparent base and motion tracks. Version 2 includes layer order, metadata and the paper.
 */
internal object ProjectReader {
    private const val SIGNATURE=0x53424f5353303031L // SBOSS001
    private const val LAYERS=0x53424f5353303032L // SBOSS002
    private const val LAYERS_V3=0x53424f5353303033L // SBOSS003
    private const val NODES=1_000_000
    private const val MAX=8192
    private fun allowed(w:Int,h:Int)=w in 1..MAX && h in 1..MAX
    private fun rowBuffer(w:Int)=ByteBuffer.allocate(w*4).order(ByteOrder.BIG_ENDIAN)
    fun saveBook(file:File,flat:Bitmap,doc:SketchProjectState,time:Float,tint:Int=Color.WHITE) {
        val book=doc.book
        val tracks=book.tracks()
        val layer=doc.ensureCanvasBitmap()
        require(book.layers.size in 1..128 && book.layers.sumOf{it.passes.size}<=1024)
        require(flat.width==layer.width && flat.height==layer.height)
        require(tracks.size<=16384 && tracks.sumOf{it.nodes.size.toLong()}<=NODES)
        val temp=File.createTempFile("pending-", ".tmp",file.parentFile)
        try {
            val w=layer.width;val h=layer.height
            FileOutputStream(temp).use { stream ->
                ProjectStorageManager.writeSketchbookTiff(flat,stream,w,h)
                val offset=stream.channel.position()
                val zip=Deflater(Deflater.BEST_SPEED)
                val crc=CRC32()
                try {
                    val compressed=DeflaterOutputStream(stream,zip,65536)
                    val out=DataOutputStream(BufferedOutputStream(CheckedOutputStream(compressed,crc),65536))
                    out.writeInt(w);out.writeInt(h);out.writeFloat(time)
                    with(book.paper.let{if(it.custom)it else it.copy(color=tint,custom=true)}){
                        out.writeBoolean(visible);out.writeInt(color);out.writeInt(pattern)
                        out.writeInt(pitch);out.writeInt(strength);out.writeBoolean(custom)
                    }
                    for(name in book.labels)out.writeUTF(name.take(64))
                    out.writeInt(book.groups.size)
                    for(g in book.groups){out.writeInt(g.id);out.writeUTF(g.name.take(64));out.writeBoolean(g.collapsed)}
                    out.writeInt(book.layers.size);out.writeInt(book.index)
                    var textBytes=0
                    for(l in book.layers){
                        out.writeUTF(l.name.take(96));out.writeBoolean(l.shown);out.writeBoolean(l.locked)
                        out.writeBoolean(l.preserve);out.writeInt(l.opacity);out.writeInt(l.blend);out.writeInt(l.label)
                        out.writeBoolean(l.clipping);out.writeInt(l.groupId)
                        out.writeInt(l.passes.size)
                        for(pass in l.passes){
                            out.writeInt(pass.op);out.writeInt(pass.tracks.size)
                    for(st in pass.tracks) {
                        out.writeInt(st.color);out.writeFloat(st.speed);out.writeFloat(st.waveAmp)
                        out.writeInt(st.sparkCount);out.writeFloat(st.hueShift);out.writeBoolean(st.isErase)
                        val code=st.vmCode.toByteArray()
                        textBytes+=code.size
                        require(code.size<=131072 && textBytes<=16*1024*1024)
                        out.writeInt(code.size);out.write(code);out.writeInt(st.nodes.size)
                        for(block in st.nodes.blocks)for(j in 0 until block.count*12)out.writeFloat(block.f[j])
                    }
                    val row=IntArray(w);val buffer=rowBuffer(w);val ints=buffer.asIntBuffer()
                    for(y in 0 until h){
                        pass.pixels?.getPixels(row,0,w,0,y,w,1)
                        ints.rewind();ints.put(row);out.write(buffer.array())
                    }
                    }}
                    out.flush();compressed.finish()
                } finally { zip.end() }
                val tail=DataOutputStream(stream)
                tail.writeLong(offset);tail.writeLong(crc.value);tail.writeLong(LAYERS_V3)
                tail.flush();stream.fd.sync()
            }
            check(temp.renameTo(file)) { "Could not finalize project" }
        } finally {temp.delete()}
    }

    private fun layered(f:File,known:Set<String>):ImportResult? {
        val tail=RandomAccessFile(f,"r").use {
            if(it.length()<32L)return null
            it.seek(it.length()-24)
            val offset=it.readLong()
            val crc=it.readLong()
            val sig=it.readLong()
            if(sig!=LAYERS && sig!=LAYERS_V3)return null
            require(offset in 8 until it.length()-24)
            Triple(offset, crc, sig==LAYERS_V3)
        }
        val crc=CRC32()
        FileInputStream(f).use { file ->
            file.channel.position(tail.first)
            val stream=CheckedInputStream(InflaterInputStream(BufferedInputStream(file,65536)),crc)
            DataInputStream(BufferedInputStream(stream,65536)).use { input ->
                fun number(limit:Float=1e6f)=input.readFloat().also { require(it.isFinite() && abs(it)<=limit) }
                fun count(max:Int)=input.readInt().also { require(it in 0..max) }
                val w=input.readInt();val h=input.readInt();require(allowed(w,h))
                val time=number(1e8f)
                var remaining=NODES
                var textLimit=16*1024*1024
                val paper=Paper(input.readBoolean(),input.readInt(),count(Papers.names.lastIndex),
                    count(256).also{require(it>=8)},count(100),input.readBoolean())
                val names=MutableList(16){input.readUTF().also{require(it.length<=64)}}
                val groups=ArrayList<LayerGroup>()
                if(tail.third){repeat(count(128)){groups.add(LayerGroup(count(100000),input.readUTF().also{require(it.length<=64)},input.readBoolean()))}}
                val num=count(128);require(num>0)
                val book=Book(ArrayList(),count(num-1),paper,names,groups)
                var remainingBytes=(Runtime.getRuntime().maxMemory()/2).coerceAtMost(384L shl 20)
                var passes=1024;var trackCount=16384
                repeat(num){
                    val lName=input.readUTF().also{require(it.length<=96)}
                    val lShown=input.readBoolean();val lLock=input.readBoolean();val lPres=input.readBoolean()
                    val lOp=count(100);val lBlend=count(Layers.names.lastIndex);val lLabel=count(16)
                    val lClip=if(tail.third)input.readBoolean() else false
                    val lGrp=if(tail.third)count(100000) else 0
                    val l=ArtLayer(lName,lShown,lLock,lPres,lOp,lBlend,lLabel,ArrayList(),lClip,lGrp)
                    book.layers.add(l)
                    val nPass=count(passes);require(nPass>0);passes-=nPass
                    repeat(nPass){
                        val op=count(2)
                        val tracks=ArrayList<TemporalAnimatedStroke>()
                        val amount=count(trackCount);trackCount-=amount
                        repeat(amount){
                    val color=input.readInt();val speed=number();val wave=number(32768f)
                    val sparks=count(6);val hue=number();val erase=input.readBoolean()
                    val codeBytes=ByteArray(count(min(131072,textLimit)))
                    textLimit-=codeBytes.size;input.readFully(codeBytes)
                    val code=String(codeBytes,Charsets.UTF_8)
                    // Never import a new executable brush program from a document.
                    require(MotionPrograms.lookup(code)>=0 || code in known)
                    val st=TemporalAnimatedStroke(color,speed,wave,sparks,hue,code,erase)
                    val n=count(remaining);remaining-=n
                    repeat(n){
                        val x=number();val y=number();val nx=number(1.01f);val ny=number(1.01f)
                        val radius=number(8192f);val alpha=number(255f);val phase=number()
                        val tx=number(1.01f);val ty=number(1.01f);val angle=number()
                        val p=number(1.01f);val index=number()
                        require(radius>0 && alpha>=0f && index>=0f && p>=0f)
                        st.nodes.add(TemporalDabNode(x,y,nx,ny,radius,alpha.toInt(),phase,tx,ty,angle,p,index.toInt()))
                    }
                    tracks.add(st)
                }
                remainingBytes-=w.toLong()*h*4;require(remainingBytes>=0)
                val b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                val row=IntArray(w);val buffer=rowBuffer(w);val ints=buffer.asIntBuffer()
                for(y in 0 until h){
                    input.readFully(buffer.array());ints.rewind();ints.get(row)
                    b.setPixels(row,0,w,0,y,w,1)
                }
                l.passes.add(Pass(b,tracks,op))
                }}
                require(input.read()==-1 && crc.value==tail.second)
                return ImportResult(checkNotNull(book.active.passes.last().pixels),book.tracks(),time,"Layered TIFF",book,isTiff=true)
            }
        }
    }

    fun save(file:File,flat:Bitmap,layer:Bitmap,tracks:List<TemporalAnimatedStroke>,time:Float) {
        require(flat.width==layer.width && flat.height==layer.height)
        require(tracks.size<=16384 && tracks.sumOf{it.nodes.size.toLong()}<=NODES)
        val temp=File.createTempFile("pending-", ".tmp",file.parentFile)
        try {
            val w=layer.width;val h=layer.height
            FileOutputStream(temp).use { stream ->
                ProjectStorageManager.writeSketchbookTiff(flat,stream,w,h)
                val offset=stream.channel.position()
                val zip=Deflater(Deflater.BEST_SPEED)
                val crc=CRC32()
                try {
                    val compressed=DeflaterOutputStream(stream,zip,65536)
                    val out=DataOutputStream(BufferedOutputStream(CheckedOutputStream(compressed,crc),65536))
                    out.writeInt(w);out.writeInt(h);out.writeFloat(time);out.writeInt(tracks.size)
                    var textBytes=0
                    for(st in tracks) {
                        out.writeInt(st.color);out.writeFloat(st.speed);out.writeFloat(st.waveAmp)
                        out.writeInt(st.sparkCount);out.writeFloat(st.hueShift);out.writeBoolean(st.isErase)
                        val code=st.vmCode.toByteArray()
                        textBytes+=code.size
                        require(code.size<=131072 && textBytes<=16*1024*1024)
                        out.writeInt(code.size);out.write(code);out.writeInt(st.nodes.size)
                        for(block in st.nodes.blocks)for(j in 0 until block.count*12)out.writeFloat(block.f[j])
                    }
                    val row=IntArray(w);val buffer=rowBuffer(w);val ints=buffer.asIntBuffer()
                    for(y in 0 until h){
                        layer.getPixels(row,0,w,0,y,w,1)
                        ints.rewind();ints.put(row);out.write(buffer.array())
                    }
                    out.flush();compressed.finish()
                } finally { zip.end() }
                val tail=DataOutputStream(stream)
                tail.writeLong(offset);tail.writeLong(crc.value);tail.writeLong(SIGNATURE)
                tail.flush();stream.fd.sync()
            }
            check(temp.renameTo(file)) { "Could not finalize project" }
        } finally {temp.delete()}
    }

    private fun embedded(f:File,known:Set<String>):ImportResult? {
        val tail=RandomAccessFile(f,"r").use {
            if(it.length()<32L)return null
            it.seek(it.length()-24)
            val offset=it.readLong()
            val crc=it.readLong()
            if(it.readLong()!=SIGNATURE)return null
            require(offset in 8 until it.length()-24)
            offset to crc
        }
        val crc=CRC32()
        FileInputStream(f).use { file ->
            file.channel.position(tail.first)
            val stream=CheckedInputStream(InflaterInputStream(BufferedInputStream(file,65536)),crc)
            DataInputStream(BufferedInputStream(stream,65536)).use { input ->
                fun number(limit:Float=1e6f)=input.readFloat().also { require(it.isFinite() && abs(it)<=limit) }
                fun count(max:Int)=input.readInt().also { require(it in 0..max) }
                val w=input.readInt();val h=input.readInt();require(allowed(w,h))
                val time=number(1e8f)
                var remaining=NODES
                var textLimit=16*1024*1024
                val tracks=ArrayList<TemporalAnimatedStroke>()
                repeat(count(16384)){
                    val color=input.readInt();val speed=number();val wave=number(32768f)
                    val sparks=count(6);val hue=number();val erase=input.readBoolean()
                    val codeBytes=ByteArray(count(min(131072,textLimit)))
                    textLimit-=codeBytes.size;input.readFully(codeBytes)
                    val code=String(codeBytes,Charsets.UTF_8)
                    // Never import a new executable brush program from a document.
                    require(MotionPrograms.lookup(code)>=0 || code in known)
                    val st=TemporalAnimatedStroke(color,speed,wave,sparks,hue,code,erase)
                    val n=count(remaining);remaining-=n
                    repeat(n){
                        val x=number();val y=number();val nx=number(1.01f);val ny=number(1.01f)
                        val radius=number(8192f);val alpha=number(255f);val phase=number()
                        val tx=number(1.01f);val ty=number(1.01f);val angle=number()
                        val p=number(1.01f);val index=number()
                        require(radius>0 && alpha>=0f && index>=0f && p>=0f)
                        st.nodes.add(TemporalDabNode(x,y,nx,ny,radius,alpha.toInt(),phase,tx,ty,angle,p,index.toInt()))
                    }
                    tracks.add(st)
                }
                val b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                try {
                    val row=IntArray(w);val buffer=rowBuffer(w);val ints=buffer.asIntBuffer()
                    for(y in 0 until h){
                        input.readFully(buffer.array());ints.rewind();ints.get(row)
                        b.setPixels(row,0,w,0,y,w,1)
                    }
                    require(input.read()==-1 && crc.value==tail.second)
                    return ImportResult(b,tracks,time,"Editable TIFF",isTiff=true)
                } catch(t:Throwable){b.recycle();throw t}
            }
        }
    }

    fun open(ctx:Context,uri:Uri,allowedPrograms:Set<String>):ImportResult {
        val tmp=File.createTempFile("import-", ".data",ctx.cacheDir)
        try {
            checkNotNull(ctx.contentResolver.openInputStream(uri)).use { source ->
                tmp.outputStream().use { dest ->
                    val buf=ByteArray(65536);var total=0L
                    while(true){
                        val n=source.read(buf);if(n<0)break
                        total+=n;require(total<=768L*1024*1024)
                        dest.write(buf,0,n)
                    }
                }
            }
            return decode(tmp,allowedPrograms)
        } finally { tmp.delete() }
    }

    fun decode(file:File,known:Set<String> = emptySet(),logFailure:Boolean=true):ImportResult {
        val sig=DataInputStream(file.inputStream()).use{it.readInt()}
        if(sig==0x49492a00 || sig==0x4d4d002a || sig==0x49492b00 || sig==0x4d4d002b){
            var status="Flat TIFF"
            try { layered(file,known)?.let{return it};embedded(file,known)?.let{return it} }catch(e:Exception){
                if(logFailure) RunLog.error("project_layer",e)
                status="Flat TIFF • editable data unavailable"
            }
            // Legacy OSS files omitted ExtraSamples. This path also works without JNI.
            if(sig==0x49492a00) fastRgba(file)?.let{return ImportResult(it,status=status,isTiff=true)}
            if(InkCore.available){
                val size=InkCore.readTiff(file.absolutePath,null)
                val w=(size ushr 32).toInt();val h=size.toInt()
                require(allowed(w,h))
                val b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
                if(InkCore.readTiff(file.absolutePath,b)==size)return ImportResult(b,status=status,isTiff=true)
                b.recycle()
            }
            error("Unsupported TIFF layout")
        }
        val opts=BitmapFactory.Options().apply {inJustDecodeBounds=true}
        BitmapFactory.decodeFile(file.absolutePath,opts)
        require(opts.outWidth>0 && opts.outHeight>0)
        opts.inMutable=true;opts.inJustDecodeBounds=false;opts.inSampleSize=1
        opts.inPreferredConfig=Bitmap.Config.ARGB_8888
        while(max(opts.outWidth,opts.outHeight)/opts.inSampleSize>16384)opts.inSampleSize*=2
        val b=checkNotNull(BitmapFactory.decodeFile(file.absolutePath,opts))
        if(allowed(b.width,b.height))return ImportResult(b)
        val scale=MAX.toDouble()/max(b.width,b.height)
        val reduced=Bitmap.createScaledBitmap(b,max(1,(b.width*scale).roundToInt()),max(1,(b.height*scale).roundToInt()),true)
        b.recycle();return ImportResult(reduced,status="Resized image")
    }

    private fun fastRgba(file:File):Bitmap?=RandomAccessFile(file,"r").use { src ->
        if(file.length()<158)return null
        val hdr=ByteArray(min(file.length(),512L).toInt());src.readFully(hdr)
        val le=ByteBuffer.wrap(hdr).order(ByteOrder.LITTLE_ENDIAN)
        if(le.getInt(4)!=8)return null
        val n=le.getShort(8).toInt();if(n !in 12..13)return null
        val tags=HashMap<Int,Int>()
        for(i in 0 until n){
            val j=10+i*12;tags[le.getShort(j).toInt()]=le.getInt(j+8)
        }
        val w=tags[256]?:return null; val h=tags[257]?:return null
        val start=tags[273]?:return null;val info=tags[305]?:return null
        if(!allowed(w,h)||tags[259]!=1||tags[262]!=2||tags[277]!=4||tags[278]!=h||
            tags[279]!=w*h*4||info !in 0..hdr.size-22||start<info+22||start+4L*w*h>file.length()||
            !String(hdr,info,22,Charsets.US_ASCII).startsWith("Autodesk SketchBook OSS".take(22)))return null
        src.seek(start.toLong())
        val b=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888)
        try{
            val line=IntArray(w);val raw=ByteArray(4*w)
            val ints=ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN).asIntBuffer()
            for(y in 0 until h){
                src.readFully(raw);ints.rewind();ints.get(line)
                for(i in line.indices)line[i]=Integer.rotateRight(line[i],8)
                b.setPixels(line,0,w,0,y,w,1)
            }
            b
        }catch(e:Throwable){b.recycle();throw e}
    }
}
