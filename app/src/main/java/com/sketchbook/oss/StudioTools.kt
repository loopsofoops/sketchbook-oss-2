package com.sketchbook.oss

import android.app.AlertDialog
import android.graphics.*
import android.view.MotionEvent
import java.io.File
import java.io.FileOutputStream
import kotlin.math.*

internal enum class ActiveToolBar {
    NONE, TOOLS_GRID, FILL, SYMMETRY, TRANSFORM, SELECTION, STEADY, PREDICTIVE, DRAW_STYLES, GUIDES, PERSPECTIVE
}

internal enum class SymMode { OFF, VERTICAL, HORIZONTAL, FREE_ANGLE, RADIAL, QUAD }

internal class StudioTools(private val host: SketchWorkspaceView) {
    private val doc get() = host.project
    private val ctx get() = host.context
    private val blue = 0xff1a8cff.toInt()
    private val barDark = 0xcc2c2c2e.toInt()
    private val barSolid = 0xff303030.toInt()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)

    var activeBar: ActiveToolBar = ActiveToolBar.NONE
    var autoHide: Boolean = false
    var hideChromeForStroke: Boolean = false
    var quickPuckMode: Boolean = false
    var drawStyle: Int = 0
        set(v) { field = v; host.studio.tool = v }

    var fillMode: Int = 0
    var fillTolerance: Int = 120
    var fillSampleAll: Boolean = false
    var fillContiguous: Boolean = true
    private var draggingFillSlider = false
    private var fillGradStart: PointF? = null
    private var fillGradEnd: PointF? = null

    var symMode: SymMode = SymMode.OFF
    var symRadialCount: Int = 6
    var symCenterX: Float = 0.5f
    var symCenterY: Float = 0.5f
    var symAngleDeg: Float = 0f
    private var draggingSymHandle: Int = 0

    var guideMode: Int = 0
    var guideX: Float = 0.5f
    var guideY: Float = 0.5f
    var guideAngleDeg: Float = 0f
    private var draggingGuideHandle: Int = 0
    var perspectiveMode: Int = 0
    var perspHorizonY: Float = 0.45f
    var perspVp1X: Float = 0.15f
    var perspVp2X: Float = 0.85f
    var perspVp3Y: Float = 0.10f
    private var draggingPerspHandle: Int = -1

    var steadyAmount: Float = 0f
    var predictiveLevel: Int = 0
    var steadyCursor: PointF? = null
    var steadyPen: PointF? = null
    private var predStartPt: PointF? = null
    private var predLockedAngle: Float? = null

    var selectionMode: Int = 0
    var selectionBitmap: Bitmap? = null
    var selectionBounds: RectF? = null
    private var selectionDragStart: PointF? = null
    private var selectionLassoPath: Path? = null

    var transforming: Boolean = false
    private var transformBackup: Bitmap? = null
    private var transformSource: Bitmap? = null
    private val transformMatrix = Matrix()
    private var transformDistort: Boolean = false
    private var transformShowNudge: Boolean = false
    private val distortCorners = FloatArray(8)
    private var draggingCornerIdx: Int = -1
    private var trPrevDist = 0f; private var trPrevAngle = 0f
    private var trPrevMidX = 0f; private var trPrevMidY = 0f
    private var trLastTapMs = 0L; private var trTwoFinger = false

    var recordingTimelapse: Boolean = false
    private var timelapseCount: Int = 0
    private val maxTimelapseFrames = 600
    private val timelapseDir by lazy { File(ctx.cacheDir, "timelapse").apply { mkdirs() } }

    private var draggingPuckSize = false
    private var puckDownY = 0f; private var puckStartSize = 24f

    private val hits = ArrayList<Pair<String, RectF>>()
    private val sliderTrack = RectF()

    fun symmetryCopies(): Int = when (symMode) {
        SymMode.OFF -> 1
        SymMode.VERTICAL, SymMode.HORIZONTAL, SymMode.FREE_ANGLE -> 2
        SymMode.QUAD -> 4
        SymMode.RADIAL -> symRadialCount.coerceIn(3, 16)
    }

    fun toggleToolsGrid() {
        host.studio.open = false; host.studio.modalOpen = false; host.popupState = TopPopupState.NONE
        host.fx.menuOpen = false
        activeBar = if (activeBar == ActiveToolBar.TOOLS_GRID) ActiveToolBar.NONE else ActiveToolBar.TOOLS_GRID
        host.invalidate()
    }

    fun resetForNewProject() {
        cancelTransform(restore = false); clearSelection()
        activeBar = ActiveToolBar.NONE; symMode = SymMode.OFF; guideMode = 0; perspectiveMode = 0
        fillGradStart = null; fillGradEnd = null; steadyCursor = null; steadyPen = null
        predStartPt = null; predLockedAngle = null
    }

    fun clearSelection() {
        selectionBitmap?.let { if (!it.isRecycled) it.recycle() }
        selectionBitmap = null; selectionBounds = null; selectionLassoPath = null; selectionDragStart = null
    }

    fun beginStrokeAssist(pt: PointF) { predStartPt = PointF(pt.x, pt.y); predLockedAngle = null }
    fun endStrokeAssist() { predStartPt = null; predLockedAngle = null }

    fun snapPoint(rawX: Float, rawY: Float): Pair<Float, Float> {
        val w = doc.width.toFloat(); val h = doc.height.toFloat()
        if (guideMode == 1) {
            val cx = w * guideX; val cy = h * guideY
            val rad = Math.toRadians(guideAngleDeg.toDouble())
            val ux = cos(rad).toFloat(); val uy = sin(rad).toFloat()
            val proj = (rawX - cx) * ux + (rawY - cy) * uy
            return (cx + ux * proj) to (cy + uy * proj)
        }
        if (guideMode == 2) {
            val cx = w * guideX; val cy = h * guideY
            val rx = max(16f, w * 0.35f); val ry = max(16f, h * 0.2f)
            val rad = Math.toRadians(guideAngleDeg.toDouble())
            val cs = cos(rad).toFloat(); val sn = sin(rad).toFloat()
            val dx = rawX - cx; val dy = rawY - cy
            val lx = dx * cs + dy * sn; val ly = -dx * sn + dy * cs
            val ang = atan2(ly / ry, lx / rx)
            val sx = cos(ang) * rx; val sy = sin(ang) * ry
            return (cx + sx * cs - sy * sn) to (cy + sx * sn + sy * cs)
        }
        if (perspectiveMode != 0) {
            val st = predStartPt
            if (st != null) {
                val hy = h * perspHorizonY
                val vps = when (perspectiveMode) {
                    1 -> listOf(PointF(w * 0.5f, hy))
                    2 -> listOf(PointF(w * perspVp1X, hy), PointF(w * perspVp2X, hy))
                    else -> listOf(PointF(w * perspVp1X, hy), PointF(w * perspVp2X, hy), PointF(w * 0.5f, h * perspVp3Y))
                }
                val locked = predLockedAngle
                if (locked != null) {
                    val ux = cos(locked); val uy = sin(locked)
                    val proj = (rawX - st.x) * ux + (rawY - st.y) * uy
                    return (st.x + ux * proj) to (st.y + uy * proj)
                }
                val dx = rawX - st.x; val dy = rawY - st.y
                if (hypot(dx, dy) > 18f) {
                    val strokeAng = atan2(dy, dx)
                    var bestAng: Float? = null; var bestDiff = 0.28f
                    val candidates = ArrayList<Float>()
                    candidates.add(0f); candidates.add(1.5707963f); candidates.add(-1.5707963f); candidates.add(3.1415927f)
                    for (vp in vps) candidates.add(atan2(vp.y - st.y, vp.x - st.x))
                    for (ca in candidates) {
                        var diff = abs(strokeAng - ca)
                        if (diff > PI.toFloat()) diff = (2.0 * PI).toFloat() - diff
                        val altDiff = abs(diff - PI.toFloat())
                        val d = min(diff, altDiff)
                        if (d < bestDiff) { bestDiff = d; bestAng = if (diff <= altDiff) ca else ca + PI.toFloat() }
                    }
                    if (bestAng != null) {
                        predLockedAngle = bestAng
                        val ux = cos(bestAng); val uy = sin(bestAng)
                        val proj = dx * ux + dy * uy
                        return (st.x + ux * proj) to (st.y + uy * proj)
                    }
                }
            }
        }
        return rawX to rawY
    }

    fun maybeBeautifyStroke(raw: List<PointF>): List<PointF>? {
        if (predictiveLevel <= 0 || raw.size < 6) return null
        val first = raw.first(); val last = raw.last()
        var pathLen = 0f
        var minX = Float.POSITIVE_INFINITY; var maxX = Float.NEGATIVE_INFINITY
        var minY = Float.POSITIVE_INFINITY; var maxY = Float.NEGATIVE_INFINITY
        for (i in raw.indices) {
            val p = raw[i]; minX = min(minX, p.x); maxX = max(maxX, p.x); minY = min(minY, p.y); maxY = max(maxY, p.y)
            if (i > 0) pathLen += hypot(p.x - raw[i - 1].x, p.y - raw[i - 1].y)
        }
        val chord = hypot(last.x - first.x, last.y - first.y)
        if (pathLen < 24f) return null
        val tol = 0.04f + predictiveLevel * 0.03f
        if (chord > 30f && pathLen / chord <= 1f + tol) {
            val steps = max(4, (chord / 10f).toInt())
            return List(steps + 1) { i -> val t = i.toFloat() / steps; PointF(first.x + (last.x - first.x) * t, first.y + (last.y - first.y) * t) }
        }
        val span = max(maxX - minX, maxY - minY)
        if (span > 32f && chord < span * (0.28f + predictiveLevel * 0.06f)) {
            val cx = (minX + maxX) * 0.5f; val cy = (minY + maxY) * 0.5f
            val rx = max(8f, (maxX - minX) * 0.5f); val ry = max(8f, (maxY - minY) * 0.5f)
            var err = 0f
            for (p in raw) err += abs(hypot((p.x - cx) / rx, (p.y - cy) / ry) - 1f)
            if (err / raw.size < 0.16f + predictiveLevel * 0.03f) {
                val circle = abs(rx - ry) / max(rx, ry) < 0.18f
                val erx = if (circle) (rx + ry) * 0.5f else rx; val ery = if (circle) erx else ry
                return List(65) { i -> val a = i * 6.2831853f / 64f; PointF(cx + cos(a) * erx, cy + sin(a) * ery) }
            }
        }
        return null
    }

    fun maskLayerDeltaToSelection(beforeSnapshot: Bitmap, target: Bitmap) {
        val sel = selectionBitmap ?: return
        val w = target.width; val h = target.height
        val dst = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(dst).apply { drawBitmap(target, 0f, 0f, null); drawBitmap(sel, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }) }
        val inv = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(inv).apply { drawBitmap(beforeSnapshot, 0f, 0f, null); drawBitmap(sel, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT) }) }
        target.eraseColor(0)
        Canvas(target).apply { drawBitmap(inv, 0f, 0f, null); drawBitmap(dst, 0f, 0f, null) }
        dst.recycle(); inv.recycle()
    }

    fun symPoints(x: Float, y: Float, tx: Float, ty: Float): List<FloatArray> {
        val out = ArrayList<FloatArray>(symmetryCopies())
        out.add(floatArrayOf(x, y, tx, ty))
        if (symMode == SymMode.OFF) return out
        val cx = doc.width * symCenterX; val cy = doc.height * symCenterY
        when (symMode) {
            SymMode.VERTICAL -> out.add(floatArrayOf(2f * cx - x, y, -tx, ty))
            SymMode.HORIZONTAL -> out.add(floatArrayOf(x, 2f * cy - y, tx, -ty))
            SymMode.QUAD -> {
                out.add(floatArrayOf(2f * cx - x, y, -tx, ty))
                out.add(floatArrayOf(x, 2f * cy - y, tx, -ty))
                out.add(floatArrayOf(2f * cx - x, 2f * cy - y, -tx, -ty))
            }
            SymMode.FREE_ANGLE -> {
                val rad = Math.toRadians(symAngleDeg.toDouble())
                val ax = sin(rad).toFloat(); val ay = cos(rad).toFloat()
                val dx = x - cx; val dy = y - cy; val dotP = dx * ax + dy * ay; val dotT = tx * ax + ty * ay
                out.add(floatArrayOf(2f * dotP * ax - dx + cx, 2f * dotP * ay - dy + cy, 2f * dotT * ax - tx, 2f * dotT * ay - ty))
            }
            SymMode.RADIAL -> {
                val n = symRadialCount.coerceIn(3, 16); val dx = x - cx; val dy = y - cy
                for (i in 1 until n) {
                    val a = 6.2831853f * i / n; val cs = cos(a); val sn = sin(a)
                    out.add(floatArrayOf(cx + dx * cs - dy * sn, cy + dx * sn + dy * cs, tx * cs - ty * sn, tx * sn + ty * cs))
                }
            }
            SymMode.OFF -> {}
        }
        return out
    }

    fun drawStylePoints(first: PointF, end: PointF): List<PointF> {
        val dx = end.x - first.x; val dy = end.y - first.y
        if (drawStyle !in 2..7) return listOf(end)
        val result = ArrayList<PointF>()
        fun v(p: PointF) { result.add(p); result.add(p) }
        v(first)
        if (drawStyle == 2) { v(PointF(end.x, first.y)); v(end); v(PointF(first.x, end.y)) }
        else {
            val n = when (drawStyle) { 5 -> 3; 6 -> 6; 7 -> 10; else -> 72 }
            for (i in 1 until n) {
                val a = i * 6.2831853f / n; val f = if (drawStyle == 7 && i % 2 == 1) 0.44f else 1f
                val pt = if (drawStyle == 3) PointF(first.x + dx * (1f - cos(a)), first.y + dy * sin(a))
                    else PointF(end.x - (dx * cos(a) - dy * sin(a)) * f, end.y - (dy * cos(a) + dx * sin(a)) * f)
                if (n < 72) v(pt) else result.add(pt)
            }
        }
        v(first); return result
    }

    fun enterTransformMode() {
        val l = doc.active
        if (!l.shown || l.locked) { host.showBanner(if (l.locked) "Layer locked" else "Layer hidden"); return }
        host.stopAgents(); host.studio.open = false; host.studio.modalOpen = false; host.popupState = TopPopupState.NONE
        val src = doc.ensureCanvasBitmap()
        transformBackup?.let { if (!it.isRecycled) it.recycle() }
        transformSource?.let { if (!it.isRecycled) it.recycle() }
        transformBackup = src.copy(Bitmap.Config.ARGB_8888, true)
        transformSource = src.copy(Bitmap.Config.ARGB_8888, true)
        transformMatrix.reset(); transformDistort = false; transformShowNudge = false
        val w = doc.width.toFloat(); val h = doc.height.toFloat()
        floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h).copyInto(distortCorners)
        transforming = true; activeBar = ActiveToolBar.TRANSFORM
        updateTransformPreview(); host.invalidate()
    }

    private fun updateTransformPreview() {
        val dst = doc.ensureCanvasBitmap(); val src = transformSource ?: return
        dst.eraseColor(0)
        val cv = Canvas(dst); val p = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        if (transformDistort) {
            val w = doc.width.toFloat(); val h = doc.height.toFloat()
            val m = Matrix(); m.setPolyToPoly(floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h), 0, distortCorners, 0, 4)
            cv.drawBitmap(src, m, p)
        } else cv.drawBitmap(src, transformMatrix, p)
    }

    fun applyTransform() {
        if (!transforming) return
        val backup = transformBackup; val dst = doc.ensureCanvasBitmap()
        val finalImg = dst.copy(Bitmap.Config.ARGB_8888, true)
        val srcPaint = Paint(0).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
        if (backup != null) Canvas(dst).drawBitmap(backup, 0f, 0f, srcPaint)
        doc.pushUndoSnapshot(); doc.history.touch(0f, 0f, doc.width.toFloat(), doc.height.toFloat())
        Canvas(dst).drawBitmap(finalImg, 0f, 0f, srcPaint)
        finalImg.recycle(); backup?.recycle(); transformSource?.recycle()
        transformBackup = null; transformSource = null; transforming = false; activeBar = ActiveToolBar.NONE
        doc.isDirty = true; host.markSessionDirty(); host.studio.invalidateThumbs(); host.showBanner("Transform applied")
    }

    fun cancelTransform(restore: Boolean = true) {
        if (!transforming) return
        val backup = transformBackup
        if (restore && backup != null && !backup.isRecycled) {
            val srcPaint = Paint(0).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
            Canvas(doc.ensureCanvasBitmap()).drawBitmap(backup, 0f, 0f, srcPaint)
        }
        backup?.recycle(); transformSource?.recycle()
        transformBackup = null; transformSource = null; transforming = false; activeBar = ActiveToolBar.NONE
        host.invalidate()
    }

    private fun computeColorMask(pt: PointF, sampleAll: Boolean, contiguous: Boolean, tolerance: Int): BooleanArray? {
        if (doc.width * doc.height > 12_000_000) { host.showBanner("Limit • 12 MP"); return null }
        val w = doc.width; val h = doc.height
        val sx = pt.x.toInt().coerceIn(0, w - 1); val sy = pt.y.toInt().coerceIn(0, h - 1)
        val sample = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val vm = BrushShaderVM()
        if (sampleAll) Layers.compose(Canvas(sample), doc, host.now(), vm, host.modEngine.resolveUiPalette().paperTint)
        else Layers.layer(Canvas(sample), doc, doc.active, host.now(), vm)
        val data = IntArray(w * h); sample.getPixels(data, 0, w, 0, 0, w, h); sample.recycle()
        val target = data[sy * w + sx]
        val tr = (target shr 16) and 255; val tg = (target shr 8) and 255; val tb = target and 255; val ta = target ushr 24
        val tolSq = tolerance * tolerance * 3
        fun match(c: Int): Boolean {
            val dr = ((c shr 16) and 255) - tr; val dg = ((c shr 8) and 255) - tg; val db = (c and 255) - tb; val da = (c ushr 24) - ta
            return dr * dr + dg * dg + db * db + da * da <= tolSq
        }
        val mask = BooleanArray(w * h)
        if (contiguous) {
            val stack = IntArray(w * h); var sp = 0
            val startIdx = sy * w + sx; mask[startIdx] = true; stack[sp++] = startIdx
            while (sp > 0) {
                val idx = stack[--sp]; val x = idx % w
                if (x > 0 && !mask[idx - 1] && match(data[idx - 1])) { mask[idx - 1] = true; stack[sp++] = idx - 1 }
                if (x + 1 < w && !mask[idx + 1] && match(data[idx + 1])) { mask[idx + 1] = true; stack[sp++] = idx + 1 }
                if (idx >= w && !mask[idx - w] && match(data[idx - w])) { mask[idx - w] = true; stack[sp++] = idx - w }
                if (idx + w < data.size && !mask[idx + w] && match(data[idx + w])) { mask[idx + w] = true; stack[sp++] = idx + w }
            }
        } else { for (i in data.indices) if (match(data[i])) mask[i] = true }
        return mask
    }

    private fun performMagicWand(pt: PointF) {
        val mask = computeColorMask(pt, fillSampleAll, true, fillTolerance) ?: return
        val w = doc.width; val h = doc.height; val px = IntArray(w * h)
        var x0 = w; var y0 = h; var x1 = -1; var y1 = -1
        for (i in mask.indices) if (mask[i]) {
            px[i] = Color.WHITE; val x = i % w; val y = i / w
            if (x < x0) x0 = x; if (x > x1) x1 = x; if (y < y0) y0 = y; if (y > y1) y1 = y
        }
        if (x1 < 0) { host.showBanner("Nothing selected"); return }
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); bmp.setPixels(px, 0, w, 0, 0, w, h)
        selectionBitmap?.recycle(); selectionBitmap = bmp
        selectionBounds = RectF(x0.toFloat(), y0.toFloat(), (x1 + 1).toFloat(), (y1 + 1).toFloat())
        host.showBanner("Magic Wand selection active"); host.invalidate()
    }

    private fun performFill(pt: PointF) {
        val l = doc.active
        if (!l.shown || l.locked) { host.showBanner(if (l.locked) "Layer locked" else "Layer hidden"); return }
        val mask = computeColorMask(pt, fillSampleAll, fillContiguous, fillTolerance) ?: return
        val w = doc.width; val h = doc.height
        selectionBitmap?.let { sel ->
            val selPx = IntArray(w * h); sel.getPixels(selPx, 0, w, 0, 0, w, h)
            for (i in mask.indices) if ((selPx[i] ushr 24) < 16) mask[i] = false
        }
        val color = host.brushAndColorModal.colorState.currentColor
        val alpha = (host.brushAndColorModal.selectedBrush().opacity * 2.55f).roundToInt().coerceIn(1, 255)
        val fillCol = (alpha shl 24) or (color and 0xffffff)
        val data = IntArray(w * h); for (i in mask.indices) if (mask[i]) data[i] = fillCol
        host.stopAgents()
        if (!doc.beginPaint(false, false)) { host.showBanner("Layer unavailable"); return }
        val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); out.setPixels(data, 0, w, 0, 0, w, h)
        doc.history.touch(0f, 0f, w.toFloat(), h.toFloat())
        doc.raster().drawBitmap(out, 0f, 0f, null); out.recycle()
        doc.isDirty = true; host.markSessionDirty(); host.studio.invalidateThumbs(); host.invalidate()
    }

    private fun performGradient(a: PointF, b: PointF) {
        val l = doc.active; if (!l.shown || l.locked) return
        val dist = hypot(b.x - a.x, b.y - a.y)
        if (dist < 10f) { performFill(a); return }
        if (!doc.beginPaint(false, false)) return
        val c1 = host.brushAndColorModal.colorState.currentColor
        val c2 = host.brushAndColorModal.colorState.previousColor
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = if (fillMode == 1) LinearGradient(a.x, a.y, b.x, b.y, c1, c2, Shader.TileMode.CLAMP)
                else RadialGradient(a.x, a.y, dist, c1, c2, Shader.TileMode.CLAMP)
            alpha = (host.brushAndColorModal.selectedBrush().opacity * 2.55f).roundToInt().coerceIn(1, 255)
        }
        doc.history.touch(0f, 0f, doc.width.toFloat(), doc.height.toFloat())
        val cv = doc.raster(); val sel = selectionBitmap
        if (sel != null) {
            val layer = Bitmap.createBitmap(doc.width, doc.height, Bitmap.Config.ARGB_8888)
            Canvas(layer).apply {
                drawRect(0f, 0f, doc.width.toFloat(), doc.height.toFloat(), p)
                drawBitmap(sel, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
            }
            cv.drawBitmap(layer, 0f, 0f, null); layer.recycle()
        } else cv.drawRect(0f, 0f, doc.width.toFloat(), doc.height.toFloat(), p)
        doc.isDirty = true; host.markSessionDirty(); host.studio.invalidateThumbs(); host.invalidate()
    }

    fun handleCanvasToolTap(pt: PointF) {
        when (drawStyle) {
            8 -> host.showSimpleInputModal("Add Text", "") { value ->
                if (value.isNotBlank() && doc.canAdd()) {
                    val bmp = Bitmap.createBitmap(doc.width, doc.height, Bitmap.Config.ARGB_8888)
                    val p = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                        color = host.brushAndColorModal.colorState.currentColor
                        textSize = max(36f, host.brushAndColorModal.selectedBrush().size * 2.2f)
                        typeface = Typeface.DEFAULT_BOLD
                    }
                    Canvas(bmp).drawText(value, pt.x, pt.y, p)
                    doc.pushUndoSnapshot()
                    doc.book.layers.add(ArtLayer(value.take(20), passes = mutableListOf(Pass(bmp))))
                    doc.select(doc.book.layers.lastIndex)
                    drawStyle = 0; enterTransformMode()
                }
            }
            9 -> performFill(pt)
            10 -> if (doc.beginPaint(false, false)) {
                doc.history.touch(0f, 0f, doc.width.toFloat(), doc.height.toFloat())
                doc.raster().drawColor(host.brushAndColorModal.colorState.currentColor)
                doc.isDirty = true; host.markSessionDirty(); host.studio.invalidateThumbs()
            }
        }
    }

    fun captureTimelapseFrame() {
        if (!recordingTimelapse || timelapseCount >= maxTimelapseFrames) return
        try {
            val scale = min(1f, 720f / max(doc.width, doc.height))
            val w = max(16, (doc.width * scale).roundToInt()) and 0xfffe
            val h = max(16, (doc.height * scale).roundToInt()) and 0xfffe
            val snap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            doc.frame(snap, host.now(), BrushShaderVM(), true, host.modEngine.resolveUiPalette().paperTint)
            FileOutputStream(File(timelapseDir, String.format(java.util.Locale.ROOT, "f_%05d.jpg", timelapseCount++))).use {
                snap.compress(Bitmap.CompressFormat.JPEG, 82, it)
            }
            snap.recycle()
        } catch (t: Throwable) { RunLog.error("timelapse_capture", t) }
    }

    private fun showTimelapseMenu() {
        val opts = arrayOf(
            if (recordingTimelapse) "Stop recording ($timelapseCount frames)" else "Start recording time-lapse",
            "Export time-lapse MP4 ($timelapseCount frames)",
            "Clear recorded frames"
        )
        AlertDialog.Builder(ctx).setTitle("Time-lapse").setItems(opts) { _, i ->
            when (i) {
                0 -> { recordingTimelapse = !recordingTimelapse; if (recordingTimelapse) captureTimelapseFrame(); host.showBanner(if (recordingTimelapse) "Time-lapse recording ON" else "Time-lapse paused ($timelapseCount frames)") }
                1 -> exportTimelapse()
                2 -> { recordingTimelapse = false; timelapseCount = 0; timelapseDir.listFiles()?.forEach { it.delete() }; host.showBanner("Time-lapse cleared") }
            }
        }.setNegativeButton("Close", null).show()
    }

    private fun exportTimelapse() {
        val files = timelapseDir.listFiles()?.filter { it.extension == "jpg" }?.sortedBy { it.name }.orEmpty()
        if (files.size < 2) { host.showBanner("Record at least 2 strokes first"); return }
        if (host.isSavingInProgress) return
        host.isSavingInProgress = true; host.savingModalTitle = "Exporting Time-lapse…"
        host.savingModalSubtitle = "${files.size} frames"; host.savingProgressFraction = 0.05f; host.invalidate()
        val appCtx = ctx.applicationContext
        Thread {
            val res = runCatching {
                val first = BitmapFactory.decodeFile(files.first().path)
                val w = max(16, first.width + (first.width and 1)); val h = max(16, first.height + (first.height and 1)); first.recycle()
                val out = File(appCtx.cacheDir, "timelapse_${System.currentTimeMillis()}.mp4")
                try {
                    SoftMovie.encode(out, false, w, h, files.size, { frac, msg ->
                        host.savingProgressFraction = frac; host.savingModalSubtitle = msg; host.postInvalidateOnAnimation()
                    }) { target, idx ->
                        val fBmp = BitmapFactory.decodeFile(files[idx].path)
                        Canvas(target).drawBitmap(fBmp, null, RectF(0f, 0f, w.toFloat(), h.toFloat()), null)
                        fBmp.recycle()
                    }
                    ProjectStorageManager.saveVideoPublic(appCtx, out, "TimeLapse_${System.currentTimeMillis() % 10000}.mp4", "video/mp4")
                } finally { out.delete() }
            }
            host.post {
                host.isSavingInProgress = false; host.savingProgressFraction = -1f
                res.onSuccess { host.showBanner("Time-lapse -> $it") }.onFailure { host.showBanner("Time-lapse failed: ${it.message}") }
                host.invalidate()
            }
        }.start()
    }

    fun drawCanvasOverlays(c: Canvas, page: RectF, scale: Float) {
        val w = page.width(); val h = page.height(); val inv = 1f / max(0.001f, scale)

        selectionBounds?.let { b ->
            stroke.strokeWidth = 2.5f * inv; stroke.color = Color.WHITE; stroke.pathEffect = null; c.drawRect(b, stroke)
            stroke.color = Color.BLACK
            stroke.pathEffect = DashPathEffect(floatArrayOf(8f * inv, 8f * inv), ((System.nanoTime() / 80_000_000L) % 16).toFloat() * inv)
            c.drawRect(b, stroke); stroke.pathEffect = null
        }
        selectionLassoPath?.let { lp ->
            stroke.strokeWidth = 2.5f * inv; stroke.color = blue
            stroke.pathEffect = DashPathEffect(floatArrayOf(8f * inv, 6f * inv), 0f); c.drawPath(lp, stroke); stroke.pathEffect = null
        }

        val gs = fillGradStart; val ge = fillGradEnd
        if (activeBar == ActiveToolBar.FILL && fillMode != 0 && gs != null && ge != null) {
            stroke.color = blue; stroke.strokeWidth = 3f * inv; c.drawLine(gs.x, gs.y, ge.x, ge.y, stroke)
            ink.color = Color.WHITE; c.drawCircle(gs.x, gs.y, 10f * inv, ink); ink.color = blue; c.drawCircle(ge.x, ge.y, 10f * inv, ink)
        }

        if (guideMode != 0) {
            stroke.strokeWidth = 1.8f * inv; stroke.color = 0xa04e91d5.toInt()
            when (guideMode) {
                1 -> {
                    c.save(); c.translate(w * guideX, h * guideY); c.rotate(guideAngleDeg)
                    c.drawLine(-(w + h), -42f * inv, w + h, -42f * inv, stroke); c.drawLine(-(w + h), 42f * inv, w + h, 42f * inv, stroke)
                    ink.color = 0x224e91d5; c.drawRect(-(w + h), -42f * inv, w + h, 42f * inv, ink)
                    if (activeBar == ActiveToolBar.GUIDES) {
                        ink.color = 0xeeededed.toInt(); c.drawCircle(0f, 0f, 34f * inv, ink); c.drawCircle(180f * inv, 0f, 28f * inv, ink)
                        ink.color = blue; c.drawCircle(0f, 0f, 9f * inv, ink); c.drawCircle(180f * inv, 0f, 8f * inv, ink)
                    }
                    c.restore()
                }
                2 -> {
                    c.save(); c.translate(w * guideX, h * guideY); c.rotate(guideAngleDeg)
                    c.drawOval(RectF(-w * 0.35f, -h * 0.2f, w * 0.35f, h * 0.2f), stroke)
                    if (activeBar == ActiveToolBar.GUIDES) {
                        ink.color = 0xeeededed.toInt(); c.drawCircle(0f, 0f, 34f * inv, ink); c.drawCircle(180f * inv, 0f, 28f * inv, ink)
                        ink.color = blue; c.drawCircle(0f, 0f, 9f * inv, ink); c.drawCircle(180f * inv, 0f, 8f * inv, ink)
                    }
                    c.restore()
                }
                3, 4, 5 -> {
                    val f = when (guideMode) { 3 -> 1f / 3f; 4 -> 0.5f; else -> 0.382f }
                    for (p in floatArrayOf(f, 1f - f)) { c.drawLine(w * p, 0f, w * p, h, stroke); c.drawLine(0f, h * p, w, h * p, stroke) }
                }
                6 -> { c.drawLine(0f, 0f, w, h, stroke); c.drawLine(0f, h, w, 0f, stroke) }
                7 -> { c.drawRect(0.05f * w, 0.05f * h, 0.95f * w, 0.95f * h, stroke); c.drawRect(0.1f * w, 0.1f * h, 0.9f * w, 0.9f * h, stroke) }
            }
        }

        if (perspectiveMode != 0) {
            val hy = h * perspHorizonY
            stroke.strokeWidth = 2f * inv; stroke.color = 0xb01677db.toInt(); c.drawLine(0f, hy, w, hy, stroke)
            val vps = when (perspectiveMode) {
                1 -> listOf(PointF(w * 0.5f, hy))
                2 -> listOf(PointF(w * perspVp1X, hy), PointF(w * perspVp2X, hy))
                else -> listOf(PointF(w * perspVp1X, hy), PointF(w * perspVp2X, hy), PointF(w * 0.5f, h * perspVp3Y))
            }
            stroke.color = 0x551677db; stroke.strokeWidth = 1.4f * inv
            for (vp in vps) {
                for (a in 0 until 16) { val rad = a * 6.2831853f / 16f; c.drawLine(vp.x, vp.y, vp.x + cos(rad) * (w + h), vp.y + sin(rad) * (w + h), stroke) }
                ink.color = blue; c.drawCircle(vp.x, vp.y, 18f * inv, ink); ink.color = Color.WHITE; c.drawCircle(vp.x, vp.y, 8f * inv, ink)
            }
        }

        if (symMode != SymMode.OFF) {
            val cx = w * symCenterX; val cy = h * symCenterY
            stroke.color = 0xff222222.toInt(); stroke.strokeWidth = 2.4f * inv
            stroke.pathEffect = DashPathEffect(floatArrayOf(10f * inv, 8f * inv), 0f)
            when (symMode) {
                SymMode.VERTICAL -> c.drawLine(cx, -h, cx, h * 2f, stroke)
                SymMode.HORIZONTAL -> c.drawLine(-w, cy, w * 2f, cy, stroke)
                SymMode.QUAD -> { c.drawLine(cx, -h, cx, h * 2f, stroke); c.drawLine(-w, cy, w * 2f, cy, stroke) }
                SymMode.FREE_ANGLE -> {
                    val rad = Math.toRadians(symAngleDeg.toDouble())
                    val ax = sin(rad).toFloat() * (w + h); val ay = cos(rad).toFloat() * (w + h)
                    c.drawLine(cx - ax, cy - ay, cx + ax, cy + ay, stroke)
                }
                SymMode.RADIAL -> {
                    val n = symRadialCount.coerceIn(3, 16)
                    for (i in 0 until n) { val a = 6.2831853f * i / n; c.drawLine(cx, cy, cx + cos(a) * (w + h), cy + sin(a) * (w + h), stroke) }
                }
                SymMode.OFF -> {}
            }
            stroke.pathEffect = null

            if (activeBar == ActiveToolBar.SYMMETRY) {
                ink.color = 0xeeededed.toInt(); c.drawCircle(cx, cy, 42f * inv, ink)
                ink.color = 0xff888888.toInt(); c.drawCircle(cx, cy, 12f * inv, ink)
                if (symMode == SymMode.FREE_ANGLE) {
                    val rad = Math.toRadians(symAngleDeg.toDouble())
                    val rx = cx - sin(rad).toFloat() * 190f * inv; val ry = cy - cos(rad).toFloat() * 190f * inv
                    ink.color = 0xeeededed.toInt(); c.drawCircle(rx, ry, 42f * inv, ink)
                    stroke.color = 0xff888888.toInt(); stroke.strokeWidth = 4f * inv
                    c.drawArc(RectF(rx - 22f * inv, ry - 22f * inv, rx + 22f * inv, ry + 22f * inv), -60f, 270f, false, stroke)
                }
            }
        }

        if (transforming && transformDistort) {
            stroke.color = blue; stroke.strokeWidth = 2.6f * inv
            c.drawPath(Path().apply {
                moveTo(distortCorners[0], distortCorners[1]); lineTo(distortCorners[2], distortCorners[3])
                lineTo(distortCorners[4], distortCorners[5]); lineTo(distortCorners[6], distortCorners[7]); close()
            }, stroke)
            for (i in 0..3) {
                val hx = distortCorners[i * 2]; val hy = distortCorners[i * 2 + 1]
                ink.color = Color.WHITE; c.drawCircle(hx, hy, 22f * inv, ink); ink.color = blue; c.drawCircle(hx, hy, 14f * inv, ink)
            }
        }

        val sc = steadyCursor; val sp = steadyPen
        if (steadyAmount > 0.05f && sc != null && sp != null) {
            stroke.color = blue; stroke.strokeWidth = 2.4f * inv
            c.drawLine(sc.x, sc.y, sp.x, sp.y, stroke); c.drawCircle(sc.x, sc.y, 10f * inv, stroke)
        }
    }

    fun drawScreenOverlays(c: Canvas, sx: Float, viewH: Float) {
        hits.clear(); val unitH = viewH / sx
        c.save(); c.scale(sx, sx)
        when (activeBar) {
            ActiveToolBar.TOOLS_GRID -> drawToolsGrid(c)
            ActiveToolBar.FILL -> drawFillBar(c)
            ActiveToolBar.SYMMETRY -> drawSymmetryBar(c)
            ActiveToolBar.TRANSFORM -> drawTransformBar(c, unitH)
            ActiveToolBar.SELECTION -> drawSelectionBar(c)
            ActiveToolBar.STEADY -> drawSingleSliderBar(c, "Steady Stroke", "${(steadyAmount * 100f).roundToInt()}%", steadyAmount / 0.92f)
            ActiveToolBar.PREDICTIVE -> drawSingleSliderBar(c, "Predictive Stroke", if (predictiveLevel == 0) "Off" else "Level $predictiveLevel", predictiveLevel / 5f)
            ActiveToolBar.DRAW_STYLES -> drawDrawStylesBar(c)
            ActiveToolBar.GUIDES -> drawGuidesBar(c)
            ActiveToolBar.PERSPECTIVE -> drawPerspectiveBar(c)
            ActiveToolBar.NONE -> {}
        }
        if (quickPuckMode && activeBar == ActiveToolBar.NONE) drawQuickPuck(c, unitH)
        c.restore()
    }

    private fun drawToolsGrid(c: Canvas) {
        val tiles = listOf(
            "TOOL_SEL" to "Selection", "TOOL_TRF" to "Transform", "TOOL_FILL" to "Fill",
            "TOOL_GUIDE" to "Guides", "TOOL_SYM" to "Symmetry", "TOOL_STYLE" to "Draw Styles",
            "TOOL_STEADY" to "Steady Stroke", "TOOL_PRED" to "Predictive Stroke", "TOOL_IMPORT" to "Import Image",
            "TOOL_PERSP" to "Perspective\nGuides", "TOOL_TEXT" to "Text", "TOOL_TIMELAPSE" to "Time-lapse",
            "TOOL_AUTOHIDE" to "Auto Hide", "TOOL_FX" to "Studio FX"
        )
        val startX = 240f; val startY = 136f; val tileW = 196f; val tileH = 186f; val gap = 10f
        for ((i, item) in tiles.withIndex()) {
            val x = startX + (i % 3) * (tileW + gap); val y = startY + (i / 3) * (tileH + gap)
            val r = RectF(x, y, x + tileW, y + tileH)
            val isOn = when (item.first) {
                "TOOL_AUTOHIDE" -> autoHide; "TOOL_TIMELAPSE" -> recordingTimelapse; "TOOL_SYM" -> symMode != SymMode.OFF
                "TOOL_STEADY" -> steadyAmount > 0.05f; "TOOL_PRED" -> predictiveLevel > 0; "TOOL_GUIDE" -> guideMode != 0
                "TOOL_PERSP" -> perspectiveMode != 0; "TOOL_STYLE" -> drawStyle != 0
                "TOOL_FX" -> host.fx.mirrorView || host.fx.valueCheckGrayscale; else -> false
            }
            ink.color = 0x22000000; c.drawRect(x + 2f, y + 3f, r.right + 2f, r.bottom + 3f, ink)
            ink.color = if (item.first == "TOOL_FX") 0xfff0f6ff.toInt() else if (isOn) 0xffe6f2ff.toInt() else Color.WHITE
            c.drawRect(r, ink)
            if (isOn || item.first == "TOOL_FX") { stroke.color = blue; stroke.strokeWidth = 3f; c.drawRect(r, stroke) }
            drawToolTileIcon(c, item.first, r.centerX(), r.top + 74f, if (isOn || item.first == "TOOL_FX") blue else 0xff5a5a5a.toInt())
            text.color = 0xff222222.toInt(); text.textSize = 23f; text.textAlign = Paint.Align.CENTER
            val lines = item.second.split("\n")
            if (lines.size == 1) c.drawText(lines[0], r.centerX(), r.bottom - 26f, text)
            else { c.drawText(lines[0], r.centerX(), r.bottom - 44f, text); c.drawText(lines[1], r.centerX(), r.bottom - 18f, text) }
            hits.add(item.first to r)
        }
    }

    private fun drawFillBar(c: Canvas) {
        val bar = RectF(126f, 138f, 954f, 408f)
        ink.color = barDark; c.drawRect(bar, ink)
        ink.color = 0xff4a4a4c.toInt(); c.drawLine(bar.left, 250f, bar.right, 250f, ink)
        c.drawLine(258f, bar.top, 258f, 250f, ink); c.drawLine(822f, bar.top, 822f, 250f, ink)
        stroke.color = Color.WHITE; stroke.strokeWidth = 5f
        c.drawLine(174f, 176f, 210f, 212f, stroke); c.drawLine(210f, 176f, 174f, 212f, stroke)
        hits.add("BAR_CLOSE" to RectF(bar.left, bar.top, 258f, 250f))
        for (i in 0..2) {
            val cx = 328f + i * 116f; val r = RectF(cx - 34f, 172f, cx + 34f, 218f)
            if (i == 0) { ink.color = if (fillMode == 0) blue else 0xff888888.toInt(); c.drawRoundRect(r, 6f, 6f, ink) }
            else {
                ink.shader = if (i == 1) LinearGradient(r.left, r.centerY(), r.right, r.centerY(), Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP)
                    else RadialGradient(r.centerX(), r.centerY(), 30f, Color.WHITE, Color.BLACK, Shader.TileMode.CLAMP)
                c.drawRoundRect(r, 6f, 6f, ink); ink.shader = null
                stroke.color = if (fillMode == i) blue else Color.WHITE; stroke.strokeWidth = 3f; c.drawRoundRect(r, 6f, 6f, stroke)
            }
            hits.add("FILL_MODE_$i" to RectF(cx - 52f, bar.top, cx + 52f, 250f))
        }
        stroke.color = Color.WHITE; stroke.strokeWidth = 5f
        c.drawLine(868f, 198f, 886f, 216f, stroke); c.drawLine(886f, 216f, 916f, 178f, stroke)
        hits.add("BAR_CLOSE" to RectF(822f, bar.top, bar.right, 250f))
        text.textAlign = Paint.Align.LEFT; text.textSize = 30f; text.color = 0xffcccccc.toInt()
        c.drawText("Tolerance", bar.left + 44f, 300f, text)
        text.textAlign = Paint.Align.RIGHT; c.drawText("$fillTolerance", 664f, 300f, text)
        val tL = bar.left + 44f; val tR = 664f; val tY = 350f
        sliderTrack.set(tL - 20f, tY - 40f, tR + 20f, tY + 40f)
        val thumbX = tL + (tR - tL) * ((fillTolerance - 1) / 254f)
        stroke.color = 0xffcccccc.toInt(); stroke.strokeWidth = 5f; c.drawLine(thumbX, tY, tR, tY, stroke)
        stroke.color = blue; c.drawLine(tL, tY, thumbX, tY, stroke)
        ink.color = Color.WHITE; c.drawCircle(thumbX, tY, 24f, ink)
        ink.color = 0xff4a4a4c.toInt(); c.drawLine(704f, 250f, 704f, bar.bottom, ink)
        SketchIcons.drawTopIcon7Layers(c, 766f, 326f, 120f, if (fillSampleAll) blue else Color.WHITE, barSolid)
        hits.add("FILL_SAMPLE_ALL" to RectF(704f, 250f, 828f, bar.bottom))
        stroke.color = if (fillContiguous) blue else Color.WHITE; stroke.strokeWidth = 3.5f; c.drawCircle(890f, 326f, 28f, stroke)
        ink.color = if (fillContiguous) blue else Color.WHITE; c.drawCircle(890f, 326f, 8f, ink)
        hits.add("FILL_CONTIGUOUS" to RectF(828f, 250f, bar.right, bar.bottom))
    }

    private fun drawSymmetryBar(c: Canvas) {
        val bar = RectF(126f, 138f, 954f, 252f); ink.color = barDark; c.drawRect(bar, ink)
        ink.color = 0xff4a4a4c.toInt(); c.drawLine(258f, bar.top, 258f, bar.bottom, ink); c.drawLine(822f, bar.top, 822f, bar.bottom, ink)
        stroke.color = Color.WHITE; stroke.strokeWidth = 5f
        c.drawLine(174f, 176f, 210f, 212f, stroke); c.drawLine(210f, 176f, 174f, 212f, stroke)
        hits.add("BAR_CLOSE" to RectF(bar.left, bar.top, 258f, bar.bottom))
        val modes = listOf(SymMode.VERTICAL, SymMode.HORIZONTAL, SymMode.FREE_ANGLE, SymMode.RADIAL, SymMode.QUAD)
        val slotW = (822f - 258f) / modes.size
        for ((i, m) in modes.withIndex()) {
            val cx = 258f + slotW * (i + 0.5f); val cy = bar.centerY(); val col = if (symMode == m) blue else Color.WHITE
            stroke.color = col; stroke.strokeWidth = 3.5f
            when (m) {
                SymMode.VERTICAL -> {
                    stroke.pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f); c.drawLine(cx, cy - 28f, cx, cy + 28f, stroke); stroke.pathEffect = null
                    c.drawLine(cx - 22f, cy - 22f, cx - 10f, cy, stroke); c.drawLine(cx - 10f, cy, cx - 22f, cy + 22f, stroke)
                    c.drawLine(cx + 22f, cy - 22f, cx + 10f, cy, stroke); c.drawLine(cx + 10f, cy, cx + 22f, cy + 22f, stroke)
                }
                SymMode.HORIZONTAL -> {
                    stroke.pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f); c.drawLine(cx - 28f, cy, cx + 28f, cy, stroke); stroke.pathEffect = null
                    c.drawLine(cx - 22f, cy - 22f, cx, cy - 10f, stroke); c.drawLine(cx, cy - 10f, cx + 22f, cy - 22f, stroke)
                    c.drawLine(cx - 22f, cy + 22f, cx, cy + 10f, stroke); c.drawLine(cx, cy + 10f, cx + 22f, cy + 22f, stroke)
                }
                SymMode.FREE_ANGLE -> {
                    c.save(); c.rotate(35f, cx, cy)
                    stroke.pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f); c.drawLine(cx, cy - 30f, cx, cy + 30f, stroke); stroke.pathEffect = null
                    c.drawLine(cx - 18f, cy - 18f, cx - 8f, cy, stroke); c.drawLine(cx + 18f, cy + 18f, cx + 8f, cy, stroke); c.restore()
                }
                SymMode.RADIAL -> {
                    for (k in 0 until 6) { val a = k * 6.2831853f / 6f; c.drawLine(cx + cos(a) * 8f, cy + sin(a) * 8f, cx + cos(a) * 26f, cy + sin(a) * 26f, stroke) }
                    text.textSize = 18f; text.color = col; text.textAlign = Paint.Align.CENTER; c.drawText("×$symRadialCount", cx, cy + 44f, text)
                }
                SymMode.QUAD -> { c.drawLine(cx, cy - 26f, cx, cy + 26f, stroke); c.drawLine(cx - 26f, cy, cx + 26f, cy, stroke) }
                SymMode.OFF -> {}
            }
            hits.add("SYM_MODE_${m.name}" to RectF(258f + slotW * i, bar.top, 258f + slotW * (i + 1), bar.bottom))
        }
        stroke.color = Color.WHITE; stroke.strokeWidth = 4f
        c.drawLine(888f, 174f, 888f, 204f, stroke); c.drawLine(874f, 192f, 888f, 206f, stroke); c.drawLine(902f, 192f, 888f, 206f, stroke)
        hits.add("SYM_CYCLE_RADIAL" to RectF(822f, bar.top, bar.right, bar.bottom))
    }

    private fun drawTransformBar(c: Canvas, unitH: Float) {
        val bar = RectF(126f, 108f, 954f, 232f); ink.color = barDark; c.drawRect(bar, ink)
        ink.color = 0xff4a4a4c.toInt(); c.drawLine(826f, bar.top, 826f, bar.bottom, ink)
        val items = listOf("TRF_DISTORT", "TRF_NUDGE", "TRF_FLIPH", "TRF_FLIPV", "TRF_ROT90", "TRF_FIT")
        val slotW = (826f - 126f) / items.size
        for ((i, id) in items.withIndex()) {
            val cx = 126f + slotW * (i + 0.5f); val cy = bar.centerY()
            val col = if ((id == "TRF_DISTORT" && transformDistort) || (id == "TRF_NUDGE" && transformShowNudge)) blue else Color.WHITE
            stroke.color = col; stroke.strokeWidth = 3.5f
            when (id) {
                "TRF_DISTORT" -> c.drawPath(Path().apply { moveTo(cx - 18f, cy - 20f); lineTo(cx + 22f, cy - 12f); lineTo(cx + 16f, cy + 20f); lineTo(cx - 22f, cy + 16f); close() }, stroke)
                "TRF_NUDGE" -> { c.drawCircle(cx, cy, 24f, stroke); ink.color = col; c.drawCircle(cx, cy, 6f, ink) }
                "TRF_FLIPH" -> { c.drawRect(cx - 22f, cy - 18f, cx - 4f, cy + 18f, stroke); c.drawRect(cx + 4f, cy - 18f, cx + 22f, cy + 18f, stroke) }
                "TRF_FLIPV" -> { c.drawRect(cx - 20f, cy - 20f, cx + 20f, cy - 4f, stroke); c.drawRect(cx - 20f, cy + 4f, cx + 20f, cy + 20f, stroke) }
                "TRF_ROT90" -> c.drawArc(RectF(cx - 20f, cy - 20f, cx + 20f, cy + 20f), -45f, 270f, false, stroke)
                "TRF_FIT" -> c.drawRect(cx - 22f, cy - 16f, cx + 22f, cy + 16f, stroke)
            }
            hits.add(id to RectF(126f + slotW * i, bar.top, 126f + slotW * (i + 1), bar.bottom))
        }
        stroke.color = Color.WHITE; stroke.strokeWidth = 5.5f
        c.drawLine(866f, 174f, 884f, 192f, stroke); c.drawLine(884f, 192f, 916f, 152f, stroke)
        hits.add("TRF_APPLY" to RectF(826f, bar.top, bar.right, bar.bottom))

        if (transformShowNudge) {
            val ncx = 540f; val ncy = unitH - 420f
            ink.color = 0xdd2c2c2e.toInt(); c.drawRoundRect(RectF(ncx - 160f, ncy - 120f, ncx + 160f, ncy + 120f), 20f, 20f, ink)
            text.color = Color.WHITE; text.textSize = 40f; text.textAlign = Paint.Align.CENTER
            c.drawText("↑", ncx, ncy - 52f, text); hits.add("NUDGE_U" to RectF(ncx - 50f, ncy - 120f, ncx + 50f, ncy - 20f))
            c.drawText("↓", ncx, ncy + 88f, text); hits.add("NUDGE_D" to RectF(ncx - 50f, ncy + 20f, ncx + 50f, ncy + 120f))
            c.drawText("←", ncx - 98f, ncy + 16f, text); hits.add("NUDGE_L" to RectF(ncx - 160f, ncy - 40f, ncx - 40f, ncy + 40f))
            c.drawText("→", ncx + 98f, ncy + 16f, text); hits.add("NUDGE_R" to RectF(ncx + 40f, ncy - 40f, ncx + 160f, ncy + 40f))
        }

        val hint = RectF(114f, unitH - 282f, 966f, unitH - 70f)
        ink.color = 0xdde5e5e5.toInt(); c.drawRoundRect(hint, 10f, 10f, ink)
        text.color = 0xff3a3a3a.toInt(); text.textSize = 33f; text.textAlign = Paint.Align.CENTER
        c.drawText("Tap-drag with one finger to move", hint.centerX(), hint.top + 54f, text)
        c.drawText("Pivot with two fingers to rotate and", hint.centerX(), hint.top + 102f, text)
        c.drawText("pinch to scale", hint.centerX(), hint.top + 144f, text)
        c.drawText("Double-tap with one finger to reset", hint.centerX(), hint.top + 190f, text)
    }

    private fun drawSelectionBar(c: Canvas) {
        val bar = RectF(100f, 138f, 980f, 250f); ink.color = barDark; c.drawRect(bar, ink)
        val items = listOf("BAR_CLOSE" to "×", "SEL_RECT" to "Rect", "SEL_LASSO" to "Lasso", "SEL_WAND" to "Wand", "SEL_INVERT" to "Inv", "SEL_CLEAR" to "Clear")
        val slotW = bar.width() / items.size; text.textSize = 27f; text.textAlign = Paint.Align.CENTER
        for ((i, it) in items.withIndex()) {
            val active = (it.first == "SEL_RECT" && selectionMode == 0) || (it.first == "SEL_LASSO" && selectionMode == 1) || (it.first == "SEL_WAND" && selectionMode == 2)
            text.color = if (active) blue else Color.WHITE
            val r = RectF(bar.left + i * slotW, bar.top, bar.left + (i + 1) * slotW, bar.bottom)
            c.drawText(it.second, r.centerX(), r.centerY() + 10f, text); hits.add(it.first to r)
        }
    }

    private fun drawSingleSliderBar(c: Canvas, label: String, valStr: String, frac: Float) {
        val bar = RectF(126f, 138f, 954f, 326f); ink.color = barDark; c.drawRect(bar, ink)
        text.textAlign = Paint.Align.LEFT; text.textSize = 30f; text.color = Color.WHITE; c.drawText(label, bar.left + 44f, bar.top + 60f, text)
        text.textAlign = Paint.Align.RIGHT; c.drawText(valStr, bar.right - 96f, bar.top + 60f, text)
        stroke.color = Color.WHITE; stroke.strokeWidth = 4f
        c.drawLine(bar.right - 66f, bar.top + 36f, bar.right - 34f, bar.top + 68f, stroke)
        c.drawLine(bar.right - 34f, bar.top + 36f, bar.right - 66f, bar.top + 68f, stroke)
        hits.add("BAR_CLOSE" to RectF(bar.right - 92f, bar.top, bar.right, bar.top + 96f))
        val tL = bar.left + 48f; val tR = bar.right - 48f; val tY = bar.top + 132f
        sliderTrack.set(tL - 20f, tY - 40f, tR + 20f, tY + 40f)
        val thumbX = tL + (tR - tL) * frac.coerceIn(0f, 1f)
        stroke.color = 0xffaaaaaa.toInt(); stroke.strokeWidth = 5f; c.drawLine(thumbX, tY, tR, tY, stroke)
        stroke.color = blue; c.drawLine(tL, tY, thumbX, tY, stroke)
        ink.color = Color.WHITE; c.drawCircle(thumbX, tY, 24f, ink)
    }

    private fun drawDrawStylesBar(c: Canvas) {
        val bar = RectF(90f, 138f, 990f, 250f); ink.color = barDark; c.drawRect(bar, ink)
        val names = listOf("Free", "Line", "Rect", "Oval", "Circ", "Tri", "Hex", "Star")
        val sw = bar.width() / names.size; text.textSize = 24f; text.textAlign = Paint.Align.CENTER
        for ((i, n) in names.withIndex()) {
            val r = RectF(bar.left + i * sw, bar.top, bar.left + (i + 1) * sw, bar.bottom)
            text.color = if (drawStyle == i) blue else Color.WHITE; c.drawText(n, r.centerX(), r.centerY() + 9f, text); hits.add("STYLE_$i" to r)
        }
    }

    private fun drawGuidesBar(c: Canvas) {
        val bar = RectF(90f, 138f, 990f, 250f); ink.color = barDark; c.drawRect(bar, ink)
        val names = listOf("Off", "Ruler", "Oval", "3rds", "Ctr", "Gold", "Diag", "Safe")
        val sw = bar.width() / names.size; text.textSize = 24f; text.textAlign = Paint.Align.CENTER
        for ((i, n) in names.withIndex()) {
            val r = RectF(bar.left + i * sw, bar.top, bar.left + (i + 1) * sw, bar.bottom)
            text.color = if (guideMode == i) blue else Color.WHITE; c.drawText(n, r.centerX(), r.centerY() + 9f, text); hits.add("GUIDE_$i" to r)
        }
    }

    private fun drawPerspectiveBar(c: Canvas) {
        val bar = RectF(190f, 138f, 890f, 250f); ink.color = barDark; c.drawRect(bar, ink)
        val names = listOf("Off", "1-Point", "2-Point", "3-Point")
        val sw = bar.width() / names.size; text.textSize = 28f; text.textAlign = Paint.Align.CENTER
        for ((i, n) in names.withIndex()) {
            val r = RectF(bar.left + i * sw, bar.top, bar.left + (i + 1) * sw, bar.bottom)
            text.color = if (perspectiveMode == i) blue else Color.WHITE; c.drawText(n, r.centerX(), r.centerY() + 10f, text); hits.add("PERSP_$i" to r)
        }
    }

    private fun drawQuickPuck(c: Canvas, unitH: Float) {
        val cx = 540f; val cy = unitH * 0.48f; val r = 104f
        ink.color = 0xbbefefef.toInt(); c.drawRoundRect(RectF(cx - 122f, cy - 234f, cx + 122f, cy + 234f), 122f, 122f, ink)
        stroke.color = Color.WHITE; stroke.strokeWidth = 4f; c.drawCircle(cx, cy - 110f, r, stroke)
        text.color = 0xff333333.toInt(); text.textSize = 46f; text.textAlign = Paint.Align.CENTER
        val brush = host.brushAndColorModal.selectedBrush()
        c.drawText(String.format(java.util.Locale.ROOT, "%.1f", brush.size), cx, cy - 140f, text)
        host.brushAndColorModal.drawRealisticBrushIcon(c, RectF(cx - 46f, cy - 120f, cx + 46f, cy - 24f), brush.iconStyle, 1f)
        hits.add("PUCK_SIZE" to RectF(cx - r, cy - 214f, cx + r, cy - 6f))
        ink.color = host.brushAndColorModal.colorState.currentColor; c.drawCircle(cx, cy + 110f, r - 6f, ink)
        stroke.color = Color.WHITE; stroke.strokeWidth = 6f; c.drawCircle(cx, cy + 110f, r - 4f, stroke)
        hits.add("PUCK_COLOR" to RectF(cx - r, cy + 6f, cx + r, cy + 214f))

        ink.color = 0xaa303030.toInt(); c.drawCircle(972f, 170f, 54f, ink)
        SketchIcons.drawTopIcon8Viewfinder(c, 972f, 170f, 92f, Color.WHITE)
        hits.add("PUCK_EXIT" to RectF(918f, 116f, 1026f, 224f))
        ink.color = 0xaa303030.toInt(); c.drawCircle(108f, 170f, 54f, ink)
        SketchIcons.drawTopIcon7Layers(c, 108f, 170f, 92f, Color.WHITE, 0xaa303030.toInt())
        hits.add("PUCK_LAYERS" to RectF(54f, 116f, 162f, 224f))

        fun darkBtn(x: Float, y: Float, rad: Float, id: String, drawIcon: () -> Unit) {
            ink.color = 0xbb333333.toInt(); c.drawCircle(x, y, rad, ink); drawIcon()
            hits.add(id to RectF(x - rad, y - rad, x + rad, y + rad))
        }
        val by = unitH - 128f
        darkBtn(106f, by, 54f, "PUCK_UNDO") { SketchIcons.drawTopIconUndoRedo(c, 106f, by, 96f, false, doc.canUndo(), Color.WHITE) }
        darkBtn(974f, by, 54f, "PUCK_REDO") { SketchIcons.drawTopIconUndoRedo(c, 974f, by, 96f, true, doc.canRedo(), Color.WHITE) }
        darkBtn(540f, by, 54f, "PUCK_EXIT") {
            stroke.color = blue; stroke.strokeWidth = 5f
            c.drawLine(522f, by - 18f, 558f, by + 18f, stroke); c.drawLine(558f, by - 18f, 522f, by + 18f, stroke)
        }
        darkBtn(300f, by - 22f, 68f, "PUCK_FIT") { stroke.color = Color.WHITE; stroke.strokeWidth = 4f; c.drawArc(RectF(272f, by - 50f, 328f, by + 6f), 0f, 280f, false, stroke) }
        darkBtn(780f, by - 22f, 68f, "PUCK_SYM") {
            stroke.color = if (symMode != SymMode.OFF) blue else Color.WHITE; stroke.strokeWidth = 4f
            c.drawLine(780f, by - 48f, 780f, by + 4f, stroke)
            c.drawRect(752f, by - 36f, 770f, by - 8f, stroke); c.drawRect(790f, by - 36f, 808f, by - 8f, stroke)
        }
        darkBtn(540f, by - 210f, 68f, "PUCK_PICK") { SketchIcons.drawTopIcon6ColorWheel(c, 540f, by - 210f, 118f) }
        darkBtn(360f, by - 170f, 62f, "PUCK_ERASE") { ink.color = Color.WHITE; c.drawCircle(360f, by - 170f, 26f, ink) }
        darkBtn(720f, by - 170f, 62f, "PUCK_SWAP") {
            stroke.color = Color.WHITE; stroke.strokeWidth = 4f
            c.drawArc(RectF(696f, by - 194f, 744f, by - 146f), 20f, 140f, false, stroke)
            c.drawArc(RectF(696f, by - 194f, 744f, by - 146f), 200f, 140f, false, stroke)
        }
    }

    private fun drawToolTileIcon(c: Canvas, id: String, cx: Float, cy: Float, col: Int) {
        stroke.color = col; stroke.strokeWidth = 3.4f; ink.color = col
        when (id) {
            "TOOL_SEL" -> { stroke.pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f); c.drawRect(cx - 28f, cy - 22f, cx + 24f, cy + 20f, stroke); stroke.pathEffect = null }
            "TOOL_TRF" -> { c.drawLine(cx - 28f, cy, cx + 28f, cy, stroke); c.drawLine(cx, cy - 28f, cx, cy + 28f, stroke) }
            "TOOL_FILL" -> { c.drawRect(cx - 18f, cy - 12f, cx + 18f, cy + 24f, stroke); c.drawArc(RectF(cx - 18f, cy - 22f, cx + 18f, cy - 2f), 180f, 180f, false, stroke) }
            "TOOL_GUIDE" -> { c.save(); c.rotate(-42f, cx, cy); c.drawRect(cx - 32f, cy - 11f, cx + 32f, cy + 11f, stroke); c.restore() }
            "TOOL_SYM" -> { stroke.pathEffect = DashPathEffect(floatArrayOf(5f, 4f), 0f); c.drawLine(cx, cy - 26f, cx, cy + 26f, stroke); stroke.pathEffect = null; c.drawLine(cx - 22f, cy - 18f, cx - 10f, cy, stroke); c.drawLine(cx + 22f, cy - 18f, cx + 10f, cy, stroke) }
            "TOOL_STYLE" -> { c.drawRect(cx - 24f, cy - 6f, cx + 6f, cy + 24f, stroke); c.drawCircle(cx + 12f, cy - 12f, 16f, stroke) }
            "TOOL_STEADY" -> c.drawPath(Path().apply { moveTo(cx - 28f, cy + 14f); quadTo(cx - 4f, cy + 28f, cx + 20f, cy - 16f) }, stroke)
            "TOOL_PRED" -> c.drawPath(Path().apply { moveTo(cx - 28f, cy + 20f); cubicTo(cx - 6f, cy + 20f, cx + 4f, cy - 22f, cx + 28f, cy - 22f) }, stroke)
            "TOOL_IMPORT" -> SketchIcons.drawPictureSaveIcon(c, cx, cy, 58f, false, col, Color.WHITE)
            "TOOL_PERSP" -> { c.drawPath(Path().apply { moveTo(cx - 28f, cy + 16f); lineTo(cx, cy - 22f); lineTo(cx + 28f, cy + 16f); close() }, stroke); c.drawLine(cx, cy - 22f, cx, cy + 22f, stroke) }
            "TOOL_TEXT" -> { text.textSize = 54f; text.color = col; text.textAlign = Paint.Align.CENTER; c.drawText("T", cx, cy + 20f, text) }
            "TOOL_TIMELAPSE" -> { c.drawRoundRect(RectF(cx - 30f, cy - 18f, cx + 10f, cy + 18f), 6f, 6f, ink); c.drawPath(Path().apply { moveTo(cx + 12f, cy); lineTo(cx + 30f, cy - 14f); lineTo(cx + 30f, cy + 14f); close() }, stroke) }
            "TOOL_AUTOHIDE" -> { SketchIcons.drawTopIcon8Viewfinder(c, cx, cy, 108f, col); c.drawCircle(cx - 12f, cy - 14f, 11f, stroke) }
            "TOOL_FX" -> {
                val p = Path()
                for (k in 0 until 8) {
                    val rad = if (k % 2 == 0) 28f else 11f
                    val a = k * 0.7853982f - 1.5707963f
                    val px = cx + cos(a) * rad; val py = cy + sin(a) * rad
                    if (k == 0) p.moveTo(px, py) else p.lineTo(px, py)
                }
                p.close(); c.drawPath(p, ink)
            }
        }
    }

    fun onTouch(e: MotionEvent, sx: Float, toCanvas: (Float, Float) -> PointF): Boolean {
        val ux = e.x / sx; val uy = e.y / sx
        if (draggingPuckSize) {
            if (e.actionMasked == MotionEvent.ACTION_MOVE) {
                host.brushAndColorModal.selectedBrush().size = (puckStartSize + (puckDownY - uy) * 0.45f).coerceIn(1f, 300f)
                host.invalidate(); return true
            }
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { draggingPuckSize = false; return true }
        }
        if (draggingFillSlider) {
            if (e.actionMasked == MotionEvent.ACTION_MOVE) { updateActiveSlider(ux); return true }
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) { draggingFillSlider = false; return true }
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val hit = hits.lastOrNull { it.second.contains(ux, uy) }
            if (hit != null) {
                if (hit.first == "PUCK_SIZE") { draggingPuckSize = true; puckDownY = uy; puckStartSize = host.brushAndColorModal.selectedBrush().size; return true }
                handleBarTap(hit.first); return true
            }
            if (activeBar in listOf(ActiveToolBar.FILL, ActiveToolBar.STEADY, ActiveToolBar.PREDICTIVE) && sliderTrack.contains(ux, uy)) {
                draggingFillSlider = true; updateActiveSlider(ux); return true
            }
            if (activeBar == ActiveToolBar.TOOLS_GRID) { activeBar = ActiveToolBar.NONE; host.invalidate(); return true }
        }
        if (activeBar == ActiveToolBar.GUIDES && guideMode in 1..2 && uy > 250f) {
            val cp = toCanvas(e.x, e.y)
            val cx = doc.width * guideX; val cy = doc.height * guideY
            val rad = Math.toRadians(guideAngleDeg.toDouble())
            val rx = cx + cos(rad).toFloat() * 180f; val ry = cy + sin(rad).toFloat() * 180f
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                if (hypot(cp.x - rx, cp.y - ry) < 88f) { draggingGuideHandle = 2; return true }
                if (hypot(cp.x - cx, cp.y - cy) < 88f) { draggingGuideHandle = 1; return true }
            } else if (draggingGuideHandle != 0 && e.actionMasked == MotionEvent.ACTION_MOVE) {
                if (draggingGuideHandle == 1) { guideX = (cp.x / doc.width).coerceIn(0.05f, 0.95f); guideY = (cp.y / doc.height).coerceIn(0.05f, 0.95f) }
                else guideAngleDeg = Math.toDegrees(atan2((cp.y - cy).toDouble(), (cp.x - cx).toDouble())).toFloat()
                host.invalidate(); return true
            } else if (draggingGuideHandle != 0 && (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL)) { draggingGuideHandle = 0; return true }
        }
        if (activeBar == ActiveToolBar.PERSPECTIVE && perspectiveMode != 0 && uy > 250f) {
            val cp = toCanvas(e.x, e.y); val w = doc.width.toFloat(); val h = doc.height.toFloat()
            val hy = h * perspHorizonY
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                val p0x = if (perspectiveMode == 1) w * 0.5f else w * perspVp1X
                if (hypot(cp.x - p0x, cp.y - hy) < 92f) { draggingPerspHandle = 0; return true }
                if (perspectiveMode >= 2 && hypot(cp.x - w * perspVp2X, cp.y - hy) < 92f) { draggingPerspHandle = 1; return true }
                if (perspectiveMode == 3 && hypot(cp.x - w * 0.5f, cp.y - h * perspVp3Y) < 92f) { draggingPerspHandle = 2; return true }
            } else if (draggingPerspHandle >= 0 && e.actionMasked == MotionEvent.ACTION_MOVE) {
                when (draggingPerspHandle) {
                    0 -> { perspHorizonY = (cp.y / h).coerceIn(0.05f, 0.95f); if (perspectiveMode >= 2) perspVp1X = (cp.x / w).coerceIn(0.02f, 0.98f) }
                    1 -> { perspHorizonY = (cp.y / h).coerceIn(0.05f, 0.95f); perspVp2X = (cp.x / w).coerceIn(0.02f, 0.98f) }
                    2 -> perspVp3Y = (cp.y / h).coerceIn(0.02f, 0.98f)
                }
                host.invalidate(); return true
            } else if (draggingPerspHandle >= 0 && (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL)) { draggingPerspHandle = -1; return true }
        }
        if (activeBar == ActiveToolBar.SYMMETRY && symMode != SymMode.OFF && uy > 252f) {
            val cp = toCanvas(e.x, e.y)
            val cx = doc.width * symCenterX; val cy = doc.height * symCenterY
            if (e.actionMasked == MotionEvent.ACTION_DOWN) {
                val rad = Math.toRadians(symAngleDeg.toDouble())
                val rx = cx - sin(rad).toFloat() * 190f; val ry = cy - cos(rad).toFloat() * 190f
                if (symMode == SymMode.FREE_ANGLE && hypot(cp.x - rx, cp.y - ry) < 88f) { draggingSymHandle = 2; return true }
                if (hypot(cp.x - cx, cp.y - cy) < 88f) { draggingSymHandle = 1; return true }
            } else if (draggingSymHandle != 0 && e.actionMasked == MotionEvent.ACTION_MOVE) {
                if (draggingSymHandle == 1) { symCenterX = (cp.x / doc.width).coerceIn(0.05f, 0.95f); symCenterY = (cp.y / doc.height).coerceIn(0.05f, 0.95f) }
                else if (draggingSymHandle == 2) symAngleDeg = Math.toDegrees(atan2((cx - cp.x).toDouble(), (cy - cp.y).toDouble())).toFloat()
                host.invalidate(); return true
            } else if (draggingSymHandle != 0 && (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL)) { draggingSymHandle = 0; return true }
        }
        if (transforming && uy > 232f) return handleTransformTouch(e, toCanvas)
        if (activeBar == ActiveToolBar.FILL && uy > 408f) {
            val cp = toCanvas(e.x, e.y)
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { if (fillMode == 0) performFill(cp) else { fillGradStart = cp; fillGradEnd = cp }; return true }
                MotionEvent.ACTION_MOVE -> { if (fillMode != 0) { fillGradEnd = cp; host.invalidate() }; return true }
                MotionEvent.ACTION_UP -> { if (fillMode != 0 && fillGradStart != null) { performGradient(fillGradStart!!, cp); fillGradStart = null; fillGradEnd = null }; return true }
            }
            return true
        }
        if (activeBar == ActiveToolBar.SELECTION && uy > 250f) return handleSelectionTouch(e, toCanvas)
        return false
    }

    private fun handleTransformTouch(e: MotionEvent, toCanvas: (Float, Float) -> PointF): Boolean {
        if (e.pointerCount >= 2 && !transformDistort) {
            val p0 = toCanvas(e.getX(0), e.getY(0)); val p1 = toCanvas(e.getX(1), e.getY(1))
            val dist = hypot(p1.x - p0.x, p1.y - p0.y).coerceAtLeast(10f)
            val ang = Math.toDegrees(atan2((p1.y - p0.y).toDouble(), (p1.x - p0.x).toDouble())).toFloat()
            val mx = (p0.x + p1.x) * 0.5f; val my = (p0.y + p1.y) * 0.5f
            if (!trTwoFinger || e.actionMasked == MotionEvent.ACTION_POINTER_DOWN) {
                trTwoFinger = true; trPrevDist = dist; trPrevAngle = ang; trPrevMidX = mx; trPrevMidY = my
            } else if (e.actionMasked == MotionEvent.ACTION_MOVE) {
                var dA = ang - trPrevAngle; if (dA > 180f) dA -= 360f; if (dA < -180f) dA += 360f
                transformMatrix.postTranslate(mx - trPrevMidX, my - trPrevMidY)
                transformMatrix.postScale(dist / trPrevDist, dist / trPrevDist, mx, my)
                transformMatrix.postRotate(dA, mx, my)
                trPrevDist = dist; trPrevAngle = ang; trPrevMidX = mx; trPrevMidY = my
                updateTransformPreview(); host.invalidate()
            }
            return true
        }
        val cp = toCanvas(e.x, e.y)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                val now = System.currentTimeMillis()
                if (now - trLastTapMs < 280L) {
                    transformMatrix.reset()
                    val w = doc.width.toFloat(); val h = doc.height.toFloat()
                    floatArrayOf(0f, 0f, w, 0f, w, h, 0f, h).copyInto(distortCorners)
                    updateTransformPreview(); host.invalidate()
                }
                trLastTapMs = now; trTwoFinger = false; trPrevMidX = cp.x; trPrevMidY = cp.y
                draggingCornerIdx = -1
                if (transformDistort) for (i in 0..3) if (hypot(cp.x - distortCorners[i * 2], cp.y - distortCorners[i * 2 + 1]) < 95f) { draggingCornerIdx = i; break }
            }
            MotionEvent.ACTION_MOVE -> {
                if (trTwoFinger) return true
                if (transformDistort && draggingCornerIdx >= 0) { distortCorners[draggingCornerIdx * 2] = cp.x; distortCorners[draggingCornerIdx * 2 + 1] = cp.y }
                else if (!transformDistort) { transformMatrix.postTranslate(cp.x - trPrevMidX, cp.y - trPrevMidY); trPrevMidX = cp.x; trPrevMidY = cp.y }
                updateTransformPreview(); host.invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> { trTwoFinger = false; draggingCornerIdx = -1 }
        }
        return true
    }

    private fun handleSelectionTouch(e: MotionEvent, toCanvas: (Float, Float) -> PointF): Boolean {
        val cp = toCanvas(e.x, e.y)
        if (selectionMode == 2) {
            if (e.actionMasked == MotionEvent.ACTION_DOWN) performMagicWand(cp)
            return true
        }
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { selectionDragStart = cp; if (selectionMode == 1) selectionLassoPath = Path().apply { moveTo(cp.x, cp.y) } }
            MotionEvent.ACTION_MOVE -> {
                val st = selectionDragStart ?: return true
                if (selectionMode == 0) selectionBounds = RectF(min(st.x, cp.x), min(st.y, cp.y), max(st.x, cp.x), max(st.y, cp.y))
                else selectionLassoPath?.lineTo(cp.x, cp.y)
                host.invalidate()
            }
            MotionEvent.ACTION_UP -> {
                val w = doc.width; val h = doc.height
                val mask = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); val mcv = Canvas(mask); val mp = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
                if (selectionMode == 0) selectionBounds?.let { mcv.drawRect(it, mp) }
                else selectionLassoPath?.let { it.close(); mcv.drawPath(it, mp); val rb = RectF(); it.computeBounds(rb, true); selectionBounds = rb }
                selectionBitmap?.recycle(); selectionBitmap = mask; selectionLassoPath = null; selectionDragStart = null
                host.showBanner("Selection active"); host.invalidate()
            }
        }
        return true
    }

    private fun updateActiveSlider(ux: Float) {
        val f = ((ux - (sliderTrack.left + 20f)) / (sliderTrack.width() - 40f)).coerceIn(0f, 1f)
        when (activeBar) {
            ActiveToolBar.FILL -> fillTolerance = (1 + (f * 254f).roundToInt()).coerceIn(1, 255)
            ActiveToolBar.STEADY -> steadyAmount = (f * 0.92f).coerceIn(0f, 0.92f)
            ActiveToolBar.PREDICTIVE -> predictiveLevel = (f * 5f).roundToInt().coerceIn(0, 5)
            else -> {}
        }
        host.invalidate()
    }

    private fun handleBarTap(id: String) {
        when (id) {
            "BAR_CLOSE" -> { activeBar = ActiveToolBar.NONE; fillGradStart = null; fillGradEnd = null }
            "TOOL_SEL" -> activeBar = ActiveToolBar.SELECTION
            "TOOL_TRF" -> enterTransformMode()
            "TOOL_FILL" -> activeBar = ActiveToolBar.FILL
            "TOOL_GUIDE" -> activeBar = ActiveToolBar.GUIDES
            "TOOL_SYM" -> { activeBar = ActiveToolBar.SYMMETRY; if (symMode == SymMode.OFF) symMode = SymMode.VERTICAL }
            "TOOL_STYLE" -> activeBar = ActiveToolBar.DRAW_STYLES
            "TOOL_STEADY" -> activeBar = ActiveToolBar.STEADY
            "TOOL_PRED" -> activeBar = ActiveToolBar.PREDICTIVE
            "TOOL_IMPORT" -> { activeBar = ActiveToolBar.NONE; (ctx as? MainActivity)?.importLayer() }
            "TOOL_PERSP" -> activeBar = ActiveToolBar.PERSPECTIVE
            "TOOL_TEXT" -> { activeBar = ActiveToolBar.NONE; drawStyle = 8; host.showBanner("Tap canvas to place text") }
            "TOOL_TIMELAPSE" -> { activeBar = ActiveToolBar.NONE; showTimelapseMenu() }
            "TOOL_AUTOHIDE" -> { autoHide = !autoHide; activeBar = ActiveToolBar.NONE; host.showBanner("Auto Hide " + if (autoHide) "ON" else "OFF") }
            "TOOL_FX" -> { activeBar = ActiveToolBar.NONE; host.fx.openMenu() }
            "FILL_MODE_0" -> fillMode = 0; "FILL_MODE_1" -> fillMode = 1; "FILL_MODE_2" -> fillMode = 2
            "FILL_SAMPLE_ALL" -> fillSampleAll = !fillSampleAll
            "FILL_CONTIGUOUS" -> fillContiguous = !fillContiguous
            "SYM_CYCLE_RADIAL" -> { symRadialCount = when (symRadialCount) { 4 -> 6; 6 -> 8; 8 -> 12; else -> 4 }; symMode = SymMode.RADIAL }
            "TRF_APPLY" -> applyTransform()
            "TRF_DISTORT" -> transformDistort = !transformDistort
            "TRF_NUDGE" -> transformShowNudge = !transformShowNudge
            "TRF_FLIPH" -> { transformMatrix.postScale(-1f, 1f, doc.width * 0.5f, doc.height * 0.5f); updateTransformPreview() }
            "TRF_FLIPV" -> { transformMatrix.postScale(1f, -1f, doc.width * 0.5f, doc.height * 0.5f); updateTransformPreview() }
            "TRF_ROT90" -> { transformMatrix.postRotate(90f, doc.width * 0.5f, doc.height * 0.5f); updateTransformPreview() }
            "TRF_FIT" -> { transformMatrix.reset(); updateTransformPreview() }
            "NUDGE_U" -> { transformMatrix.postTranslate(0f, -8f); updateTransformPreview() }
            "NUDGE_D" -> { transformMatrix.postTranslate(0f, 8f); updateTransformPreview() }
            "NUDGE_L" -> { transformMatrix.postTranslate(-8f, 0f); updateTransformPreview() }
            "NUDGE_R" -> { transformMatrix.postTranslate(8f, 0f); updateTransformPreview() }
            "SEL_RECT" -> selectionMode = 0; "SEL_LASSO" -> selectionMode = 1; "SEL_WAND" -> selectionMode = 2
            "SEL_CLEAR" -> { clearSelection(); host.showBanner("Selection cleared") }
            "SEL_INVERT" -> selectionBitmap?.let { sel ->
                val px = IntArray(sel.width * sel.height); sel.getPixels(px, 0, sel.width, 0, 0, sel.width, sel.height)
                for (i in px.indices) px[i] = if ((px[i] ushr 24) > 16) 0 else Color.WHITE
                sel.setPixels(px, 0, sel.width, 0, 0, sel.width, sel.height)
                selectionBounds = RectF(0f, 0f, doc.width.toFloat(), doc.height.toFloat())
            }
            "PUCK_EXIT" -> quickPuckMode = false
            "PUCK_COLOR" -> host.popupState = TopPopupState.COLOR_MENU
            "PUCK_LAYERS" -> { quickPuckMode = false; host.studio.open = true }
            "PUCK_UNDO" -> if (doc.undo()) { host.studio.invalidateThumbs(); host.markSessionDirty() }
            "PUCK_REDO" -> if (doc.redo()) { host.studio.invalidateThumbs(); host.markSessionDirty() }
            "PUCK_FIT" -> host.resetCanvasTransform()
            "PUCK_SYM" -> { symMode = if (symMode == SymMode.OFF) SymMode.VERTICAL else SymMode.OFF; host.showBanner("Symmetry: ${symMode.name}") }
            "PUCK_PICK" -> host.activateOnCanvasEyedropper()
            "PUCK_ERASE" -> host.brushAndColorModal.colorState.isColorlessEraser = !host.brushAndColorModal.colorState.isColorlessEraser
            "PUCK_SWAP" -> host.brushAndColorModal.colorState.setFromColorInt(host.brushAndColorModal.colorState.previousColor, true)
            else -> when {
                id.startsWith("SYM_MODE_") -> { val m = SymMode.valueOf(id.removePrefix("SYM_MODE_")); symMode = if (symMode == m) SymMode.OFF else m }
                id.startsWith("STYLE_") -> { drawStyle = id.removePrefix("STYLE_").toInt(); activeBar = ActiveToolBar.NONE; host.showBanner("Draw Style updated") }
                id.startsWith("GUIDE_") -> guideMode = id.removePrefix("GUIDE_").toInt()
                id.startsWith("PERSP_") -> perspectiveMode = id.removePrefix("PERSP_").toInt()
            }
        }
        host.invalidate()
    }
}
