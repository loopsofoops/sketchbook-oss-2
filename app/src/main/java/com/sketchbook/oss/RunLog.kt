package com.sketchbook.oss

import android.app.*
import android.content.*
import android.os.*
import android.view.*
import android.widget.*
import java.io.*
import java.text.SimpleDateFormat
import java.util.*
import java.util.concurrent.*
import java.util.concurrent.atomic.*
import kotlin.math.*

/** Process-level recorder. No artwork, filenames, brush scripts, touch coordinates or exception messages. */
internal object RunLog {
    private const val LIMIT=96*1024
    private const val KEEP=20
    private val io=ScheduledThreadPoolExecutor(1){r->Thread(r,"SketchLog").apply{isDaemon=true}}
    private val ui by lazy { Handler(Looper.getMainLooper()) }
    @Volatile private var dir:File?=null
    private val id=System.currentTimeMillis().toString()
    private val start=SystemClock.elapsedRealtime()
    private val pending=AtomicInteger()
    private val dropped=AtomicInteger()
    private val running=AtomicBoolean()
    private var header=""
    private var bytes=0
    @Volatile private var foreground=false
    @Volatile private var ack=0L
    @Volatile private var waiting=false
    @Volatile private var stalled=false
    @Volatile private var active="launch"
    @Volatile private var lastScene=""
    @Volatile var status="Waiting for self-test"
        private set
    private var tested=false
    private fun trace(t:Throwable)=buildString {
        var e:Throwable?=t
        repeat(4){
            val v=e?:return@buildString
            append(v.javaClass.name)
            if(v is android.media.MediaCodec.CodecException)append(" diagnostic="+v.diagnosticInfo)
            for(f in v.stackTrace.take(12)) append("\n  at ").append(f.className).append('.').append(f.methodName).append('#').append(f.lineNumber)
            appendLine()
            e=v.cause
        }
    }.take(6000)
    fun error(area:String,t:Throwable)=event("ERROR $area "+trace(t))
    fun event(s:String) {
        if(dir==null)return
        if(pending.incrementAndGet()>256){pending.decrementAndGet();dropped.incrementAndGet();return}
        val ms=SystemClock.elapsedRealtime()-start
        io.execute{
            try{
                val root=dir?:return@execute
                val file=File(root,"$id.log")
                val text="+${ms}ms "+s.take(6400)+"\n"
                if(bytes+text.length*2>LIMIT) {
                    val old=File(root,"$id.old")
                    old.delete()
                    if(!file.renameTo(old))file.delete()
                    bytes=0
                }
                if(bytes==0){file.writeText(header);bytes=header.length}
                file.appendText(text)
                bytes+=text.toByteArray().size
            }catch(_:Exception) {dropped.incrementAndGet()}finally{pending.decrementAndGet()}
        }
    }
    fun begin(op:String):Long{active=op;event("BEGIN $op");return SystemClock.elapsedRealtime()}
    fun end(op:String,at:Long,err:Throwable?){
        if(err!=null)error(op,err)
        event("END $op ok=${err==null} ms=${SystemClock.elapsedRealtime()-at}")
        active="workspace"
    }
    private fun sessions()=dir?.listFiles()?.map{it.name.substringBefore('.') }?.distinct()?.sortedDescending().orEmpty()
    private fun title(stamp:String)=SimpleDateFormat("dd MMM HH:mm:ss",Locale.US).format(Date(stamp.toLongOrNull()?:0))
    private fun readSession(stamp:String)=buildString {
        for(ext in listOf("old","log","crash")){
            val f=File(dir,"$stamp.$ext")
            if(f.isFile)append(f.readText())
        }
    }
    private fun memory(context:Context){
        val rt=Runtime.getRuntime(); val am=context.getSystemService(ActivityManager::class.java)?:return
        val info=ActivityManager.MemoryInfo();am.getMemoryInfo(info)
        val pm=context.getSystemService(PowerManager::class.java)
        val thermal=if(Build.VERSION.SDK_INT>=29)pm?.currentThermalStatus else null
        val batt=context.registerReceiver(null,IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val temp=batt?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE,-1)
        event("memory javaKiB=${(rt.totalMemory()-rt.freeMemory())/1024} nativeKiB=${Debug.getNativeHeapAllocatedSize()/1024} pssKiB=${Debug.getPss()} availMiB=${info.availMem shr 20} low=${info.lowMemory} thermal=$thermal powerSave=${pm?.isPowerSaveMode} batteryDeciC=$temp diskMiB=${context.filesDir.usableSpace shr 20} gc=${Debug.getRuntimeStat("art.gc.gc-count")} droppedLogs=${dropped.get()}")
    }
    @Synchronized fun init(ctx:Context){
        if(dir!=null)return
        val app=ctx.applicationContext
        val version=runCatching { app.packageManager.getPackageInfo(app.packageName,0).versionName }.getOrNull()
        header="SketchBook OSS diagnostics $version • run=$id (${title(id)})\n${Build.MANUFACTURER} ${Build.MODEL} sdk=${Build.VERSION.SDK_INT} abi=${Build.SUPPORTED_ABIS.firstOrNull()} cpu=${Runtime.getRuntime().availableProcessors()} maxHeapMiB=${Runtime.getRuntime().maxMemory() shr 20}\n"
        val root=File(app.noBackupFilesDir,"run-reports")
        dir=root
        val old=Thread.getDefaultUncaughtExceptionHandler()
        if(old!=null)Thread.setDefaultUncaughtExceptionHandler { thread,t ->
            try{
                root.mkdirs()
                File(root,"$id.crash").writeText("CRASH +${SystemClock.elapsedRealtime()-start}ms main=${thread===Looper.getMainLooper().thread} task=$active $lastScene\n"+trace(t))
            }catch(_:Throwable){}finally{old.uncaughtException(thread,t)}
        }
        io.execute{
            runCatching {
                root.mkdirs()
                val keep=(listOf(id)+sessions().filter{it!=id}).take(KEEP)
                root.listFiles()?.filter{it.name.substringBefore('.') !in keep}?.forEach{it.delete()}
                if(Build.VERSION.SDK_INT>=30){
                    val am=app.getSystemService(ActivityManager::class.java)
                    am?.getHistoricalProcessExitReasons(null,0,4)?.forEach{
                        event("previousExit time=${it.timestamp} reason=${it.reason} status=${it.status} pssKiB=${it.pss} rssKiB=${it.rss}")
                    }
                }
            }.onFailure{error("init",it)}
        }
        event("process start")
        if(Build.VERSION.SDK_INT>=31)event("chip " + Build.SOC_MANUFACTURER + " " + Build.SOC_MODEL)
        io.scheduleWithFixedDelay({
            if(foreground)runCatching{memory(app)}.onFailure{error("health",it)}
        },1,15,TimeUnit.SECONDS)
        io.scheduleWithFixedDelay({
            if(foreground)runCatching{
                val now=SystemClock.uptimeMillis()
                if(!waiting){
                    ack=now;waiting=true
                    ui.post{
                        if(stalled)event("main recovered delayMs=${SystemClock.uptimeMillis()-ack}")
                        stalled=false;waiting=false
                    }
                }else if(!stalled && now-ack>=1500){
                    stalled=true
                    val stack=Looper.getMainLooper().thread.stackTrace.take(18).joinToString("\n"){it.className+"."+it.methodName+"#"+it.lineNumber}
                    event("STALL delayMs=${now-ack} task=$active $lastScene\n$stack")
                }
            }
        },1,1,TimeUnit.SECONDS)
    }

    fun visibility(visible:Boolean){
        foreground=visible;event(if(visible)"resume" else "pause")
        if(visible)active="workspace"
    }
    fun launchChecks(a:Activity){
        if(tested)return
        tested=true
        a.window.decorView.postDelayed({if(!a.isDestroyed)checkSuite(a,false) else tested=false},1600)
    }
    private fun checkSuite(activity:Activity,deep:Boolean){
        if(!running.compareAndSet(false,true))return
        status="Running…"
        val app=activity.applicationContext
        Thread({
            runCatching{ Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
            val at=SystemClock.elapsedRealtime()
            event(if(deep)"BEGIN extended tests" else "BEGIN launch tests")
            try{
                status=DiagnosticsTests.run(app,deep)
                event("TEST SUMMARY $status ms=${SystemClock.elapsedRealtime()-at}")
            } catch(t:Throwable) {
                error("test_suite",t);status="Self-test interrupted"
            } finally {
                running.set(false)
                if(deep)ui.post{if(!activity.isDestroyed&&!activity.isFinishing)report(activity,id)}
            }
        },"SketchChecks").start()
    }

    fun menu(activity:Activity,view:SketchWorkspaceView){
        val items=arrayOf("Current run • view and copy","Run history • last $KEEP","Copy latest errors and test results",
            if(running.get())"Tests running…" else "Run extended tests", "Refresh performance snapshot","Clear local reports","Layer names   "+if(view.studio.names)"On" else "Off")
        AlertDialog.Builder(activity).setTitle("Preferences")
            .setItems(items){_,i->
                when(i){
                    6->view.studio.toggleNames()
                    0->report(activity,id)
                    1->io.execute{
                        val list=sessions()
                        ui.post{if(!activity.isDestroyed)AlertDialog.Builder(activity).setTitle("Run history")
                            .setItems(list.map{title(it)}.toTypedArray()){_,j->report(activity,list[j])}.show()}
                    }
                    2->io.execute{
                        val text=buildString{
                            for(run in sessions().take(4)) {
                                appendLine(title(run))
                                var keep=false
                                for(line in readSession(run).lines()){
                                    if(!line.startsWith("  at "))keep=listOf("SketchBook","sdk=","CRASH","ERROR","STALL","TEST","previousExit","scene","codec","memory","draw n=","window frames=","chip ","display Hz=","video check","import type=","END ").any{it in line}
                                    if(keep)appendLine(line)
                                }
                            }
                        }
                        ui.post{if(!activity.isDestroyed)copy(activity,text.take(120000))}
                    }
                    3->if(!running.get()){
                        AlertDialog.Builder(activity).setTitle("Extended tests")
                            .setMessage("Runs brush, undo, TIFF, GIF, GPU and video checks on temporary artwork. Your drawing is untouched. The report opens when finished.")
                            .setPositiveButton("Run"){_,_->checkSuite(activity,true)}.setNegativeButton("Cancel",null).show()
                    }else Toast.makeText(activity,status,Toast.LENGTH_SHORT).show()
                    4->{view.diagnosticScene();io.execute{runCatching{memory(activity.applicationContext)};ui.post{if(!activity.isDestroyed)report(activity,id)}}}
                    5->AlertDialog.Builder(activity).setMessage("Delete saved diagnostics? Logging will resume for this run.")
                        .setNegativeButton("Cancel",null).setPositiveButton("Clear"){_,_->io.execute{dir?.listFiles()?.forEach{it.delete()};bytes=0;event("cleared")}}.show()
                }
            }.setNegativeButton("Close",null).show()
    }
    private fun report(a:Activity,stamp:String){
        io.execute{
            val data=runCatching{readSession(stamp)}.getOrElse{"Report unavailable"}
            ui.post{
                if(a.isDestroyed||a.isFinishing)return@post
                val text=TextView(a).apply{
                    textSize=11f;typeface=android.graphics.Typeface.MONOSPACE;setTextIsSelectable(true)
                    setPadding(32,24,32,24);text=data
                }
                val scroll=ScrollView(a).also{it.addView(text)}
                AlertDialog.Builder(a).setTitle(if(stamp==id)status else title(stamp)).setView(scroll)
                    .setPositiveButton("Copy report"){_,_->copy(a,data)}
                    .setNeutralButton("Refresh"){_,_->report(a,stamp)}.setNegativeButton("Close",null).show()
                scroll.post{scroll.fullScroll(View.FOCUS_DOWN)}
            }
        }
    }
    private fun copy(a:Activity,data:String){
        runCatching{
            val cb=checkNotNull(a.getSystemService(ClipboardManager::class.java))
            cb.setPrimaryClip(ClipData.newPlainText("SketchBook diagnostics",data))
            Toast.makeText(a,"Report copied",Toast.LENGTH_SHORT).show()
        }.onFailure{error("clipboard",it);Toast.makeText(a,"Select text to copy a smaller section",Toast.LENGTH_LONG).show()}
    }

    // Main thread counters are sampled, never logged per dab.
    private var windowStart=0L;private var lastFrame=0L
    private var frames=0;private var drawNs=0L;private var motionNs=0L;private var slow=0
    private var worst=0L;private var delay=0L;private var events=0;private var samples=0
    fun input(e:MotionEvent){
        delay=max(delay,SystemClock.uptimeMillis()-e.eventTime);events++;samples+=1+e.historySize
    }
    fun draw(begin:Long,motion:Long):Boolean {
        val now=System.nanoTime()
        if(windowStart==0L)windowStart=begin
        if(lastFrame>0 && begin-lastFrame>25_000_000L && begin-lastFrame<500_000_000L)slow++
        lastFrame=begin
        frames++;drawNs+=now-begin;motionNs+=motion;worst=max(worst,now-begin)
        if(now-windowStart<3_000_000_000L)return false
        val ms=(now-windowStart)/1000000
        event("draw n=$frames windowMs=$ms avgUs=${drawNs/frames/1000} maxUs=${worst/1000} motionUs=${motionNs/frames/1000} gaps25to500ms=$slow input=$events samples=$samples maxQueueMs=$delay")
        windowStart=now;drawNs=0;motionNs=0;worst=0;delay=0;frames=0;slow=0;events=0;samples=0
        return true
    }
    fun scene(desc:String){lastScene=desc;event("scene $desc")}
}

internal class FrameRecorder(private val window:Window) {
    private val worker=HandlerThread("SketchFrames")
    private var count=0;private var lost=0;private var jank=0
    private var gpu=0L;private var gpuSamples=0
    private val values=LongArray(240)
    private var start=0L;private var interval=0L;private var activeNs=0L;private var gaps=0
    private val listener=Window.OnFrameMetricsAvailableListener {_,f,drop->
        val t=f.getMetric(FrameMetrics.TOTAL_DURATION)
        if(t>0) {
            val vs=if(Build.VERSION.SDK_INT>=26)f.getMetric(FrameMetrics.INTENDED_VSYNC_TIMESTAMP) else System.nanoTime()
            if(start>0 && vs>start && vs-start<500_000_000){activeNs+=vs-start;gaps++}
            start=vs
            values[count++]=t;lost+=drop
            val deadline=if(Build.VERSION.SDK_INT>=31)f.getMetric(FrameMetrics.DEADLINE) else interval
            if(t>(if(deadline>0)deadline else interval))jank++
            if(Build.VERSION.SDK_INT>=31){
                val g=f.getMetric(FrameMetrics.GPU_DURATION)
                if(g>0){gpu+=g;gpuSamples++}
            }
            if(count==values.size || activeNs>=3_000_000_000L)flush()
        }
    }
    private fun flush(){
        if(count==0)return
        values.sort(0,count)
        val fps=if(activeNs>0)gaps*1e9/activeNs else 0.0
        val gpuUs=if(gpuSamples>0)gpu/gpuSamples/1000 else -1
        RunLog.event("window frames=$count activeFpsEst=${(fps*10).roundToInt()/10.0} p50us=${values[count/2]/1000} p95us=${values[(count-1)*95/100]/1000} p99us=${values[(count-1)*99/100]/1000} maxUs=${values[count-1]/1000} missed=$jank lostReports=$lost gpuAvgUs=$gpuUs")
        count=0;lost=0;jank=0;gpu=0;gpuSamples=0;activeNs=0;gaps=0;start=0
    }
    fun start(){
        val rate=window.windowManager.defaultDisplay.refreshRate.coerceAtLeast(1f)
        interval=(1e9/rate).toLong();RunLog.event("display Hz=$rate")
        worker.start()
        try{window.addOnFrameMetricsAvailableListener(listener,Handler(worker.looper))}
        catch(e:Exception){worker.quitSafely();throw e}
    }
    fun snapshot(){if(worker.isAlive)worker.looper?.let { Handler(it).post{flush()} }}
    fun stop(){runCatching{window.removeOnFrameMetricsAvailableListener(listener)};snapshot();worker.quitSafely()}
}
