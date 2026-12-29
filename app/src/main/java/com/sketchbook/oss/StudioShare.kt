package com.sketchbook.oss

import android.content.*
import androidx.core.content.FileProvider
import java.io.*

internal object StudioShare {
    private class Request(var file:File?=null,var mime:String="")
    private val current=ThreadLocal<Request>()
    fun begin(sharing:Boolean) { if(sharing)current.set(Request()) else current.remove() }
    fun write(context:Context,fileName:String,mime:String,write:(OutputStream)->Unit):String?{
        val job=current.get()?:return null
        val dir=File(context.cacheDir,"studio-share")
        check(dir.isDirectory || dir.mkdirs())
        dir.listFiles()?.forEach{if(it.lastModified()<System.currentTimeMillis()-86400000L)it.delete()}
        val name=File(fileName).name
        val file=File.createTempFile(name.substringBeforeLast('.').take(42).padEnd(3,'_')+"-", "."+name.substringAfterLast('.'),dir)
        try {
            file.outputStream().buffered().use(write)
            check(file.length()>0L)
            job.file=file
            job.mime=mime
            return file.name
        }finally{if(job.file==null)file.delete()}
    }
    fun finish():Pair<File,String>?{
        val r=current.get()?:return null
        current.remove()
        return r.file?.let{it to r.mime}
    }
    fun intent(context:Context,item:Pair<File,String>):Intent{
        val uri=FileProvider.getUriForFile(context,context.packageName+".share",item.first)
        return Intent(Intent.ACTION_SEND).apply{
            type=item.second
            putExtra(Intent.EXTRA_STREAM,uri)
            clipData=ClipData.newRawUri(item.first.name,uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }
    fun launch(view:SketchWorkspaceView,item:Pair<File,String>){
        try{
            val ctx=view.context
            ctx.startActivity(Intent.createChooser(intent(ctx,item),"Share"))
        }catch(e:Exception){
            RunLog.error("Share",e)
            view.showBanner("Unable to open the share sheet")
        }
    }
}
