package com.sketchbook.oss

import android.view.ViewGroup
import android.content.ClipboardManager
import android.content.DialogInterface
import android.graphics.*
import android.os.Looper
import java.io.*
import java.nio.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UpgradeTest {
    private fun temp() = File.createTempFile("sketch", ".tif", RuntimeEnvironment.getApplication().cacheDir)
    private fun image() = Bitmap.createBitmap(133,93,Bitmap.Config.ARGB_8888).apply {
        setPixel(132,92,Color.CYAN)
        setPixel(0,0,0x80ff0000.toInt())
    }

    @Test fun editableAndCorrupted() {
        val f=temp()
        val strokes=(listOf("")+DiagnosticsTests.codes()).map{DiagnosticsTests.sample(it,73)}
        check(strokes.size==9)
        val base=image()
        val flat=image().apply{eraseColor(Color.WHITE)}
        ProjectReader.save(f,flat,base,strokes,3.75f)
        val a=ProjectReader.decode(f)
        check(a.bitmap.sameAs(base) && a.clock==3.75f && a.strokes.size==9)
        strokes.forEachIndexed { i,s ->
            val loaded=a.strokes[i]
            check(loaded.kernel==i && loaded.nodes.size==73 && s.color==loaded.color)
            for(j in 0 until 73) check(loaded.nodes[j]==s.nodes[j])
        }
        RandomAccessFile(f,"rw").use{it.seek(it.length()-16);it.writeLong(-1L)}
        val b=ProjectReader.decode(f)
        check(b.bitmap.sameAs(flat) && b.strokes.isEmpty() && "unavailable" in b.status)
        f.delete()
    }

    @Test fun denseRotatedScene() {
        val tracks=(listOf("")+DiagnosticsTests.codes()).map{DiagnosticsTests.sample(it,1)}
        val strokes=DiagnosticsTests.stressScene(tracks)
        check(strokes.sumOf{it.nodes.size}==3072)
        val bmp=Bitmap.createBitmap(864,1920,Bitmap.Config.ARGB_8888)
        val canvas=Canvas(bmp)
        canvas.translate(43f,93f)
        canvas.rotate(1.5f,389f,867f)
        canvas.scale(.72f,.72f)
        val vm=BrushShaderVM()
        val pixels=IntArray(864*1920)
        var last=0
        repeat(2){i->
            bmp.eraseColor(0)
            vm.motion.render(canvas,null,strokes,null,i*.035f)
            bmp.getPixels(pixels,0,864,0,0,864,1920)
            check(pixels.count{it!=0}>100000)
            val hash=pixels.contentHashCode()
            check(hash!=last)
            last=hash
        }
        bmp.recycle()
    }

    @Test fun knownProgramsOnly() {
        val f=temp()
        val track=DiagnosticsTests.sample("custom test",2)
        ProjectReader.save(f,image(),image(),listOf(track),2f)
        check(ProjectReader.decode(f).strokes.isEmpty())
        check(ProjectReader.decode(f,setOf("custom test")).strokes.single().kernel<0)
        f.delete()
    }

    @Test fun legacyAndTruncated() {
        val f=temp()
        val img=image()
        f.outputStream().use{ProjectStorageManager.writeSketchbookTiff(img,it,img.width,img.height)}
        check(ProjectReader.decode(f).bitmap.sameAs(img))
        val blob=f.readBytes()
        val bytes=ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN)
        // Hide the final ExtraSamples tag as in the old factory files.
        bytes.putShort(8,12);bytes.putInt(10+12*12,0);f.writeBytes(blob)
        check(ProjectReader.decode(f).bitmap.sameAs(img))
        f.writeBytes(blob.copyOf(blob.size-1))
        check(runCatching{ProjectReader.decode(f)}.isFailure)
        bytes.putInt(18,Int.MAX_VALUE);f.writeBytes(blob)
        check(runCatching{ProjectReader.decode(f)}.isFailure)
        f.delete()
    }

    @Test fun activityLaunchDiagnosticsClipboardAndRetention() {
        val controller=Robolectric.buildActivity(MainActivity::class.java)
        val activity=controller.get()
        val dir=File(RuntimeEnvironment.getApplication().noBackupFilesDir,"run-reports").apply{mkdirs()}
        for(i in 1..25) File(dir,"$i.log").writeText("TEST $i")
        val old=Thread.getDefaultUncaughtExceptionHandler()
        try{
            controller.setup()
            check(!activity.isFinishing && !activity.isDestroyed)
            val root=activity.findViewById<ViewGroup>(android.R.id.content)
            val view=(root.getChildAt(0) as ViewGroup).getChildAt(0) as SketchWorkspaceView
            view.layout(0,0,1080,2408)
            val screen=Bitmap.createBitmap(1080,2408,Bitmap.Config.ARGB_8888)
            view.draw(Canvas(screen))
            check(Color.alpha(screen.getPixel(540,1200))>0)
            screen.recycle()
            RunLog.error("test_clipboard",IllegalStateException("private_filename.jpg"))
            RunLog.menu(activity,view)
            val first=checkNotNull(ShadowAlertDialog.getLatestAlertDialog())
            val items=first.listView
            check(items.count==7)
            items.performItemClick(null,0,0L)
            for(i in 1..200) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if(ShadowAlertDialog.getLatestAlertDialog()!==first)break
                Thread.sleep(10)
            }
            val report=checkNotNull(ShadowAlertDialog.getLatestAlertDialog())
            check(report!==first)
            report.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            val clipboard=checkNotNull(activity.getSystemService(ClipboardManager::class.java))
            val data=checkNotNull(clipboard.primaryClip).getItemAt(0).text.toString()
            check("test_clipboard" in data && "private_filename" !in data)
            check(dir.listFiles()!!.count{it.extension=="log"}==20)
        }finally{Thread.setDefaultUncaughtExceptionHandler(old);controller.pause().stop().destroy()}
    }
}
