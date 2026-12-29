package com.sketchbook.oss

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES20
import android.opengl.GLUtils
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.view.Surface
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedOutputStream
import kotlin.math.abs
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

object ProjectStorageManager {

    private const val PREFS_NAME = "sketchbook_oss2_prefs"
    private val filterPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

    fun loadCustomPresets(context: Context): MutableList<CanvasPreset> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString("custom_presets_v1", null)
        val list = mutableListOf<CanvasPreset>()
        if (raw.isNullOrEmpty()) {
            list.addAll(
                listOf(
                    CanvasPreset("p_letter", "Letter", 2550, 3300),
                    CanvasPreset("p_a4", "A4", 2480, 3508),
                    CanvasPreset("p_a5", "A5", 1748, 2480),
                    CanvasPreset("p_4x6", "4 x 6", 1200, 1800),
                    CanvasPreset("p_5x7", "5 x 7", 1500, 2100)
                )
            )
            saveCustomPresets(context, list)
            return list
        }
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                list.add(
                    CanvasPreset(
                        id = o.optString("id", "p_$i"),
                        name = o.optString("name", "Preset"),
                        width = o.optInt("width", 1080),
                        height = o.optInt("height", 2408)
                    )
                )
            }
        } catch (e: Exception) { RunLog.error("storage",e) }
        return list
    }

    fun saveCustomPresets(context: Context, presets: List<CanvasPreset>) {
        val arr = JSONArray()
        for (p in presets) {
            val o = JSONObject()
            o.put("id", p.id)
            o.put("name", p.name)
            o.put("width", p.width)
            o.put("height", p.height)
            arr.put(o)
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString("custom_presets_v1", arr.toString())
            .apply()
    }

    fun loadLastDimensions(context: Context, screenW: Int, screenH: Int): Pair<Int, Int> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val w = prefs.getInt("last_w", screenW)
        val h = prefs.getInt("last_h", screenH)
        return Pair(w, h)
    }

    fun saveLastDimensions(context: Context, w: Int, h: Int) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putInt("last_w", w)
            .putInt("last_h", h)
            .apply()
    }

    fun loadAnimDuration(context: Context): Float {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.getFloat("anim_export_duration_sec", 3.5f).coerceIn(0.5f, 60f)
    }

    fun saveAnimDuration(context: Context, durationSec: Float) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putFloat("anim_export_duration_sec", durationSec.coerceIn(0.5f, 60f))
            .apply()
    }

    private data class UniformFit(val scale: Float, val offX: Float, val offY: Float, val drawW: Float, val drawH: Float)

    private fun computeUniformFit(srcW: Int, srcH: Int, targetW: Int, targetH: Int): UniformFit {
        val sW = max(1, srcW).toFloat(); val sH = max(1, srcH).toFloat()
        val tW = max(1, targetW).toFloat(); val tH = max(1, targetH).toFloat()
        val scale = min(tW / sW, tH / sH)
        val drawW = sW * scale; val drawH = sH * scale
        val offX = (tW - drawW) * 0.5f; val offY = (tH - drawH) * 0.5f
        return UniformFit(scale, offX, offY, drawW, drawH)
    }

    private fun createPrebakedStaticBitmap(targetW: Int, targetH: Int, layerBmp: Bitmap, paperColor: Int): Bitmap {
        val baseBmp = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
        val c = Canvas(baseBmp)
        c.drawColor(paperColor)
        if (layerBmp.width == targetW && layerBmp.height == targetH) {
            c.drawBitmap(layerBmp, 0f, 0f, null)
        } else {
            val fit = computeUniformFit(layerBmp.width, layerBmp.height, targetW, targetH)
            c.drawBitmap(layerBmp, null, RectF(fit.offX, fit.offY, fit.offX + fit.drawW, fit.offY + fit.drawH), filterPaint)
        }
        return baseBmp
    }

    private fun createPrebakedStaticBuffer(targetW: Int, targetH: Int, layerBmp: Bitmap, paperColor: Int): ByteBuffer {
        val baseBmp = createPrebakedStaticBitmap(targetW, targetH, layerBmp, paperColor)
        val buf = ByteBuffer.allocateDirect(targetW * targetH * 4)
        baseBmp.copyPixelsToBuffer(buf)
        buf.rewind()
        baseBmp.recycle()
        return buf
    }

    private fun renderFrameWithPrebakedBase(
        targetBmp: Bitmap, targetCanvas: Canvas, prebakedBaseSlice: ByteBuffer?,
        layerBmp: Bitmap, temporalStrokes: List<TemporalAnimatedStroke>,
        paperColor: Int, timeSec: Float, vm: BrushShaderVM
    ) {
        if (prebakedBaseSlice != null) {
            prebakedBaseSlice.rewind()
            targetBmp.copyPixelsFromBuffer(prebakedBaseSlice)
            if (temporalStrokes.isNotEmpty()) {
                val exactW = targetBmp.width; val exactH = targetBmp.height
                if (exactW == layerBmp.width && exactH == layerBmp.height) {
                    UnifiedBrushRenderer.renderTemporalStrokes(targetCanvas, temporalStrokes, layerBmp, timeSec, vm)
                } else {
                    val fit = computeUniformFit(layerBmp.width, layerBmp.height, exactW, exactH)
                    targetCanvas.save()
                    targetCanvas.translate(fit.offX, fit.offY)
                    targetCanvas.scale(fit.scale, fit.scale)
                    UnifiedBrushRenderer.renderTemporalStrokes(targetCanvas, temporalStrokes, layerBmp, timeSec, vm)
                    targetCanvas.restore()
                }
            }
        } else {
            renderCompositeFrame(targetBmp, layerBmp, temporalStrokes, paperColor, timeSec, vm)
        }
    }

    fun renderCompositeFrame(
        targetBmp: Bitmap, layerBmp: Bitmap, temporalStrokes: List<TemporalAnimatedStroke>,
        paperColor: Int, timeSec: Float, vm: BrushShaderVM
    ) {
        val exactW = targetBmp.width; val exactH = targetBmp.height
        val c = Canvas(targetBmp)
        c.drawColor(paperColor)
        val hasEraseTemporal = temporalStrokes.any { it.isErase }
        val saveCount = if (hasEraseTemporal) c.saveLayer(0f, 0f, exactW.toFloat(), exactH.toFloat(), null) else -1
        val fit = computeUniformFit(layerBmp.width, layerBmp.height, exactW, exactH)
        if (layerBmp.width == exactW && layerBmp.height == exactH) {
            c.drawBitmap(layerBmp, 0f, 0f, null)
        } else {
            c.drawBitmap(layerBmp, null, RectF(fit.offX, fit.offY, fit.offX + fit.drawW, fit.offY + fit.drawH), filterPaint)
        }
        if (temporalStrokes.isNotEmpty()) {
            if (exactW == layerBmp.width && exactH == layerBmp.height) {
                UnifiedBrushRenderer.renderTemporalStrokes(c, temporalStrokes, layerBmp, timeSec, vm)
            } else {
                c.save()
                c.translate(fit.offX, fit.offY)
                c.scale(fit.scale, fit.scale)
                UnifiedBrushRenderer.renderTemporalStrokes(c, temporalStrokes, layerBmp, timeSec, vm)
                c.restore()
            }
        }
        if (saveCount >= 0) c.restoreToCount(saveCount)
    }

    fun saveProjectToDevice(
        context: Context, project: SketchProjectState, asCopy: Boolean,
        paperColor: Int = Color.WHITE,
        snapshotTimeSec: Float = (System.nanoTime() / 1_000_000_000.0).toFloat() % 3600f,
        temporalStrokesSnapshot: List<TemporalAnimatedStroke> = project.temporalStrokes.map { it.deepCopy() }
    ): Result<String> {
        return try {
            val safeBase = sanitizeFileName(project.name.ifBlank { "Untitled-1" })
            val finalName = if (asCopy) "${safeBase}_copy_${System.currentTimeMillis() % 10000}" else safeBase
            val exactW = project.width.coerceAtLeast(1); val exactH = project.height.coerceAtLeast(1)
            val layerBmp = project.ensureCanvasBitmap()
            val outBmp = Bitmap.createBitmap(exactW, exactH, Bitmap.Config.ARGB_8888)
            try {
            val vm = BrushShaderVM()
            project.frame(outBmp,snapshotTimeSec,vm,tint=paperColor)
            val tiffDir = File(context.cacheDir, "save_tmp")
            if (!tiffDir.exists()) tiffDir.mkdirs()
            val tiffFile = File(tiffDir, "$finalName.tif")
            try {
                ProjectReader.saveBook(tiffFile, outBmp, project, snapshotTimeSec, paperColor)
                val srcUriStr = if (!asCopy) project.sourceTiffUri else null
                if (!srcUriStr.isNullOrBlank()) {
                    if (overwriteUriInPlace(context, android.net.Uri.parse(srcUriStr), tiffFile)) {
                        return Result.success("Overwrote imported TIFF")
                    }
                    val copyLoc = saveTiffToPublicStorage(context, tiffFile, "${finalName}_copy.tif", null)
                    return Result.success("Read-only TIFF • saved copy -> $copyLoc")
                }
                val savedPngLocation = saveImageToMediaStoreOrDisk(
                    context, outBmp, finalName, "png", "image/png", Bitmap.CompressFormat.PNG, 100,
                    existingUri = if (!asCopy) project.lastPngUri else null,
                    onUri = { if (!asCopy) project.lastPngUri = it }
                )
                val savedTiffLocation = saveTiffToPublicStorage(
                    context, tiffFile, "$finalName.tif",
                    existingUri = if (!asCopy) project.lastTiffUri else null,
                    onUri = { if (!asCopy) project.lastTiffUri = it }
                )
                Result.success("$savedPngLocation + $savedTiffLocation")
            } finally {
                tiffFile.delete()
            }
            } finally { outBmp.recycle() }
        } catch (_: OutOfMemoryError) {
            Result.failure(IllegalStateException("Insufficient memory to export this canvas"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun exportStaticFormatToDevice(
        context: Context, project: SketchProjectState, formatCode: String,
        paperColor: Int = Color.WHITE,
        snapshotTimeSec: Float = (System.nanoTime() / 1_000_000_000.0).toFloat() % 3600f,
        temporalStrokesSnapshot: List<TemporalAnimatedStroke> = project.temporalStrokes.map { it.deepCopy() }
    ): Result<String> {
        return try {
            val safeBase = sanitizeFileName(project.name.ifBlank { "Untitled-1" })
            val exactW = project.width.coerceAtLeast(1); val exactH = project.height.coerceAtLeast(1)
            val layerBmp = project.ensureCanvasBitmap()
            val outBmp = Bitmap.createBitmap(exactW, exactH, Bitmap.Config.ARGB_8888)
            try {
            val vm = BrushShaderVM()
            project.frame(outBmp,snapshotTimeSec,vm,formatCode.uppercase() in listOf("JPG","JPEG"),paperColor)
            val loc = when (formatCode.uppercase()) {
                "JPG", "JPEG" -> saveImageToMediaStoreOrDisk(
                    context, outBmp, safeBase, "jpg", "image/jpeg", Bitmap.CompressFormat.JPEG, 96
                )
                "TIF", "TIFF" -> {
                    val tiffBytes = File(context.cacheDir, "export_${System.currentTimeMillis()}.tif")
                    try {
                        ProjectReader.saveBook(tiffBytes, outBmp, project, snapshotTimeSec, paperColor)
                        val shared = StudioShare.write(context, "$safeBase.tif", "image/tiff") { out ->
                            FileInputStream(tiffBytes).use { it.copyTo(out) }
                        }
                        if (shared != null) shared
                        else if (!project.sourceTiffUri.isNullOrBlank() && overwriteUriInPlace(context, android.net.Uri.parse(project.sourceTiffUri!!), tiffBytes)) {
                            "Overwrote imported TIFF"
                        } else {
                            saveTiffToPublicStorage(context, tiffBytes, "$safeBase.tif", project.lastTiffUri) {
                                project.lastTiffUri = it
                            }
                        }
                    } finally {
                        tiffBytes.delete()
                    }
                }
                else -> saveImageToMediaStoreOrDisk(
                    context, outBmp, safeBase, "png", "image/png", Bitmap.CompressFormat.PNG, 100
                )
            }
            Result.success("$loc (${exactW}×${exactH})")
            } finally { outBmp.recycle() }
        } catch (_: OutOfMemoryError) {
            Result.failure(IllegalStateException("Insufficient memory to export this canvas"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun saveAnimatedProjectToDevice(
        context: Context, project: SketchProjectState, format: AnimatedExportFormat,
        paperColor: Int = Color.WHITE, startTimeSec: Float = 0f, durationSec: Float = 3.5f,
        temporalStrokesSnapshot: List<TemporalAnimatedStroke> = project.temporalStrokes.map { it.deepCopy() },
        onProgress: (Float, String) -> Unit = { _, _ -> }
    ): Result<String> {
        return try {
            val safeBase = sanitizeFileName(project.name.ifBlank { "Untitled-1" })
            val layerBmp = project.ensureCanvasBitmap()
            val srcW = project.width.coerceAtLeast(1); val srcH = project.height.coerceAtLeast(1)
            val clampedDuration = durationSec.coerceIn(0.5f, 60f)
            when (format) {
                AnimatedExportFormat.MP4_HIGH_BITRATE -> encodeHighBitrateVideo(
                    context, safeBase, srcW, srcH, layerBmp, temporalStrokesSnapshot,
                    paperColor, startTimeSec, clampedDuration, isWebm = false, onProgress = onProgress,project=project
                )
                AnimatedExportFormat.WEBM_HIGH_BITRATE -> encodeHighBitrateVideo(
                    context, safeBase, srcW, srcH, layerBmp, temporalStrokesSnapshot,
                    paperColor, startTimeSec, clampedDuration, isWebm = true, onProgress = onProgress,project=project
                )
                AnimatedExportFormat.GIF_LOOP -> encodeAnimatedGif(
                    context, safeBase, srcW, srcH, layerBmp, temporalStrokesSnapshot,
                    paperColor, startTimeSec, clampedDuration, onProgress = onProgress,project=project
                )
            }
        } catch (_: OutOfMemoryError) {
            Result.failure(IllegalStateException("Insufficient memory to export this canvas"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    internal fun encodeHighBitrateVideo(
        context: Context, baseName: String, srcW: Int, srcH: Int, layerBmp: Bitmap,
        temporalStrokes: List<TemporalAnimatedStroke>, paperColor: Int,
        startTimeSec: Float, durationSec: Float, isWebm: Boolean,
        onProgress: (Float, String) -> Unit, verifyOnly:Boolean=false,project:SketchProjectState?=null
    ): Result<String> {
        val ext = if (isWebm) "webm" else "mp4"
        val outMime = if (isWebm) "video/webm" else "video/mp4"
        val tempFile = File(context.cacheDir, "anim_export_${System.currentTimeMillis()}.$ext")

        val vidW=srcW;val vidH=srcH
        val (enc,inputSurface,fps,targetBitrate)=try{VideoTarget.start(isWebm,srcW,srcH)}catch(e:Exception){
            val w=max(16,srcW+(srcW and 1))
            val h=max(16,srcH+(srcH and 1))
            val frames=max(1,(durationSec*60).roundToInt())
            val vm=BrushShaderVM()
            try{
                SoftMovie.encode(tempFile,isWebm,w,h,frames,onProgress){target,i->
                    val t=startTimeSec+i/60f
                    if(project!=null)project.frame(target,t,vm,true,paperColor)
                    else renderCompositeFrame(target,layerBmp,temporalStrokes,paperColor,t,vm)
                }
                if(verifyOnly)return Result.success("verified")
                val path=saveVideoToMediaStoreOrDisk(context,tempFile,"$baseName.$ext",outMime)
                return Result.success("$path ($w × $h • 60 fps)")
            }finally{tempFile.delete()}
        }
        var pendingMuxer: MediaMuxer?=null
        var pendingEgl: EglBitmapSurfaceRenderer?=null
        var pendingBase: Bitmap?=null
        try {
            val muxerFormat = if (isWebm) MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM else MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
            val muxer = MediaMuxer(tempFile.absolutePath, muxerFormat).also { pendingMuxer=it }
            var trackIndex = -1
            var muxerStarted = false
            var lastWrittenPtsUs = -1L
            val bufferInfo = MediaCodec.BufferInfo()

            fun drainEncoder(endOfStream: Boolean) {
                if (endOfStream) {
                    enc.signalEndOfInputStream()
                }
                val timeoutUs = if (endOfStream) 5_000L else 0L
                var eosRetries = 0
                while (true) {
                    val outStatus = enc.dequeueOutputBuffer(bufferInfo, timeoutUs)
                    if (outStatus == MediaCodec.INFO_TRY_AGAIN_LATER) {
                        if (!endOfStream) break
                        eosRetries++
                        check(eosRetries <= 800) { "Encoder did not finish" }
                    } else if (outStatus == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        if (!muxerStarted) {
                            trackIndex = muxer.addTrack(enc.outputFormat)
                            muxer.start()
                            muxerStarted = true
                        }
                    } else if (outStatus >= 0) {
                        val encodedData = enc.getOutputBuffer(outStatus)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) bufferInfo.size = 0
                        if (bufferInfo.size > 0 && muxerStarted && encodedData != null) {
                            if (bufferInfo.presentationTimeUs <= lastWrittenPtsUs) {
                                bufferInfo.presentationTimeUs = lastWrittenPtsUs + (1_000_000L / fps.toLong())
                            }
                            lastWrittenPtsUs = bufferInfo.presentationTimeUs
                            encodedData.position(bufferInfo.offset)
                            encodedData.limit(bufferInfo.offset + bufferInfo.size)
                            muxer.writeSampleData(trackIndex, encodedData, bufferInfo)
                        }
                        enc.releaseOutputBuffer(outStatus, false)
                        if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) break
                    }
                }
            }

            val vm = BrushShaderVM()
            for (ts in temporalStrokes) {
                if (ts.kernel < 0) vm.getCompiledProgram(ts.vmCode)
            }

            val eglHelper = EglBitmapSurfaceRenderer(inputSurface, vidW, vidH, layerBmp.width, layerBmp.height).also { pendingEgl=it }
            val staticBaseBmp = createPrebakedStaticBitmap(vidW, vidH, layerBmp, paperColor).also { pendingBase=it }
            val gpuBatcher = GpuShapeBatcher(65536).apply {
                onFlushCallback = { batch -> eglHelper.drawGpuShapeBatch(batch) }
            }

            val totalFrames = (fps * durationSec).roundToInt().coerceAtLeast(1)
            val mbpsStr = String.format(java.util.Locale.ROOT,"%.0f Mbps", targetBitrate / 1_000_000f)
            val durLabel = if (durationSec % 1f == 0f) String.format(java.util.Locale.ROOT,"%.0fs", durationSec) else String.format(java.util.Locale.ROOT,"%.1fs", durationSec)

            if(project==null)eglHelper.uploadTexture(staticBaseBmp)

            for (f in 0 until totalFrames) {
                val tSec = startTimeSec + f.toFloat() / fps.toFloat()
                val ptsNs = f.toLong() * 1_000_000_000L / fps.toLong()

                if(project!=null){
                    project.frame(staticBaseBmp,tSec,vm,true,paperColor)
                    eglHelper.uploadTexture(staticBaseBmp)
                }
                eglHelper.beginGpuFrame()
                if (project==null && temporalStrokes.isNotEmpty()) {
                    gpuBatcher.reset(isErase = false)
                    UnifiedBrushRenderer.renderTemporalStrokesGpu(
                        gpuBatcher = gpuBatcher,
                        temporalStrokes = temporalStrokes,
                        canvasBitmap = layerBmp,
                        timeSec = tSec,
                        vmInstance = vm
                    )
                }
                eglHelper.endGpuFrame(ptsNs)
                drainEncoder(endOfStream = false)

                if (f % 6 == 0 || f == totalFrames - 1) {
                    val frac = (f + 1).toFloat() / totalFrames.toFloat()
                    onProgress(frac, "GPU • $durLabel • $mbpsStr • ${vidW}×${vidH} @ ${fps}fps (${(frac * 100).roundToInt()}%)")
                }
            }
            drainEncoder(endOfStream = true)
            check(muxerStarted && lastWrittenPtsUs >= 0L) { "Encoder produced no frames" }
            muxer.stop()
            muxer.release()
            pendingMuxer=null
            VideoTarget.verify(tempFile,srcW,srcH,totalFrames)
            if(verifyOnly)return Result.success("verified")
            val savedPath = saveVideoToMediaStoreOrDisk(context, tempFile, "$baseName.$ext", outMime)
            return Result.success("$savedPath ($durLabel ${vidW}×${vidH} ${fps}fps $mbpsStr)")
        } finally {
            pendingBase?.let { if (!it.isRecycled) it.recycle() }
            try { pendingEgl?.release() } catch (_:Exception) {}
            try { enc.stop() } catch (_:Exception) {}
            try { enc.release() } catch (_:Exception) {}
            try { inputSurface.release() } catch (_:Exception) {}
            try { pendingMuxer?.release() } catch (_:Exception) {}
            tempFile.delete()
        }
    }

    private class GifWorkerSlot(gifW: Int, gifH: Int, baseBuf: ByteBuffer?) {
        val bmp: Bitmap = Bitmap.createBitmap(gifW, gifH, Bitmap.Config.ARGB_8888)
        val canvas: Canvas = Canvas(bmp)
        val vm: BrushShaderVM = BrushShaderVM()
        val baseSlice: ByteBuffer? = baseBuf?.duplicate()
        val pixels: IntArray = IntArray(gifW * gifH)
        val indices: ByteArray = ByteArray(gifW * gifH)
        val lzwTable: IntArray = IntArray(8192)
        val subBlock: ByteArray = ByteArray(256)
        val frameOut: ByteArrayOutputStream = ByteArrayOutputStream(max(4096, gifW * gifH / 3))

        fun release() { if (!bmp.isRecycled) bmp.recycle() }
    }

    private fun encodeAnimatedGif(
        context: Context, baseName: String, srcW: Int, srcH: Int, layerBmp: Bitmap,
        temporalStrokes: List<TemporalAnimatedStroke>, paperColor: Int,
        startTimeSec: Float, durationSec: Float, onProgress: (Float, String) -> Unit,project:SketchProjectState
    ): Result<String> {
        val maxGifDim = 640
        val scale = min(1.0f, maxGifDim.toFloat() / max(srcW, srcH).toFloat())
        val gifW = (srcW * scale).roundToInt().coerceAtLeast(32)
        val gifH = (srcH * scale).roundToInt().coerceAtLeast(32)
        val fps = 20; val delayCs = 5
        val clampedGifDur = durationSec.coerceIn(0.5f, 30f)
        val totalFrames = (fps * clampedGifDur).roundToInt().coerceIn(10, 600)
        val tempFile = File(context.cacheDir, "anim_gif_${System.currentTimeMillis()}.gif")

        try {
            writeGif(tempFile,gifW,gifH,totalFrames,delayCs,layerBmp,temporalStrokes,paperColor,startTimeSec,fps,project,onProgress)
            val savedPath = saveRawFileToPictures(context, tempFile, "$baseName.gif", "image/gif")
            return Result.success("$savedPath (${gifW}×${gifH} Loop GIF)")
        } finally { tempFile.delete() }
    }

    internal fun writeGif(tempFile:File,gifW:Int,gifH:Int,totalFrames:Int,delayCs:Int,layerBmp:Bitmap,
                          temporalStrokes:List<TemporalAnimatedStroke>,paperColor:Int,startTimeSec:Float,
                          fps:Int,project:SketchProjectState?=null,onProgress:(Float,String)->Unit) {
        val warmupVm = BrushShaderVM()
        for (ts in temporalStrokes) {
            if (ts.kernel < 0) warmupVm.getCompiledProgram(ts.vmCode)
        }

        val hasEraseTemporal = temporalStrokes.any { it.isErase }
        val prebakedBase = if (!hasEraseTemporal) createPrebakedStaticBuffer(gifW, gifH, layerBmp, paperColor) else null
        val bayer4 = intArrayOf(0, 8, 2, 10, 12, 4, 14, 6, 3, 11, 1, 9, 15, 7, 13, 5)
        // Leave headroom for Android, the compositor and the active canvas on the T4x.
        val runtime=Runtime.getRuntime()
        val available=runtime.maxMemory()-(runtime.totalMemory()-runtime.freeMemory())
        val byMemory=(available/(gifW*gifH*12L+1048576L)).coerceIn(1,4).toInt()
        val numWorkers = min(byMemory,(runtime.availableProcessors()-1).coerceIn(1,4))
        val red=IntArray(4096)
        val green=IntArray(4096)
        val blue=IntArray(4096)
        for(i in 0..4095) {
            val d=(bayer4[i ushr 8]-7)*3+127
            val c=i and 255
            blue[i]=((c*5+d)/255).coerceIn(0,5)
            red[i]=42*blue[i]
            green[i]=6*((c*6+d)/255).coerceIn(0,6)
        }
        val executor = Executors.newFixedThreadPool(numWorkers)
        val slots = Array(numWorkers) { GifWorkerSlot(gifW, gifH, prebakedBase) }

        try {
            BufferedOutputStream(FileOutputStream(tempFile), 262144).use { out ->
                out.write("GIF89a".toByteArray(Charsets.US_ASCII))
                out.write(gifW and 0xFF); out.write((gifW shr 8) and 0xFF)
                out.write(gifH and 0xFF); out.write((gifH shr 8) and 0xFF)
                out.write(0xF7); out.write(0); out.write(0)

                for (r in 0 until 6) {
                    val r8 = (r * 255) / 5
                    for (g in 0 until 7) {
                        val g8 = (g * 255) / 6
                        for (b in 0 until 6) {
                            out.write(r8); out.write(g8); out.write((b * 255) / 5)
                        }
                    }
                }
                for (gray in intArrayOf(36, 109, 182, 219)) {
                    out.write(gray); out.write(gray); out.write(gray)
                }

                out.write(byteArrayOf(0x21, 0xFF.toByte(), 0x0B))
                out.write("NETSCAPE2.0".toByteArray(Charsets.US_ASCII))
                out.write(byteArrayOf(0x03, 0x01, 0x00, 0x00, 0x00))

                var batchStart = 0
                while (batchStart < totalFrames) {
                    val batchCount = min(numWorkers, totalFrames - batchStart)
                    val tasks = ArrayList<Callable<Unit>>(batchCount)

                    for (w in 0 until batchCount) {
                        val frameIdx = batchStart + w
                        val slot = slots[w]
                        tasks.add(Callable {
                            val tSec = startTimeSec + frameIdx.toFloat() / fps.toFloat()
                            if(project!=null)project.frame(slot.bmp,tSec,slot.vm,true,paperColor) else renderFrameWithPrebakedBase(
                                slot.bmp, slot.canvas, slot.baseSlice, layerBmp,
                                temporalStrokes, paperColor, tSec, slot.vm
                            )
                            val pixels = slot.pixels; val indices = slot.indices
                            slot.bmp.getPixels(pixels, 0, gifW, 0, 0, gifW, gifH)

                            var pIdx = 0
                            for (y in 0 until gifH) {
                                val yRow = (y and 3) shl 2
                                for (x in 0 until gifW) {
                                    val c = pixels[pIdx]
                                    val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
                                    val row=(yRow or (x and 3)) shl 8
                                    indices[pIdx]=(red[row+r]+green[row+g]+blue[row+b]).toByte()
                                    pIdx++
                                }
                            }

                            val fOut = slot.frameOut; fOut.reset()
                            fOut.write(0x21); fOut.write(0xF9); fOut.write(0x04); fOut.write(0x04)
                            fOut.write(delayCs and 0xFF); fOut.write((delayCs shr 8) and 0xFF)
                            fOut.write(0x00); fOut.write(0x00)
                            fOut.write(0x2C); fOut.write(0); fOut.write(0); fOut.write(0); fOut.write(0)
                            fOut.write(gifW and 0xFF); fOut.write((gifW shr 8) and 0xFF)
                            fOut.write(gifH and 0xFF); fOut.write((gifH shr 8) and 0xFF)
                            fOut.write(0x00); fOut.write(8)

                            val subBlock = slot.subBlock; val lzwTable = slot.lzwTable
                            var subLen = 0; var bitBuf = 0; var bitCnt = 0

                            fun emitCode(code: Int, size: Int) {
                                bitBuf = bitBuf or (code shl bitCnt)
                                bitCnt += size
                                while (bitCnt >= 8) {
                                    subBlock[subLen++] = (bitBuf and 0xFF).toByte()
                                    bitBuf = bitBuf ushr 8; bitCnt -= 8
                                    if (subLen == 255) {
                                        fOut.write(255); fOut.write(subBlock, 0, 255); subLen = 0
                                    }
                                }
                            }

                            val clearCode = 256; val endCode = 257
                            var codeSize = 9; var nextCode = 258
                            lzwTable.fill(0)

                            emitCode(clearCode, codeSize)
                            var prefix = indices[0].toInt() and 0xFF
                            val totalPx = indices.size
                            for (i in 1 until totalPx) {
                                val k = indices[i].toInt() and 0xFF
                                val tIdx = (prefix shl 8) or k
                                // 20-bit prefix/suffix and 12-bit code. At most 3838 occupied slots.
                                var bucket = (tIdx * -1640531527) ushr 19
                                while(lzwTable[bucket]!=0 && (lzwTable[bucket] ushr 12)!=tIdx)
                                    bucket=(bucket+1) and 8191
                                val ent = lzwTable[bucket]
                                if (ent != 0) {
                                    prefix = ent and 0xFFF
                                } else {
                                    emitCode(prefix, codeSize)
                                    if (nextCode < 4096) {
                                        lzwTable[bucket] = (tIdx shl 12) or nextCode
                                        if (nextCode == (1 shl codeSize) && codeSize < 12) codeSize++
                                        nextCode++
                                    } else {
                                        emitCode(clearCode, codeSize)
                                        codeSize = 9; nextCode = 258
                                        lzwTable.fill(0)
                                    }
                                    prefix = k
                                }
                            }
                            emitCode(prefix, codeSize)
                            if(nextCode==(1 shl codeSize) && codeSize<12) codeSize++
                            emitCode(endCode, codeSize)
                            if (bitCnt > 0) subBlock[subLen++] = (bitBuf and 0xFF).toByte()
                            if (subLen > 0) { fOut.write(subLen); fOut.write(subBlock, 0, subLen) }
                            fOut.write(0)
                        })
                    }

                    for (future in executor.invokeAll(tasks)) future.get()
                    for (w in 0 until batchCount) slots[w].frameOut.writeTo(out)
                    val doneFrames = batchStart + batchCount
                    val frac = doneFrames.toFloat() / totalFrames.toFloat()
                    onProgress(frac, "GIF89a • ${gifW}×${gifH} • Frame $doneFrames/$totalFrames (${(frac * 100).roundToInt()}%)")
                    batchStart += batchCount
                }
                out.write(0x3B); out.flush()
            }
        } finally {
            executor.shutdownNow()
            for (s in slots) s.release()
        }

    }

    private class EglBitmapSurfaceRenderer(
        surface: Surface,
        private val width: Int,
        private val height: Int,
        srcCanvasW: Int,
        srcCanvasH: Int
    ) {
        private var eglDisplay: EGLDisplay = EGL14.EGL_NO_DISPLAY
        private var eglContext: EGLContext = EGL14.EGL_NO_CONTEXT
        private var eglSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        private var texProgramId: Int = 0
        private var shapeProgramId: Int = 0
        private var texId: Int = 0
        private var shapeVboId: Int = 0
        private val locations=IntArray(7)
        private val vertexBuf: FloatBuffer
        private val texCoordBuf: FloatBuffer
        private val uTransformScaleX: Float
        private val uTransformScaleY: Float
        private val uTransformOffX: Float
        private val uTransformOffY: Float

        init {
            val fit = computeUniformFit(srcCanvasW, srcCanvasH, width, height)
            uTransformScaleX = (fit.scale * 2.0f) / width.toFloat()
            uTransformScaleY = -(fit.scale * 2.0f) / height.toFloat()
            uTransformOffX = (fit.offX / width.toFloat()) * 2.0f - 1.0f
            uTransformOffY = 1.0f - (fit.offY / height.toFloat()) * 2.0f

            val verts = floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)
            val texs = floatArrayOf(0f, 1f, 1f, 1f, 0f, 0f, 1f, 0f)
            vertexBuf = ByteBuffer.allocateDirect(verts.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(verts); position(0)
            }
            texCoordBuf = ByteBuffer.allocateDirect(texs.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
                put(texs); position(0)
            }

            try { initialize(surface) } catch (e:Throwable) { release(); throw e }
        }

        private fun initialize(surface: Surface) {
            eglDisplay = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            val vers = IntArray(2)
            check(EGL14.eglInitialize(eglDisplay, vers, 0, vers, 1))

            val attribList = intArrayOf(
                EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8, EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                0x3142, 1, EGL14.EGL_NONE
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val numConfigs = IntArray(1)
            if (!EGL14.eglChooseConfig(eglDisplay, attribList, 0, configs, 0, 1, numConfigs, 0) || numConfigs[0] <= 0) {
                val fbAttribs = intArrayOf(
                    EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8,
                    EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT, EGL14.EGL_NONE
                )
                EGL14.eglChooseConfig(eglDisplay, fbAttribs, 0, configs, 0, 1, numConfigs, 0)
            }
            val cfg = configs[0] ?: throw IllegalStateException("No EGLConfig found")
            val ctxAttribs = intArrayOf(0x3098, 2, EGL14.EGL_NONE)
            eglContext = EGL14.eglCreateContext(eglDisplay, cfg, EGL14.EGL_NO_CONTEXT, ctxAttribs, 0)
            eglSurface = EGL14.eglCreateWindowSurface(eglDisplay, cfg, surface, intArrayOf(EGL14.EGL_NONE), 0)
            check(EGL14.eglMakeCurrent(eglDisplay, eglSurface, eglSurface, eglContext))

            RunLog.event("GL ${GLES20.glGetString(GLES20.GL_RENDERER)} ${GLES20.glGetString(GLES20.GL_VERSION)}")
            val maxSize=IntArray(1); GLES20.glGetIntegerv(GLES20.GL_MAX_TEXTURE_SIZE,maxSize,0)
            check(max(width,height)<=maxSize[0]){"Canvas exceeds GPU texture limit"}
            val vTexShader = compileShader(
                GLES20.GL_VERTEX_SHADER,
                "attribute vec4 aPosition;\nattribute vec2 aTexCoord;\nvarying vec2 vTexCoord;\n" +
                "void main() {\n  gl_Position = aPosition;\n  vTexCoord = aTexCoord;\n}"
            )
            val fTexShader = compileShader(
                GLES20.GL_FRAGMENT_SHADER,
                "precision mediump float;\nvarying vec2 vTexCoord;\nuniform sampler2D sTexture;\n" +
                "void main() {\n  gl_FragColor = texture2D(sTexture, vTexCoord);\n}"
            )
            texProgramId = GLES20.glCreateProgram()
            GLES20.glAttachShader(texProgramId, vTexShader)
            GLES20.glAttachShader(texProgramId, fTexShader)
            GLES20.glLinkProgram(texProgramId)

            val vShapeShader = compileShader(
                GLES20.GL_VERTEX_SHADER,
                "uniform vec4 uTransform;\nattribute vec2 aPos;\nattribute vec2 aUV;\n" +
                "attribute vec4 aColor;\nattribute float aFeather;\nvarying vec2 vUV;\n" +
                "varying vec4 vColor;\nvarying float vFeather;\n" +
                "void main() {\n" +
                "  gl_Position = vec4(aPos.x * uTransform.x + uTransform.z, aPos.y * uTransform.y + uTransform.w, 0.0, 1.0);\n" +
                "  vUV = aUV;\n  vColor = aColor;\n  vFeather = aFeather;\n}"
            )
            val fShapeShader = compileShader(
                GLES20.GL_FRAGMENT_SHADER,
                "precision mediump float;\nvarying vec2 vUV;\nvarying vec4 vColor;\nvarying float vFeather;\n" +
                "void main() {\n" +
                "  if (vFeather < 0.0) {\n    gl_FragColor = vColor;\n  } else {\n" +
                "    float d = length(vUV);\n    if (d > 1.0) discard;\n" +
                "    float inner = clamp(1.0 - max(0.06, vFeather * 0.85), 0.05, 0.94);\n" +
                "    float w = 1.0 - smoothstep(inner, 1.0, d);\n" +
                "    gl_FragColor = vColor * w;\n  }\n}"
            )
            shapeProgramId = GLES20.glCreateProgram()
            GLES20.glAttachShader(shapeProgramId, vShapeShader)
            GLES20.glAttachShader(shapeProgramId, fShapeShader)
            GLES20.glLinkProgram(shapeProgramId)
            val linked=IntArray(1)
            for (id in intArrayOf(shapeProgramId,texProgramId)) {
                GLES20.glGetProgramiv(id,GLES20.GL_LINK_STATUS,linked,0)
                check(linked[0]!=0) { GLES20.glGetProgramInfoLog(id) }
            }
            locations[0]=GLES20.glGetAttribLocation(texProgramId, "aPosition")
            locations[1]=GLES20.glGetAttribLocation(texProgramId, "aTexCoord")
            locations[2]=GLES20.glGetUniformLocation(shapeProgramId, "uTransform")
            locations[3]=GLES20.glGetAttribLocation(shapeProgramId, "aPos")
            locations[4]=GLES20.glGetAttribLocation(shapeProgramId, "aUV")
            locations[5]=GLES20.glGetAttribLocation(shapeProgramId, "aColor")
            locations[6]=GLES20.glGetAttribLocation(shapeProgramId, "aFeather")
            check(locations.all { it>=0 })

            val texArr = IntArray(1)
            GLES20.glGenTextures(1, texArr, 0)
            texId = texArr[0]
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
            GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)

            val vboArr = IntArray(1)
            GLES20.glGenBuffers(1, vboArr, 0)
            shapeVboId = vboArr[0]
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, shapeVboId)
            GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, 65536 * GpuShapeBatcher.STRIDE_BYTES, null, GLES20.GL_DYNAMIC_DRAW)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
        }

        private fun compileShader(type: Int, src: String): Int {
            val sh = GLES20.glCreateShader(type)
            GLES20.glShaderSource(sh, src)
            GLES20.glCompileShader(sh)
            val status=IntArray(1)
            GLES20.glGetShaderiv(sh,GLES20.GL_COMPILE_STATUS,status,0)
            check(status[0]!=0) { GLES20.glGetShaderInfoLog(sh) }
            return sh
        }

        private var textureReady=false
        fun uploadTexture(bmp: Bitmap) {
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            if(textureReady)GLUtils.texSubImage2D(GLES20.GL_TEXTURE_2D,0,0,0,bmp)
            else {
                GLUtils.texImage2D(GLES20.GL_TEXTURE_2D, 0, bmp, 0)
                textureReady=true
            }
        }

        fun beginGpuFrame() {
            GLES20.glViewport(0, 0, width, height)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glUseProgram(texProgramId)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
            val aPos = locations[0]
            val aTex = locations[1]
            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, 0, vertexBuf)
            GLES20.glEnableVertexAttribArray(aTex)
            GLES20.glVertexAttribPointer(aTex, 2, GLES20.GL_FLOAT, false, 0, texCoordBuf)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glDisableVertexAttribArray(aTex)
        }

        fun drawGpuShapeBatch(batcher: GpuShapeBatcher) {
            val count = batcher.vertexCount
            if (count <= 0) return

            GLES20.glEnable(GLES20.GL_BLEND)
            if (batcher.currentEraseMode) {
                GLES20.glBlendFunc(GLES20.GL_ZERO, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            } else {
                GLES20.glBlendFunc(GLES20.GL_ONE, GLES20.GL_ONE_MINUS_SRC_ALPHA)
            }

            GLES20.glUseProgram(shapeProgramId)
            val uTrans = locations[2]
            GLES20.glUniform4f(uTrans, uTransformScaleX, uTransformScaleY, uTransformOffX, uTransformOffY)

            val buf = batcher.vertexBuffer
            buf.position(0)
            val stride = GpuShapeBatcher.STRIDE_BYTES

            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, shapeVboId)
            GLES20.glBufferSubData(GLES20.GL_ARRAY_BUFFER, 0, count * stride, buf)

            val aPos = locations[3]
            val aUV = locations[4]
            val aCol = locations[5]
            val aFea = locations[6]

            GLES20.glEnableVertexAttribArray(aPos)
            GLES20.glVertexAttribPointer(aPos, 2, GLES20.GL_FLOAT, false, stride, 0)
            GLES20.glEnableVertexAttribArray(aUV)
            GLES20.glVertexAttribPointer(aUV, 2, GLES20.GL_FLOAT, false, stride, 8)
            GLES20.glEnableVertexAttribArray(aCol)
            GLES20.glVertexAttribPointer(aCol, 4, GLES20.GL_FLOAT, false, stride, 16)
            GLES20.glEnableVertexAttribArray(aFea)
            GLES20.glVertexAttribPointer(aFea, 1, GLES20.GL_FLOAT, false, stride, 32)

            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, count)

            GLES20.glDisableVertexAttribArray(aPos)
            GLES20.glDisableVertexAttribArray(aUV)
            GLES20.glDisableVertexAttribArray(aCol)
            GLES20.glDisableVertexAttribArray(aFea)
            GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
            GLES20.glDisable(GLES20.GL_BLEND)
        }

        fun endGpuFrame(ptsNs: Long) {
            check(GLES20.glGetError()==GLES20.GL_NO_ERROR){"GPU frame failed"}
            check(EGLExt.eglPresentationTimeANDROID(eglDisplay, eglSurface, ptsNs))
            check(EGL14.eglSwapBuffers(eglDisplay, eglSurface))
        }

        fun release() {
            if (eglDisplay != EGL14.EGL_NO_DISPLAY) {
                EGL14.eglMakeCurrent(eglDisplay, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
                if (eglSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(eglDisplay, eglSurface)
                if (eglContext != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(eglDisplay, eglContext)
                EGL14.eglTerminate(eglDisplay)
            }
            eglDisplay = EGL14.EGL_NO_DISPLAY
            eglContext = EGL14.EGL_NO_CONTEXT
            eglSurface = EGL14.EGL_NO_SURFACE
        }
    }

    private inline fun publish(resolver:android.content.ContentResolver,uri:android.net.Uri,write:(OutputStream)->Unit) {
        var done=false
        try {
            checkNotNull(resolver.openOutputStream(uri)).use { write(it) }
            val values=ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING,0) }
            check(resolver.update(uri,values,null,null)>0)
            done=true
        } finally {
            if(!done) try { resolver.delete(uri,null,null) } catch (_:Exception) {}
        }
    }

    private fun overwriteUriInPlace(context: Context, uri: android.net.Uri, srcFile: File): Boolean {
        val resolver = context.contentResolver
        for (mode in arrayOf("rwt", "wt", "w")) {
            try {
                val out = resolver.openOutputStream(uri, mode) ?: continue
                out.use { dst -> FileInputStream(srcFile).use { inp -> inp.copyTo(dst, 131072) } }
                RunLog.event("tiff overwrite ok mode=$mode")
                return true
            } catch (e: Exception) { RunLog.error("tiff_overwrite_$mode", e) }
        }
        return false
    }

    private fun saveTiffToPublicStorage(
        context: Context, srcFile: File, fileName: String,
        existingUri: String? = null, onUri: (String) -> Unit = {}
    ): String {
        StudioShare.write(context, fileName, "image/tiff") { out -> srcFile.inputStream().use { it.copyTo(out) } }?.let { return it }
        if (!existingUri.isNullOrBlank() && overwriteUriInPlace(context, android.net.Uri.parse(existingUri), srcFile)) {
            return "Download/SketchBookOSS2/$fileName"
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val resolver = context.contentResolver
                val dlValues = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "image/tiff")
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/SketchBookOSS2")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val dlUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, dlValues)
                if (dlUri != null) {
                    publish(resolver, dlUri) { out -> FileInputStream(srcFile).use { inp -> inp.copyTo(out, 131072) } }
                    onUri(dlUri.toString())
                    return "Download/SketchBookOSS2/$fileName"
                }
            } catch (e: Exception) { RunLog.error("storage", e) }
            try {
                val resolver = context.contentResolver
                val picValues = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/tiff")
                    put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SketchBookOSS2")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val picUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, picValues)
                if (picUri != null) {
                    publish(resolver, picUri) { out -> FileInputStream(srcFile).use { inp -> inp.copyTo(out, 131072) } }
                    onUri(picUri.toString())
                    return "Pictures/SketchBookOSS2/$fileName"
                }
            } catch (e: Exception) { RunLog.error("storage", e) }
        }
        try {
            val pubDl = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "SketchBookOSS2")
            if (!pubDl.exists()) pubDl.mkdirs()
            val dlFile = File(pubDl, fileName)
            FileInputStream(srcFile).use { inp -> FileOutputStream(dlFile).use { out -> inp.copyTo(out, 131072) } }
            onUri(android.net.Uri.fromFile(dlFile).toString())
            return "Download/SketchBookOSS2/$fileName"
        } catch (e: Exception) { RunLog.error("storage", e) }
        val fbDir = File(context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir, "SketchBookOSS2")
        if (!fbDir.exists()) fbDir.mkdirs()
        val fbFile = File(fbDir, fileName)
        FileInputStream(srcFile).use { inp -> FileOutputStream(fbFile).use { out -> inp.copyTo(out, 131072) } }
        onUri(android.net.Uri.fromFile(fbFile).toString())
        return fbFile.absolutePath
    }

    internal fun saveVideoPublic(context: Context, srcFile: File, fileName: String, mimeType: String): String =
        saveVideoToMediaStoreOrDisk(context, srcFile, fileName, mimeType)

    private fun saveImageToMediaStoreOrDisk(
        context: Context,
        bmp: Bitmap,
        baseName: String,
        ext: String,
        mimeType: String,
        format: Bitmap.CompressFormat,
        quality: Int,
        existingUri: String? = null,
        onUri: (String) -> Unit = {}
    ): String {
        val fileName = "$baseName.$ext"
        StudioShare.write(context, fileName, mimeType) { out -> check(bmp.compress(format, quality, out)) }?.let { return it }
        if (!existingUri.isNullOrBlank()) {
            try {
                val u = android.net.Uri.parse(existingUri)
                val out = context.contentResolver.openOutputStream(u, "rwt")
                    ?: context.contentResolver.openOutputStream(u, "wt")
                if (out != null) {
                    out.use { raw -> BufferedOutputStream(raw, 131072).use { bos -> check(bmp.compress(format, quality, bos)) } }
                    return "Pictures/SketchBookOSS2/$fileName"
                }
            } catch (_: Exception) {}
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SketchBookOSS2")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                publish(resolver, uri) { out ->
                    BufferedOutputStream(out, 131072).use { bos ->
                        check(bmp.compress(format, quality, bos)) { "Image compression failed" }
                    }
                }
                onUri(uri.toString())
                return "Pictures/SketchBookOSS2/$fileName"
            }
        }

        val pubPic = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "SketchBookOSS2")
        if (!pubPic.exists()) pubPic.mkdirs()
        val outFile = File(pubPic, fileName)
        return try {
            BufferedOutputStream(FileOutputStream(outFile), 131072).use { out ->
                check(bmp.compress(format, quality, out)) { "Image compression failed" }
            }
            outFile.absolutePath
        } catch (_: Exception) {
            val fallbackDir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, "SketchBookOSS2")
            if (!fallbackDir.exists()) fallbackDir.mkdirs()
            val fbFile = File(fallbackDir, fileName)
            BufferedOutputStream(FileOutputStream(fbFile), 131072).use { out ->
                check(bmp.compress(format, quality, out)) { "Image compression failed" }
            }
            fbFile.absolutePath
        }
    }

    private fun saveRawFileToPictures(context: Context, srcFile: File, fileName: String, mimeType: String): String {
        StudioShare.write(context,fileName,mimeType){out->srcFile.inputStream().use{it.copyTo(out)}}?.let{return it}
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, mimeType)
                put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/SketchBookOSS2")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                publish(resolver,uri) { out ->
                    FileInputStream(srcFile).use { inp -> inp.copyTo(out,131072) }
                }
                return "Pictures/SketchBookOSS2/$fileName"
            }
        }
        val pubPic = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES), "SketchBookOSS2")
        if (!pubPic.exists()) pubPic.mkdirs()
        val outFile = File(pubPic, fileName)
        return try {
            FileInputStream(srcFile).use { inp ->
                FileOutputStream(outFile).use { out -> inp.copyTo(out,131072) }
            }
            outFile.absolutePath
        } catch (_: Exception) {
            val fbDir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: context.filesDir, "SketchBookOSS2")
            if (!fbDir.exists()) fbDir.mkdirs()
            val fbFile = File(fbDir, fileName)
            FileInputStream(srcFile).use { inp ->
                FileOutputStream(fbFile).use { out -> inp.copyTo(out,131072) }
            }
            fbFile.absolutePath
        }
    }

    private fun saveVideoToMediaStoreOrDisk(context: Context, srcFile: File, fileName: String, mimeType: String): String {
        StudioShare.write(context,fileName,mimeType){out->srcFile.inputStream().use{it.copyTo(out)}}?.let{return it}
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Video.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Video.Media.MIME_TYPE, mimeType)
                put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/SketchBookOSS2")
                put(MediaStore.Video.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            if (uri != null) {
                publish(resolver,uri) { out ->
                    FileInputStream(srcFile).use { inp -> inp.copyTo(out,131072) }
                }
                return "Movies/SketchBookOSS2/$fileName"
            }
        }
        val pubMov = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES), "SketchBookOSS2")
        if (!pubMov.exists()) pubMov.mkdirs()
        val outFile = File(pubMov, fileName)
        return try {
            FileInputStream(srcFile).use { inp ->
                FileOutputStream(outFile).use { out -> inp.copyTo(out,131072) }
            }
            outFile.absolutePath
        } catch (_: Exception) {
            val fbDir = File(context.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: context.filesDir, "SketchBookOSS2")
            if (!fbDir.exists()) fbDir.mkdirs()
            val fbFile = File(fbDir, fileName)
            FileInputStream(srcFile).use { inp ->
                FileOutputStream(fbFile).use { out -> inp.copyTo(out,131072) }
            }
            fbFile.absolutePath
        }
    }

    fun writeSketchbookTiff(bmp: Bitmap, out: OutputStream, logicalW: Int, logicalH: Int) {
        val w = bmp.width
        val h = bmp.height
        val imageByteCount = w * h * 4
        val softwareStr = "Autodesk SketchBook OSS ($logicalW x $logicalH)\u0000"
        val softwareBytes = softwareStr.toByteArray(Charsets.US_ASCII)

        val ifdOffset = 8
        val numEntries = 13
        val afterIfdOffset = ifdOffset + 2 + (numEntries * 12) + 4
        val bpsOffset = afterIfdOffset
        val xResOffset = bpsOffset + 8
        val yResOffset = xResOffset + 8
        val softOffset = yResOffset + 8
        val pixelDataOffset = softOffset + softwareBytes.size + (softwareBytes.size % 2)

        val headerBuf = ByteBuffer.allocate(pixelDataOffset).order(ByteOrder.LITTLE_ENDIAN)
        headerBuf.put('I'.code.toByte())
        headerBuf.put('I'.code.toByte())
        headerBuf.putShort(42)
        headerBuf.putInt(ifdOffset)

        headerBuf.position(ifdOffset)
        headerBuf.putShort(numEntries.toShort())

        fun putIfdEntry(tag: Int, type: Int, count: Int, valueOrOffset: Int) {
            headerBuf.putShort(tag.toShort())
            headerBuf.putShort(type.toShort())
            headerBuf.putInt(count)
            headerBuf.putInt(valueOrOffset)
        }

        putIfdEntry(256, 4, 1, w)
        putIfdEntry(257, 4, 1, h)
        putIfdEntry(258, 3, 4, bpsOffset)
        putIfdEntry(259, 3, 1, 1)
        putIfdEntry(262, 3, 1, 2)
        putIfdEntry(273, 4, 1, pixelDataOffset)
        putIfdEntry(277, 3, 1, 4)
        putIfdEntry(278, 4, 1, h)
        putIfdEntry(279, 4, 1, imageByteCount)
        putIfdEntry(282, 5, 1, xResOffset)
        putIfdEntry(283, 5, 1, yResOffset)
        putIfdEntry(305, 2, softwareBytes.size, softOffset)

        putIfdEntry(338,3,1,2) // straight RGBA from Bitmap.getPixels
        headerBuf.putInt(0)

        headerBuf.position(bpsOffset)
        headerBuf.putShort(8); headerBuf.putShort(8); headerBuf.putShort(8); headerBuf.putShort(8)

        headerBuf.position(xResOffset)
        headerBuf.putInt(300); headerBuf.putInt(1)
        headerBuf.position(yResOffset)
        headerBuf.putInt(300); headerBuf.putInt(1)

        headerBuf.position(softOffset)
        headerBuf.put(softwareBytes)

        val bos = BufferedOutputStream(out, 262144)
        bos.write(headerBuf.array())

        val chunkRows = min(64, h).coerceAtLeast(1)
        val chunkPixels = IntArray(w * chunkRows)
        val chunkBytes = ByteArray(w * chunkRows * 4)
        val packed=ByteBuffer.wrap(chunkBytes).order(ByteOrder.BIG_ENDIAN).asIntBuffer()
        var y = 0
        while (y < h) {
            val rows = min(chunkRows, h - y)
            bmp.getPixels(chunkPixels, 0, w, 0, y, w, rows)
            val totalPx = w * rows
            for (i in 0 until totalPx) chunkPixels[i]=Integer.rotateLeft(chunkPixels[i],8)
            packed.rewind();packed.put(chunkPixels,0,totalPx)
            bos.write(chunkBytes, 0, totalPx * 4)
            y += rows
        }
        bos.flush()
    }

    private fun sanitizeFileName(raw: String): String {
        return raw.replace(Regex("[^a-zA-Z0-9._\\- ]"), "_").trim().ifEmpty { "Untitled-1" }
    }
}
