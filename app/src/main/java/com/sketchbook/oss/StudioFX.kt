package com.sketchbook.oss

import android.graphics.*
import android.view.MotionEvent
import kotlin.math.*

internal enum class FxMode(
    val title: String,
    val isBrush: Boolean = false,
    val sliderLabel: String = "Amount",
    val minVal: Float = 0f,
    val maxVal: Float = 100f,
    val defVal: Float = 50f
) {
    NONE(""),
    LIQUIFY_PUSH("Push", true, "Strength", 10f, 100f, 55f),
    LIQUIFY_PINCH("Pinch", true, "Strength", 10f, 100f, 45f),
    LIQUIFY_BLOAT("Bloat", true, "Strength", 10f, 100f, 45f),
    LIQUIFY_TWIRL_CW("Twirl CW", true, "Strength", 10f, 100f, 50f),
    LIQUIFY_TWIRL_CCW("Twirl CCW", true, "Strength", 10f, 100f, 50f),
    LIQUIFY_RESTORE("Restore", true, "Strength", 10f, 100f, 65f),
    BLUR("Gaussian Blur", false, "Radius", 1f, 32f, 6f),
    SHARPEN("Sharpen", false, "Amount", 5f, 100f, 45f),
    HSL_HUE("Hue Shift", false, "Degrees", -180f, 180f, 0f),
    HSL_SAT("Saturation", false, "Amount", -100f, 100f, 25f),
    LEVELS_CONTRAST("Contrast", false, "Amount", -80f, 120f, 30f),
    EXPOSURE("Exposure", false, "EV", -100f, 100f, 20f),
    VIGNETTE("Vignette", false, "Strength", 5f, 100f, 55f),
    CHROMA("RGB Split", false, "Offset", 1f, 24f, 6f),
    HALFTONE("Halftone Dots", false, "Dot Size", 4f, 24f, 10f),
    PIXELATE("Pixel Art", false, "Block Size", 3f, 36f, 10f),
    POSTERIZE("Posterize", false, "Levels", 2f, 12f, 4f),
    SOBEL_INK("Ink Edges", false, "Threshold", 10f, 100f, 35f),
    EMBOSS("Emboss 3D", false, "Depth", 10f, 100f, 55f),
    KALEIDOSCOPE("Kaleidoscope", false, "Sectors", 4f, 12f, 6f),
    KUWAHARA("Oil Paint", false, "Brush", 1f, 4f, 2f),
    DUOTONE("Gradient Map", false, "Mix", 10f, 100f, 100f),
    SCANLINES("CRT Scanlines", false, "Strength", 10f, 100f, 45f),
    FILM_GRAIN("Film Grain", false, "Amount", 5f, 100f, 30f),
    LINEART_ALPHA("Paper → Alpha", false, "Cutoff", 20f, 100f, 80f)
}

internal class StudioFX(private val host: SketchWorkspaceView) {
    private val doc get() = host.project
    private val blue = 0xff1a8cff.toInt()
    private val barDark = 0xd92a2a2d.toInt()
    private val cardDark = 0xff3a3a3e.toInt()
    private val ink = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG)

    var mirrorView: Boolean = false
    var valueCheckGrayscale: Boolean = false
    var showRefCard: Boolean = false
    var refPalette: IntArray = IntArray(0)
    var showPaletteStrip: Boolean = false

    var menuOpen: Boolean = false
    var activeMode: FxMode = FxMode.NONE
    var paramVal: Float = 50f
    var brushRadius: Float = 110f
    var lastAppliedMode: FxMode = FxMode.NONE
    var lastAppliedVal: Float = 50f

    private var fxBackup: Bitmap? = null
    private var fxPrevPx: IntArray? = null
    private var fxCurPx: IntArray? = null
    private var fxW = 0
    private var fxH = 0
    private var liqLastPt: PointF? = null
    private var liqCursor: PointF? = null
    private var draggingSliderId: String? = null
    private val hits = ArrayList<Pair<String, RectF>>()
    private val slider1Rect = RectF()
    private val slider2Rect = RectF()

    private var refThumb: Bitmap? = null
    private var refThumbRev: Long = -1L
    private var refThumbTimeMs: Long = 0L

    val isActive get() = menuOpen || activeMode != FxMode.NONE

    private val grayPaint by lazy {
        Paint().apply { colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) }) }
    }

    fun openMenu() {
        host.studio.open = false; host.studio.modalOpen = false; host.popupState = TopPopupState.NONE
        host.tools.activeBar = ActiveToolBar.NONE
        menuOpen = !menuOpen
        host.invalidate()
    }

    fun closeAll(restore: Boolean = true) {
        if (restore && activeMode != FxMode.NONE) cancelFx()
        menuOpen = false
        host.invalidate()
    }

    fun resetForNewProject() {
        cancelFx(); menuOpen = false; refPalette = IntArray(0); showPaletteStrip = false
        refThumb?.recycle(); refThumb = null; refThumbRev = -1L
    }

    fun startFx(mode: FxMode) {
        val l = doc.active
        if (!l.shown || l.locked) { host.showBanner(if (l.locked) "Layer locked" else "Layer hidden"); return }
        host.stopAgents(); menuOpen = false
        val bmp = doc.ensureCanvasBitmap()
        fxW = bmp.width; fxH = bmp.height
        val count = fxW * fxH
        fxBackup?.let { if (!it.isRecycled) it.recycle() }
        fxBackup = bmp.copy(Bitmap.Config.ARGB_8888, true)
        fxPrevPx = IntArray(count).also { bmp.getPixels(it, 0, fxW, 0, 0, fxW, fxH) }
        fxCurPx = IntArray(count)
        activeMode = mode; paramVal = mode.defVal; liqLastPt = null; liqCursor = null
        if (!mode.isBrush) renderCurrentFilterPreview()
        host.invalidate()
    }

    fun applyFx() {
        if (activeMode == FxMode.NONE) return
        val backup = fxBackup
        val dst = doc.ensureCanvasBitmap()
        val finalImg = dst.copy(Bitmap.Config.ARGB_8888, true)
        val srcPaint = Paint(0).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
        if (backup != null && !backup.isRecycled) Canvas(dst).drawBitmap(backup, 0f, 0f, srcPaint)
        doc.pushUndoSnapshot()
        doc.history.touch(0f, 0f, doc.width.toFloat(), doc.height.toFloat())
        Canvas(dst).drawBitmap(finalImg, 0f, 0f, srcPaint)
        lastAppliedMode = activeMode; lastAppliedVal = paramVal
        val title = activeMode.title
        finalImg.recycle(); backup?.recycle()
        fxBackup = null; fxPrevPx = null; fxCurPx = null
        activeMode = FxMode.NONE; liqLastPt = null; liqCursor = null
        doc.isDirty = true; host.markSessionDirty(); host.studio.invalidateThumbs()
        host.showBanner("Applied $title")
    }

    fun cancelFx() {
        val backup = fxBackup
        if (backup != null && !backup.isRecycled) {
            val srcPaint = Paint(0).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
            Canvas(doc.ensureCanvasBitmap()).drawBitmap(backup, 0f, 0f, srcPaint)
            backup.recycle()
        }
        fxBackup = null; fxPrevPx = null; fxCurPx = null
        activeMode = FxMode.NONE; liqLastPt = null; liqCursor = null
        host.invalidate()
    }

    fun repeatLastFx() {
        if (lastAppliedMode == FxMode.NONE || lastAppliedMode.isBrush) { host.showBanner("No filter to repeat"); return }
        startFx(lastAppliedMode)
        paramVal = lastAppliedVal
        renderCurrentFilterPreview()
        applyFx()
    }

    fun extractCanvasPalette() {
        val sample = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888)
        Layers.compose(Canvas(sample), doc, host.now(), BrushShaderVM(), host.modEngine.resolveUiPalette().paperTint)
        val px = IntArray(128 * 128); sample.getPixels(px, 0, 128, 0, 0, 128, 128); sample.recycle()
        val bins = HashMap<Int, LongArray>()
        for (c in px) {
            if ((c ushr 24) < 32) continue
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            val key = ((r shr 5) shl 6) or ((g shr 5) shl 3) or (b shr 5)
            val acc = bins.getOrPut(key) { LongArray(4) }
            acc[0] += 1L; acc[1] += r.toLong(); acc[2] += g.toLong(); acc[3] += b.toLong()
        }
        val top = bins.values.sortedByDescending { it[0] }.take(12)
        val picked = ArrayList<Int>(6)
        for (a in top) {
            val col = Color.rgb((a[1] / a[0]).toInt(), (a[2] / a[0]).toInt(), (a[3] / a[0]).toInt())
            if (picked.none {
                abs(Color.red(it) - Color.red(col)) + abs(Color.green(it) - Color.green(col)) + abs(Color.blue(it) - Color.blue(col)) < 48
            }) {
                picked.add(col)
                if (picked.size == 6) break
            }
        }
        if (picked.isEmpty()) picked.add(Color.BLACK)
        refPalette = picked.toIntArray(); showPaletteStrip = true; menuOpen = false
        host.showBanner("Extracted ${picked.size} palette colors")
        host.invalidate()
    }

    private fun applyLiquifyDab(cx: Float, cy: Float, dx: Float, dy: Float) {
        val dst = doc.ensureCanvasBitmap(); val backup = fxBackup ?: return
        val rad = brushRadius.coerceIn(16f, 320f); val rInt = ceil(rad).toInt()
        val x0 = max(0, cx.toInt() - rInt); val y0 = max(0, cy.toInt() - rInt)
        val x1 = min(dst.width - 1, cx.toInt() + rInt); val y1 = min(dst.height - 1, cy.toInt() + rInt)
        val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
        if (bw <= 1 || bh <= 1) return
        val src = IntArray(bw * bh); val out = IntArray(bw * bh)
        dst.getPixels(src, 0, bw, x0, y0, bw, bh)
        val orig = if (activeMode == FxMode.LIQUIFY_RESTORE) IntArray(bw * bh).also { backup.getPixels(it, 0, bw, x0, y0, bw, bh) } else null
        val strength = (paramVal / 100f).coerceIn(0.05f, 1f); val invR = 1f / rad
        for (py in 0 until bh) {
            val ry = (y0 + py) - cy
            for (px in 0 until bw) {
                val rx = (x0 + px) - cx; val d = hypot(rx, ry); val idx = py * bw + px
                if (d >= rad) { out[idx] = src[idx]; continue }
                val u = 1f - d * invR; val falloff = u * u * (3f - 2f * u)
                if (orig != null) {
                    val k = falloff * strength
                    val a1 = src[idx] ushr 24; val r1 = (src[idx] shr 16) and 255; val g1 = (src[idx] shr 8) and 255; val b1 = src[idx] and 255
                    val a0 = orig[idx] ushr 24; val r0 = (orig[idx] shr 16) and 255; val g0 = (orig[idx] shr 8) and 255; val b0 = orig[idx] and 255
                    out[idx] = ((a1 + ((a0 - a1) * k).roundToInt()).coerceIn(0, 255) shl 24) or
                        ((r1 + ((r0 - r1) * k).roundToInt()).coerceIn(0, 255) shl 16) or
                        ((g1 + ((g0 - g1) * k).roundToInt()).coerceIn(0, 255) shl 8) or
                        (b1 + ((b0 - b1) * k).roundToInt()).coerceIn(0, 255)
                    continue
                }
                var sx = rx; var sy = ry
                when (activeMode) {
                    FxMode.LIQUIFY_PUSH -> { sx -= dx * falloff * strength * 0.85f; sy -= dy * falloff * strength * 0.85f }
                    FxMode.LIQUIFY_PINCH -> { val sc = 1f + falloff * strength * 0.35f; sx *= sc; sy *= sc }
                    FxMode.LIQUIFY_BLOAT -> { val sc = 1f - falloff * strength * 0.30f; sx *= sc; sy *= sc }
                    FxMode.LIQUIFY_TWIRL_CW, FxMode.LIQUIFY_TWIRL_CCW -> {
                        val sign = if (activeMode == FxMode.LIQUIFY_TWIRL_CW) 1f else -1f
                        val ang = sign * falloff * strength * 0.42f; val cs = cos(ang); val sn = sin(ang)
                        sx = rx * cs - ry * sn; sy = rx * sn + ry * cs
                    }
                    else -> {}
                }
                val lx = (sx + cx - x0).coerceIn(0f, (bw - 1).toFloat())
                val ly = (sy + cy - y0).coerceIn(0f, (bh - 1).toFloat())
                out[idx] = sampleBilinear(src, bw, bh, lx, ly)
            }
        }
        dst.setPixels(out, 0, bw, x0, y0, bw, bh)
    }

    private fun sampleBilinear(p: IntArray, w: Int, h: Int, x: Float, y: Float): Int {
        val x0 = x.toInt().coerceIn(0, w - 1); val y0 = y.toInt().coerceIn(0, h - 1)
        val x1 = min(w - 1, x0 + 1); val y1 = min(h - 1, y0 + 1)
        val fx = x - x0; val fy = y - y0; val ifx = 1f - fx; val ify = 1f - fy
        val c00 = p[y0 * w + x0]; val c10 = p[y0 * w + x1]; val c01 = p[y1 * w + x0]; val c11 = p[y1 * w + x1]
        fun ch(sh: Int): Int {
            val v0 = ((c00 ushr sh) and 255) * ifx + ((c10 ushr sh) and 255) * fx
            val v1 = ((c01 ushr sh) and 255) * ifx + ((c11 ushr sh) and 255) * fx
            return (v0 * ify + v1 * fy).roundToInt().coerceIn(0, 255) shl sh
        }
        return ch(24) or ch(16) or ch(8) or ch(0)
    }

    private fun renderCurrentFilterPreview() {
        val src = fxPrevPx ?: return; val out = fxCurPx ?: return
        val w = fxW; val h = fxH; val v = paramVal
        when (activeMode) {
            FxMode.BLUR -> boxBlur2Pass(src, out, w, h, max(1, (v * 0.5f).roundToInt()))
            FxMode.SHARPEN -> {
                val blurred = IntArray(w * h); boxBlur2Pass(src, blurred, w, h, 2)
                val amt = v / 25f
                for (i in src.indices) {
                    val a = src[i] ushr 24; if (a == 0) { out[i] = 0; continue }
                    val r = (((src[i] shr 16) and 255) + (((src[i] shr 16) and 255) - ((blurred[i] shr 16) and 255)) * amt).roundToInt().coerceIn(0, 255)
                    val g = (((src[i] shr 8) and 255) + (((src[i] shr 8) and 255) - ((blurred[i] shr 8) and 255)) * amt).roundToInt().coerceIn(0, 255)
                    val b = ((src[i] and 255) + ((src[i] and 255) - (blurred[i] and 255)) * amt).roundToInt().coerceIn(0, 255)
                    out[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            FxMode.HSL_HUE -> {
                val hsl = FloatArray(3)
                for (i in src.indices) {
                    val a = src[i] ushr 24; if (a == 0) { out[i] = 0; continue }
                    ColorStudioState.colorToHslOut(src[i], hsl)
                    out[i] = (a shl 24) or (ColorStudioState.hslToColor((hsl[0] + v + 360f) % 360f, hsl[1], hsl[2]) and 0xffffff)
                }
            }
            FxMode.HSL_SAT -> {
                val factor = (1f + v / 100f).coerceIn(0f, 2f)
                for (i in src.indices) {
                    val a = src[i] ushr 24; if (a == 0) { out[i] = 0; continue }
                    val r = (src[i] shr 16) and 255; val g = (src[i] shr 8) and 255; val b = src[i] and 255
                    val lum = 0.299f * r + 0.587f * g + 0.114f * b
                    out[i] = (a shl 24) or ((lum + (r - lum) * factor).roundToInt().coerceIn(0, 255) shl 16) or
                        ((lum + (g - lum) * factor).roundToInt().coerceIn(0, 255) shl 8) or (lum + (b - lum) * factor).roundToInt().coerceIn(0, 255)
                }
            }
            FxMode.LEVELS_CONTRAST -> {
                val k = ((100f + v) / 100f).coerceIn(0.2f, 2.5f)
                for (i in src.indices) {
                    val a = src[i] ushr 24; if (a == 0) { out[i] = 0; continue }
                    val r = ((((src[i] shr 16) and 255) - 128) * k + 128).roundToInt().coerceIn(0, 255)
                    val g = ((((src[i] shr 8) and 255) - 128) * k + 128).roundToInt().coerceIn(0, 255)
                    val b = (((src[i] and 255) - 128) * k + 128).roundToInt().coerceIn(0, 255)
                    out[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            FxMode.EXPOSURE -> {
                val mul = 2f.pow(v / 50f)
                for (i in src.indices) {
                    val a = src[i] ushr 24; if (a == 0) { out[i] = 0; continue }
                    out[i] = (a shl 24) or ((((src[i] shr 16) and 255) * mul).roundToInt().coerceIn(0, 255) shl 16) or
                        ((((src[i] shr 8) and 255) * mul).roundToInt().coerceIn(0, 255) shl 8) or ((src[i] and 255) * mul).roundToInt().coerceIn(0, 255)
                }
            }
            FxMode.VIGNETTE -> {
                val cx = w * 0.5f; val cy = h * 0.5f; val maxD = hypot(cx, cy).coerceAtLeast(1f); val str = v / 100f
                for (y in 0 until h) {
                    val dy = y - cy
                    for (x in 0 until w) {
                        val i = y * w + x; val a = src[i] ushr 24; if (a == 0) { out[i] = 0; continue }
                        val d = (hypot(x - cx, dy) / maxD).coerceIn(0f, 1f)
                        val k = (1f - str * d * d * 0.92f).coerceIn(0.05f, 1f)
                        out[i] = (a shl 24) or ((((src[i] shr 16) and 255) * k).roundToInt() shl 16) or
                            ((((src[i] shr 8) and 255) * k).roundToInt() shl 8) or ((src[i] and 255) * k).roundToInt()
                    }
                }
            }
            FxMode.CHROMA -> {
                val off = v.roundToInt().coerceIn(1, 32)
                for (y in 0 until h) {
                    val row = y * w
                    for (x in 0 until w) {
                        val i = row + x; val rl = src[row + (x - off).coerceIn(0, w - 1)]; val br = src[row + (x + off).coerceIn(0, w - 1)]; val c = src[i]
                        out[i] = (max(c ushr 24, max(rl ushr 24, br ushr 24)) shl 24) or (rl and 0xff0000) or (c and 0x00ff00) or (br and 0x0000ff)
                    }
                }
            }
            FxMode.HALFTONE -> {
                val cell = max(4, v.roundToInt()); val half = cell * 0.5f
                val inkC = host.brushAndColorModal.colorState.currentColor and 0xffffff
                for (y in 0 until h) {
                    val cy = (y / cell) * cell + half
                    for (x in 0 until w) {
                        val cx = (x / cell) * cell + half
                        val c = src[min(h - 1, cy.toInt()) * w + min(w - 1, cx.toInt())]; val a = c ushr 24
                        if (a < 16) { out[y * w + x] = 0; continue }
                        val lum = (0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) + 0.114f * (c and 255)) / 255f
                        val dotR = half * sqrt((1f - lum).coerceIn(0f, 1f)) * 1.15f
                        out[y * w + x] = if (hypot(x - cx, y - cy) <= dotR) (a shl 24) or inkC else (a shl 24) or 0xffffff
                    }
                }
            }
            FxMode.PIXELATE -> {
                val bs = max(2, v.roundToInt())
                for (y in 0 until h) {
                    val sy = ((y / bs) * bs + min(bs / 2, h - 1 - (y / bs) * bs)).coerceIn(0, h - 1)
                    for (x in 0 until w) {
                        val sx = ((x / bs) * bs + min(bs / 2, w - 1 - (x / bs) * bs)).coerceIn(0, w - 1)
                        out[y * w + x] = src[sy * w + sx]
                    }
                }
            }
            FxMode.POSTERIZE -> {
                val step = 255f / (max(2, v.roundToInt()) - 1)
                for (i in src.indices) {
                    val a = src[i] ushr 24; if (a == 0) { out[i] = 0; continue }
                    val r = ((((src[i] shr 16) and 255) / step).roundToInt() * step).roundToInt().coerceIn(0, 255)
                    val g = ((((src[i] shr 8) and 255) / step).roundToInt() * step).roundToInt().coerceIn(0, 255)
                    val b = (((src[i] and 255) / step).roundToInt() * step).roundToInt().coerceIn(0, 255)
                    out[i] = (a shl 24) or (r shl 16) or (g shl 8) or b
                }
            }
            FxMode.SOBEL_INK -> {
                val thr = (v * 2.5f).coerceIn(10f, 300f)
                val lum = IntArray(w * h)
                for (i in src.indices) lum[i] = ((src[i] shr 16) and 255) * 3 + ((src[i] shr 8) and 255) * 6 + (src[i] and 255)
                val inkC = host.brushAndColorModal.colorState.currentColor and 0xffffff
                out.fill(0)
                for (y in 1 until h - 1) for (x in 1 until w - 1) {
                    val i = y * w + x
                    val gx = -lum[i - w - 1] + lum[i - w + 1] - 2 * lum[i - 1] + 2 * lum[i + 1] - lum[i + w - 1] + lum[i + w + 1]
                    val gy = -lum[i - w - 1] - 2 * lum[i - w] - lum[i - w + 1] + lum[i + w - 1] + 2 * lum[i + w] + lum[i + w + 1]
                    val alpha = (((hypot(gx.toFloat(), gy.toFloat()) * 0.1f) / thr).coerceIn(0f, 1f) * 255f).roundToInt()
                    if (alpha > 12) out[i] = (alpha shl 24) or inkC
                }
            }
            FxMode.EMBOSS -> {
                val k = v / 50f; out.fill(0)
                for (y in 1 until h - 1) for (x in 1 until w - 1) {
                    val i = y * w + x; val a = src[i] ushr 24; if (a == 0) continue
                    val c0 = src[i - w - 1]; val c1 = src[i + w + 1]
                    val g0 = (((c0 shr 16) and 255) + ((c0 shr 8) and 255) + (c0 and 255)) / 3
                    val g1 = (((c1 shr 16) and 255) + ((c1 shr 8) and 255) + (c1 and 255)) / 3
                    val sh = (128 + ((g1 - g0) * k * 2f).roundToInt()).coerceIn(0, 255)
                    out[i] = (a shl 24) or (sh shl 16) or (sh shl 8) or sh
                }
            }
            FxMode.KALEIDOSCOPE -> {
                val seg = (2.0 * PI / max(3, v.roundToInt())).toFloat()
                val cx = w * 0.5f; val cy = h * 0.5f
                for (y in 0 until h) for (x in 0 until w) {
                    val dx = x - cx; val dy = y - cy; val r = hypot(dx, dy)
                    var ang = (atan2(dy, dx) + PI.toFloat()) % seg
                    if (ang > seg * 0.5f) ang = seg - ang
                    out[y * w + x] = src[(cy + sin(ang) * r).toInt().coerceIn(0, h - 1) * w + (cx + cos(ang) * r).toInt().coerceIn(0, w - 1)]
                }
            }
            FxMode.KUWAHARA -> {
                val rad = v.roundToInt().coerceIn(1, 4)
                val step = max(1, min(w, h) / 720)
                for (y in 0 until h) for (x in 0 until w) {
                    val i = y * w + x; val a = src[i] ushr 24; if (a == 0) { out[i] = 0; continue }
                    var bestVar = Float.MAX_VALUE; var bestR = 0; var bestG = 0; var bestB = 0
                    for (q in 0..3) {
                        val ox = if (q and 1 == 0) -rad else 0; val oy = if (q and 2 == 0) -rad else 0
                        var sr = 0; var sg = 0; var sb = 0; var sl2 = 0L; var sl = 0L; var cnt = 0
                        var yy = oy; while (yy <= oy + rad) {
                            val py = (y + yy).coerceIn(0, h - 1) * w
                            var xx = ox; while (xx <= ox + rad) {
                                val px = src[py + (x + xx).coerceIn(0, w - 1)]
                                val r = (px shr 16) and 255; val g = (px shr 8) and 255; val b = px and 255
                                val l = r + g + b; sr += r; sg += g; sb += b; sl += l; sl2 += (l * l).toLong(); cnt++
                                xx += step
                            }; yy += step
                        }
                        if (cnt == 0) continue
                        val mean = sl.toFloat() / cnt
                        val vr = (sl2.toFloat() / cnt) - mean * mean
                        if (vr < bestVar) { bestVar = vr; bestR = sr / cnt; bestG = sg / cnt; bestB = sb / cnt }
                    }
                    out[i] = (a shl 24) or (bestR shl 16) or (bestG shl 8) or bestB
                }
            }
            FxMode.DUOTONE -> {
                val c1 = host.brushAndColorModal.colorState.currentColor; val c2 = host.brushAndColorModal.colorState.previousColor
                val mix = v / 100f
                val r1 = Color.red(c1); val g1 = Color.green(c1); val b1 = Color.blue(c1)
                val r2 = Color.red(c2); val g2 = Color.green(c2); val b2 = Color.blue(c2)
                for (i in src.indices) {
                    val a = src[i] ushr 24; if (a == 0) { out[i] = 0; continue }
                    val sr = (src[i] shr 16) and 255; val sg = (src[i] shr 8) and 255; val sb = src[i] and 255
                    val lum = (0.299f * sr + 0.587f * sg + 0.114f * sb) / 255f
                    out[i] = (a shl 24) or ((sr + (r1 + (r2 - r1) * lum - sr) * mix).roundToInt().coerceIn(0, 255) shl 16) or
                        ((sg + (g1 + (g2 - g1) * lum - sg) * mix).roundToInt().coerceIn(0, 255) shl 8) or
                        (sb + (b1 + (b2 - b1) * lum - sb) * mix).roundToInt().coerceIn(0, 255)
                }
            }
            FxMode.SCANLINES -> {
                val k = 1f - (v / 100f) * 0.65f
                for (y in 0 until h) {
                    val mul = if ((y / 2) and 1 == 0) 1f else k; val row = y * w
                    for (x in 0 until w) {
                        val c = src[row + x]; val a = c ushr 24; if (a == 0) { out[row + x] = 0; continue }
                        out[row + x] = (a shl 24) or ((((c shr 16) and 255) * mul).roundToInt() shl 16) or
                            ((((c shr 8) and 255) * mul).roundToInt() shl 8) or ((c and 255) * mul).roundToInt()
                    }
                }
            }
            FxMode.FILM_GRAIN -> {
                var seed = 0x5f3759df; val amp = (v * 1.1f).roundToInt()
                for (i in src.indices) {
                    val a = src[i] ushr 24; if (a == 0) { out[i] = 0; continue }
                    seed = seed xor (seed shl 13); seed = seed xor (seed ushr 17); seed = seed xor (seed shl 5)
                    val n = ((seed and 255) - 128) * amp / 128
                    out[i] = (a shl 24) or ((((src[i] shr 16) and 255) + n).coerceIn(0, 255) shl 16) or
                        ((((src[i] shr 8) and 255) + n).coerceIn(0, 255) shl 8) or ((src[i] and 255) + n).coerceIn(0, 255)
                }
            }
            FxMode.LINEART_ALPHA -> {
                val cut = (v * 2.55f).coerceIn(10f, 255f)
                for (i in src.indices) {
                    val c = src[i]; val a = c ushr 24; if (a == 0) { out[i] = 0; continue }
                    val lum = 0.299f * ((c shr 16) and 255) + 0.587f * ((c shr 8) and 255) + 0.114f * (c and 255)
                    val na = (((cut - lum) / cut).coerceIn(0f, 1f) * a).roundToInt().coerceIn(0, 255)
                    out[i] = (na shl 24) or (c and 0xffffff)
                }
            }
            FxMode.NONE -> return
        }
        doc.ensureCanvasBitmap().setPixels(out, 0, w, 0, 0, w, h)
        host.invalidate()
    }

    private fun boxBlur2Pass(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(w * h); src.copyInto(dst)
        repeat(2) { boxBlurH(dst, tmp, w, h, r); boxBlurV(tmp, dst, w, h, r) }
    }

    private fun boxBlurH(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (y in 0 until h) {
            val row = y * w; var sa = 0; var sr = 0; var sg = 0; var sb = 0
            for (k in -r..r) { val c = src[row + k.coerceIn(0, w - 1)]; sa += c ushr 24; sr += (c shr 16) and 255; sg += (c shr 8) and 255; sb += c and 255 }
            for (x in 0 until w) {
                dst[row + x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val outC = src[row + (x - r).coerceIn(0, w - 1)]; val inC = src[row + (x + r + 1).coerceIn(0, w - 1)]
                sa += (inC ushr 24) - (outC ushr 24); sr += ((inC shr 16) and 255) - ((outC shr 16) and 255)
                sg += ((inC shr 8) and 255) - ((outC shr 8) and 255); sb += (inC and 255) - (outC and 255)
            }
        }
    }

    private fun boxBlurV(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val div = 2 * r + 1
        for (x in 0 until w) {
            var sa = 0; var sr = 0; var sg = 0; var sb = 0
            for (k in -r..r) { val c = src[k.coerceIn(0, h - 1) * w + x]; sa += c ushr 24; sr += (c shr 16) and 255; sg += (c shr 8) and 255; sb += c and 255 }
            for (y in 0 until h) {
                dst[y * w + x] = ((sa / div) shl 24) or ((sr / div) shl 16) or ((sg / div) shl 8) or (sb / div)
                val outC = src[(y - r).coerceIn(0, h - 1) * w + x]; val inC = src[(y + r + 1).coerceIn(0, h - 1) * w + x]
                sa += (inC ushr 24) - (outC ushr 24); sr += ((inC shr 16) and 255) - ((outC shr 16) and 255)
                sg += ((inC shr 8) and 255) - ((outC shr 8) and 255); sb += (inC and 255) - (outC and 255)
            }
        }
    }

    fun applyGrayscaleStart(c: Canvas, w: Float, h: Float): Int =
        if (valueCheckGrayscale) c.saveLayer(0f, 0f, w, h, grayPaint) else 0

    fun drawCanvasOverlay(c: Canvas, scale: Float) {
        val cur = liqCursor
        if (activeMode.isBrush && cur != null) {
            val inv = 1f / max(0.001f, scale)
            stroke.color = Color.WHITE; stroke.strokeWidth = 3f * inv; c.drawCircle(cur.x, cur.y, brushRadius, stroke)
            stroke.color = blue; stroke.strokeWidth = 1.6f * inv; c.drawCircle(cur.x, cur.y, brushRadius, stroke)
        }
    }

    fun drawScreenOverlays(c: Canvas, sx: Float, viewH: Float) {
        hits.clear(); val unitH = viewH / sx
        c.save(); c.scale(sx, sx)
        if (menuOpen) drawFxMenu(c, unitH)
        if (activeMode != FxMode.NONE) drawFxActiveBar(c)
        if (showPaletteStrip && refPalette.isNotEmpty() && activeMode == FxMode.NONE && !menuOpen) drawPaletteStrip(c, unitH)
        if (showRefCard && activeMode == FxMode.NONE && !menuOpen) drawReferenceCard(c)
        c.restore()
    }

    private fun drawFxMenu(c: Canvas, unitH: Float) {
        ink.color = 0x55000000; c.drawRect(0f, 0f, 1080f, unitH, ink)
        val panel = RectF(86f, 138f, 994f, min(unitH - 120f, 1780f))
        ink.color = 0xff2f2f32.toInt(); c.drawRoundRect(panel, 16f, 16f, ink)

        text.color = Color.WHITE; text.textSize = 38f; text.textAlign = Paint.Align.LEFT
        text.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        c.drawText("Studio FX", panel.left + 38f, panel.top + 68f, text)
        stroke.color = Color.WHITE; stroke.strokeWidth = 4.5f
        c.drawLine(panel.right - 72f, panel.top + 38f, panel.right - 40f, panel.top + 70f, stroke)
        c.drawLine(panel.right - 40f, panel.top + 38f, panel.right - 72f, panel.top + 70f, stroke)
        hits.add("FX_CLOSE_MENU" to RectF(panel.right - 96f, panel.top, panel.right, panel.top + 96f))

        val qY = panel.top + 104f; val qW = (panel.width() - 72f) / 4f
        val qItems = listOf(
            Triple("FX_MIRROR", "Mirror View", mirrorView),
            Triple("FX_GRAY", "Value Check", valueCheckGrayscale),
            Triple("FX_PALETTE", "Extract Pal", showPaletteStrip),
            Triple("FX_REF", "Ref Card", showRefCard)
        )
        for ((i, q) in qItems.withIndex()) {
            val r = RectF(panel.left + 24f + i * (qW + 8f), qY, panel.left + 24f + i * (qW + 8f) + qW, qY + 74f)
            ink.color = if (q.third) blue else cardDark; c.drawRoundRect(r, 10f, 10f, ink)
            text.color = Color.WHITE; text.textSize = 22f; text.textAlign = Paint.Align.CENTER
            c.drawText(q.second, r.centerX(), r.centerY() + 8f, text)
            hits.add(q.first to r)
        }

        val allFx = FxMode.values().filter { it != FxMode.NONE }
        val cols = 3; val gap = 12f
        val cw = (panel.width() - 48f - gap * (cols - 1)) / cols; val ch = 104f
        val gy = qY + 96f
        for ((i, m) in allFx.withIndex()) {
            val x = panel.left + 24f + (i % cols) * (cw + gap); val y = gy + (i / cols) * (ch + gap)
            if (y + ch > panel.bottom - 94f) break
            val r = RectF(x, y, x + cw, y + ch)
            ink.color = if (m.isBrush) 0xff28384c.toInt() else cardDark
            c.drawRoundRect(r, 12f, 12f, ink)
            text.color = if (m.isBrush) 0xff7ec3ff.toInt() else Color.WHITE
            text.textSize = 24f; text.textAlign = Paint.Align.CENTER
            c.drawText(m.title, r.centerX(), r.centerY() + 9f, text)
            hits.add("FX_START_${m.name}" to r)
        }

        val rep = RectF(panel.left + 24f, panel.bottom - 80f, panel.right - 24f, panel.bottom - 18f)
        ink.color = if (lastAppliedMode != FxMode.NONE && !lastAppliedMode.isBrush) blue else 0xff404044.toInt()
        c.drawRoundRect(rep, 10f, 10f, ink)
        text.color = Color.WHITE; text.textSize = 26f; text.textAlign = Paint.Align.CENTER
        val lbl = if (lastAppliedMode != FxMode.NONE && !lastAppliedMode.isBrush) "Repeat: ${lastAppliedMode.title}" else "Tap any effect for live preview"
        c.drawText(lbl, rep.centerX(), rep.centerY() + 9f, text)
        if (lastAppliedMode != FxMode.NONE && !lastAppliedMode.isBrush) hits.add("FX_REPEAT" to rep)
    }

    private fun drawFxActiveBar(c: Canvas) {
        val h = if (activeMode.isBrush) 340f else 242f
        val bar = RectF(96f, 138f, 984f, 138f + h)
        ink.color = barDark; c.drawRoundRect(bar, 14f, 14f, ink)
        stroke.color = Color.WHITE; stroke.strokeWidth = 5f
        c.drawLine(bar.left + 38f, bar.top + 32f, bar.left + 70f, bar.top + 64f, stroke)
        c.drawLine(bar.left + 70f, bar.top + 32f, bar.left + 38f, bar.top + 64f, stroke)
        hits.add("FX_CANCEL" to RectF(bar.left, bar.top, bar.left + 112f, bar.top + 96f))

        text.color = Color.WHITE; text.textSize = 32f; text.textAlign = Paint.Align.CENTER
        c.drawText(activeMode.title, bar.centerX(), bar.top + 60f, text)

        stroke.color = blue; stroke.strokeWidth = 5.5f
        c.drawLine(bar.right - 84f, bar.top + 48f, bar.right - 66f, bar.top + 66f, stroke)
        c.drawLine(bar.right - 66f, bar.top + 66f, bar.right - 34f, bar.top + 30f, stroke)
        hits.add("FX_APPLY" to RectF(bar.right - 116f, bar.top, bar.right, bar.top + 96f))

        val f1 = ((paramVal - activeMode.minVal) / (activeMode.maxVal - activeMode.minVal)).coerceIn(0f, 1f)
        drawSlider(c, bar.left + 44f, bar.right - 44f, bar.top + 148f, activeMode.sliderLabel, "${paramVal.roundToInt()}", f1, slider1Rect)
        if (activeMode.isBrush) {
            val f2 = ((brushRadius - 20f) / 260f).coerceIn(0f, 1f)
            drawSlider(c, bar.left + 44f, bar.right - 44f, bar.top + 258f, "Radius", "${brushRadius.roundToInt()}px", f2, slider2Rect)
        }
    }

    private fun drawSlider(c: Canvas, l: Float, r: Float, y: Float, label: String, valStr: String, f: Float, outRect: RectF) {
        text.color = 0xffdddddd.toInt(); text.textSize = 26f; text.textAlign = Paint.Align.LEFT; c.drawText(label, l, y - 22f, text)
        text.textAlign = Paint.Align.RIGHT; c.drawText(valStr, r, y - 22f, text)
        val tx = l + (r - l) * f
        stroke.color = 0xff888888.toInt(); stroke.strokeWidth = 5f; c.drawLine(tx, y + 10f, r, y + 10f, stroke)
        stroke.color = blue; c.drawLine(l, y + 10f, tx, y + 10f, stroke)
        ink.color = Color.WHITE; c.drawCircle(tx, y + 10f, 22f, ink)
        outRect.set(l - 24f, y - 24f, r + 24f, y + 48f)
    }

    private fun drawPaletteStrip(c: Canvas, unitH: Float) {
        val bar = RectF(140f, unitH - 134f, 940f, unitH - 46f)
        ink.color = 0xdd2a2a2d.toInt(); c.drawRoundRect(bar, 14f, 14f, ink)
        val n = refPalette.size; val sw = (bar.width() - 96f) / max(1, n)
        for (i in 0 until n) {
            val sr = RectF(bar.left + 14f + i * sw, bar.top + 14f, bar.left + 14f + (i + 1) * sw - 8f, bar.bottom - 14f)
            ink.color = refPalette[i]; c.drawRoundRect(sr, 8f, 8f, ink)
            hits.add("PAL_PICK_$i" to sr)
        }
        text.color = Color.WHITE; text.textSize = 30f; text.textAlign = Paint.Align.CENTER
        c.drawText("×", bar.right - 38f, bar.centerY() + 10f, text)
        hits.add("PAL_CLOSE" to RectF(bar.right - 74f, bar.top, bar.right, bar.bottom))
    }

    private fun drawReferenceCard(c: Canvas) {
        val card = RectF(24f, 152f, 260f, 440f)
        ink.color = 0xee2a2a2d.toInt(); c.drawRoundRect(card, 12f, 12f, ink)
        val inner = RectF(card.left + 10f, card.top + 10f, card.right - 10f, card.bottom - 42f)
        val nowMs = System.currentTimeMillis()
        if (refThumb == null || refThumb?.isRecycled == true || (refThumbRev != doc.revision && nowMs - refThumbTimeMs > 180L)) {
            val bmp = refThumb?.takeIf { !it.isRecycled } ?: Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888).also { refThumb = it }
            bmp.eraseColor(0)
            val cv = Canvas(bmp); val sc = min(128f / doc.width, 128f / doc.height); cv.scale(sc, sc)
            Layers.compose(cv, doc, host.now(), BrushShaderVM(), host.modEngine.resolveUiPalette().paperTint)
            refThumbRev = doc.revision; refThumbTimeMs = nowMs
        }
        refThumb?.let { c.drawBitmap(it, null, inner, if (valueCheckGrayscale) grayPaint else null) }
        text.color = 0xffcccccc.toInt(); text.textSize = 20f; text.textAlign = Paint.Align.CENTER
        c.drawText("Navigator ×", card.centerX(), card.bottom - 12f, text)
        hits.add("REF_CLOSE" to card)
    }

    fun onTouch(e: MotionEvent, sx: Float, toCanvas: (Float, Float) -> PointF): Boolean {
        val ux = e.x / sx; val uy = e.y / sx
        if (draggingSliderId != null) {
            if (e.actionMasked == MotionEvent.ACTION_MOVE) { updateSlider(ux); return true }
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                if (draggingSliderId == "S1" && !activeMode.isBrush) renderCurrentFilterPreview()
                draggingSliderId = null; return true
            }
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            val h = hits.lastOrNull { it.second.contains(ux, uy) }
            if (h != null) { handleTap(h.first); return true }
            if (activeMode != FxMode.NONE) {
                if (slider1Rect.contains(ux, uy)) { draggingSliderId = "S1"; updateSlider(ux); return true }
                if (activeMode.isBrush && slider2Rect.contains(ux, uy)) { draggingSliderId = "S2"; updateSlider(ux); return true }
                if (activeMode.isBrush) {
                    val cp = toCanvas(e.x, e.y); liqLastPt = cp; liqCursor = cp
                    applyLiquifyDab(cp.x, cp.y, 0f, 0f); host.invalidate(); return true
                }
                return true
            }
            if (menuOpen) { menuOpen = false; host.invalidate(); return true }
        }
        if (activeMode.isBrush && liqLastPt != null) {
            if (e.actionMasked == MotionEvent.ACTION_MOVE) {
                val cp = toCanvas(e.x, e.y); val prev = liqLastPt!!
                applyLiquifyDab(cp.x, cp.y, cp.x - prev.x, cp.y - prev.y)
                liqLastPt = cp; liqCursor = cp; host.invalidate(); return true
            }
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) {
                liqLastPt = null; liqCursor = null; host.invalidate(); return true
            }
        }
        return menuOpen || activeMode != FxMode.NONE
    }

    private fun updateSlider(ux: Float) {
        if (draggingSliderId == "S1") {
            val f = ((ux - (slider1Rect.left + 24f)) / (slider1Rect.width() - 48f)).coerceIn(0f, 1f)
            paramVal = activeMode.minVal + f * (activeMode.maxVal - activeMode.minVal)
            if (!activeMode.isBrush) renderCurrentFilterPreview()
        } else if (draggingSliderId == "S2") {
            val f = ((ux - (slider2Rect.left + 24f)) / (slider2Rect.width() - 48f)).coerceIn(0f, 1f)
            brushRadius = 20f + f * 260f
        }
        host.invalidate()
    }

    private fun handleTap(id: String) {
        when {
            id == "FX_CLOSE_MENU" -> menuOpen = false
            id == "FX_CANCEL" -> cancelFx()
            id == "FX_APPLY" -> applyFx()
            id == "FX_REPEAT" -> repeatLastFx()
            id == "FX_MIRROR" -> { mirrorView = !mirrorView; menuOpen = false; host.showBanner("Mirror View " + if (mirrorView) "ON" else "OFF") }
            id == "FX_GRAY" -> { valueCheckGrayscale = !valueCheckGrayscale; menuOpen = false; host.showBanner("Value Check " + if (valueCheckGrayscale) "ON" else "OFF") }
            id == "FX_PALETTE" -> extractCanvasPalette()
            id == "FX_REF" -> { showRefCard = !showRefCard; menuOpen = false }
            id == "REF_CLOSE" -> showRefCard = false
            id == "PAL_CLOSE" -> showPaletteStrip = false
            id.startsWith("PAL_PICK_") -> {
                val idx = id.removePrefix("PAL_PICK_").toIntOrNull() ?: return
                if (idx in refPalette.indices) {
                    host.brushAndColorModal.colorState.setFromColorInt(refPalette[idx], true)
                    host.brushAndColorModal.colorState.pushToHistory(refPalette[idx])
                    host.showBanner(String.format(java.util.Locale.ROOT, "Color #%06X", refPalette[idx] and 0xffffff))
                }
            }
            id.startsWith("FX_START_") -> startFx(FxMode.valueOf(id.removePrefix("FX_START_")))
        }
        host.invalidate()
    }
}
