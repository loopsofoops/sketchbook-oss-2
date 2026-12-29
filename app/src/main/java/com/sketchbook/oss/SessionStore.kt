package com.sketchbook.oss

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

internal object SessionStore {
    private const val DIR_NAME = "autosave"
    private const val TIFF_NAME = "current_session.tif"
    private const val META_NAME = "current_session.json"

    private val worker = Executors.newSingleThreadExecutor { r ->
        Thread(r, "SketchAutosave").apply { isDaemon = true }
    }
    private val savePending = AtomicBoolean(false)
    private val lastQueuedRevision = AtomicLong(-1L)
    @Volatile private var lastSavedRevision = -1L
    @Volatile var restoreFinished = false

    private fun dir(ctx: Context): File = File(ctx.filesDir, DIR_NAME).apply { mkdirs() }
    fun tiffFile(ctx: Context): File = File(dir(ctx), TIFF_NAME)
    fun metaFile(ctx: Context): File = File(dir(ctx), META_NAME)
    fun hasSavedSession(ctx: Context): Boolean = tiffFile(ctx).isFile && metaFile(ctx).isFile

    private class Snapshot(
        val width: Int, val height: Int, val name: String,
        val isDirty: Boolean, val isSavedOnce: Boolean, val lastSavedPath: String?,
        val sourceTiffUri: String?, val lastTiffUri: String?, val lastPngUri: String?,
        val selectedSetIndex: Int, val selectedBrushIndex: Int,
        val brushColor: Int, val colorHistory: List<Int>,
        val animDurationSec: Float, val clockSec: Float, val paperTint: Int,
        val revision: Long, val book: Book, val ownedBitmaps: List<Bitmap>
    ) {
        fun recycle() { for (b in ownedBitmaps) if (!b.isRecycled) b.recycle() }
    }

    private fun capture(view: SketchWorkspaceView): Snapshot? {
        val doc = view.project
        if (doc.width !in 1..8192 || doc.height !in 1..8192) return null
        val owned = ArrayList<Bitmap>()
        try {
            val layersCopy = ArrayList<ArtLayer>(doc.book.layers.size)
            for (l in doc.book.layers) {
                val passesCopy = ArrayList<Pass>(l.passes.size)
                for (p in l.passes) {
                    val bmpCopy = p.pixels?.let { src ->
                        if (!src.isRecycled) src.copy(Bitmap.Config.ARGB_8888, false)?.also { owned.add(it) } else null
                    }
                    passesCopy.add(Pass(bmpCopy, p.tracks.mapTo(ArrayList()) { it.deepCopy() }, p.op))
                }
                layersCopy.add(l.copy(passes = passesCopy))
            }
            val bookCopy = Book(
                layers = layersCopy,
                index = doc.book.index.coerceIn(0, (layersCopy.size - 1).coerceAtLeast(0)),
                paper = doc.book.paper.copy(),
                labels = ArrayList(doc.book.labels),
                groups = doc.book.groups.mapTo(ArrayList()) { it.copy() }
            )
            val modal = view.brushAndColorModal
            val colState = modal.colorState
            return Snapshot(
                doc.width, doc.height, doc.name, doc.isDirty, doc.isSavedOnce, doc.lastSavedPath,
                doc.sourceTiffUri, doc.lastTiffUri, doc.lastPngUri,
                modal.selectedSetIndex, modal.selectedBrushIndex,
                colState.currentColor, ArrayList(colState.colorHistory),
                view.animExportDurationSec, view.now(), view.modEngine.resolveUiPalette().paperTint,
                doc.revision, bookCopy, owned
            )
        } catch (t: Throwable) {
            for (b in owned) if (!b.isRecycled) b.recycle()
            RunLog.error("autosave_capture", t)
            return null
        }
    }

    private fun writeAtomically(ctx: Context, snap: Snapshot) {
        val folder = dir(ctx)
        val flat = Bitmap.createBitmap(snap.width, snap.height, Bitmap.Config.ARGB_8888)
        try {
            val tmpDoc = SketchProjectState(snap.name, snap.width, snap.height)
            tmpDoc.book = snap.book
            tmpDoc.frame(flat, snap.clockSec, BrushShaderVM(), tint = snap.paperTint)
            ProjectReader.saveBook(File(folder, TIFF_NAME), flat, tmpDoc, snap.clockSec, snap.paperTint)

            val meta = JSONObject().apply {
                put("name", snap.name)
                put("width", snap.width)
                put("height", snap.height)
                put("isDirty", snap.isDirty)
                put("isSavedOnce", snap.isSavedOnce)
                put("lastSavedPath", snap.lastSavedPath ?: JSONObject.NULL)
                put("sourceTiffUri", snap.sourceTiffUri ?: JSONObject.NULL)
                put("lastTiffUri", snap.lastTiffUri ?: JSONObject.NULL)
                put("lastPngUri", snap.lastPngUri ?: JSONObject.NULL)
                put("selectedSetIndex", snap.selectedSetIndex)
                put("selectedBrushIndex", snap.selectedBrushIndex)
                put("brushColor", snap.brushColor)
                put("colorHistory", JSONArray(snap.colorHistory))
                put("animDurationSec", snap.animDurationSec.toDouble())
                put("clockSec", snap.clockSec.toDouble())
                put("savedAtMs", System.currentTimeMillis())
            }
            val tmpMeta = File.createTempFile("session-", ".tmp", folder)
            try {
                tmpMeta.writeText(meta.toString(), Charsets.UTF_8)
                val target = File(folder, META_NAME)
                if (!tmpMeta.renameTo(target)) {
                    target.writeText(meta.toString(), Charsets.UTF_8)
                    tmpMeta.delete()
                }
            } catch (e: Throwable) {
                tmpMeta.delete()
                throw e
            }
            lastSavedRevision = snap.revision
            RunLog.event("autosave ok rev=${snap.revision} ${snap.width}x${snap.height} layers=${snap.book.layers.size}")
        } finally {
            if (!flat.isRecycled) flat.recycle()
        }
    }

    fun saveAsync(view: SketchWorkspaceView, force: Boolean = false, waitMs: Long = 0L) {
        if (!restoreFinished) return
        val rev = view.project.revision
        if (!force && rev == lastSavedRevision && rev == lastQueuedRevision.get()) return
        val snap = capture(view) ?: return
        lastQueuedRevision.set(rev)
        val appCtx = view.context.applicationContext
        val future: Future<*> = worker.submit {
            try { writeAtomically(appCtx, snap) }
            catch (t: Throwable) { RunLog.error("autosave_write", t) }
            finally { snap.recycle(); savePending.set(false) }
        }
        if (waitMs > 0L) runCatching { future.get(waitMs, TimeUnit.MILLISECONDS) }
    }

    fun markScheduled(view: SketchWorkspaceView, delayMs: Long = 2200L) {
        if (!restoreFinished) return
        if (!savePending.compareAndSet(false, true)) return
        view.postDelayed({
            savePending.set(false)
            saveAsync(view, force = false, waitMs = 0L)
        }, delayMs)
    }

    data class RestoredSession(
        val project: SketchProjectState, val clockSec: Float,
        val selectedSetIndex: Int, val selectedBrushIndex: Int,
        val brushColor: Int, val colorHistory: List<Int>, val animDurationSec: Float
    )

    fun load(ctx: Context, knownPrograms: Set<String>): RestoredSession? = try {
        val tf = tiffFile(ctx); val mf = metaFile(ctx)
        if (!tf.isFile || !mf.isFile) null else {
            val meta = JSONObject(mf.readText(Charsets.UTF_8))
            val decoded = ProjectReader.decode(tf, knownPrograms)
            val w = meta.optInt("width", decoded.bitmap.width).coerceIn(1, 8192)
            val h = meta.optInt("height", decoded.bitmap.height).coerceIn(1, 8192)
            val proj = SketchProjectState(
                name = meta.optString("name", "Untitled-1").ifBlank { "Untitled-1" },
                width = w, height = h,
                isDirty = meta.optBoolean("isDirty", true),
                isSavedOnce = meta.optBoolean("isSavedOnce", false),
                lastSavedPath = if (meta.isNull("lastSavedPath")) null else meta.optString("lastSavedPath")
            )
            proj.sourceTiffUri = if (meta.isNull("sourceTiffUri")) null else meta.optString("sourceTiffUri")
            proj.lastTiffUri = if (meta.isNull("lastTiffUri")) null else meta.optString("lastTiffUri")
            proj.lastPngUri = if (meta.isNull("lastPngUri")) null else meta.optString("lastPngUri")
            if (decoded.book != null) proj.book = decoded.book
            else { proj.canvasBitmap = decoded.bitmap; proj.temporalStrokes.addAll(decoded.strokes) }
            val hist = ArrayList<Int>()
            meta.optJSONArray("colorHistory")?.let { arr -> for (i in 0 until arr.length()) hist.add(arr.getInt(i)) }
            RestoredSession(
                proj, meta.optDouble("clockSec", decoded.clock.toDouble()).toFloat(),
                meta.optInt("selectedSetIndex", 0), meta.optInt("selectedBrushIndex", 14),
                meta.optInt("brushColor", Color.BLACK), hist,
                meta.optDouble("animDurationSec", 3.5).toFloat().coerceIn(0.5f, 60f)
            )
        }
    } catch (t: Throwable) {
        RunLog.error("autosave_restore", t)
        null
    }
}
