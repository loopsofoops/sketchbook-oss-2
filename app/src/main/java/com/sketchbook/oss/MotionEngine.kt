package com.sketchbook.oss

import android.graphics.*
import kotlin.math.*

// Exact program keys: changing even one argument in an imported mod selects the general VM.
internal object MotionPrograms {
    fun lookup(code: String): Int =
        when (code) {
            "" -> 0
            "var wv = sin(t*6.5 - i*0.45)*r*0.65; set_pos(nx*wv, ny*wv); ribbon(1, 0.55, 0.0, h, s, l*0.45, a); poly(6, 0, 0, r*0.48, ang + cos(t*6.5 - i*0.45)*25, mod(h + i*4, 360), s, clamp(l+0.15, 0.15, 0.9), a, 1); var fin = (0.55 + 0.45*sin(t*8.0 - i*0.5))*r*1.15; line(0, 0, nx*fin - tx*r*0.35, ny*fin - ty*r*0.35, r*0.10, h+45, 0.95, 0.75, a*0.85); line(0, 0, -nx*fin - tx*r*0.35, -ny*fin - ty*r*0.35, r*0.10, h+45, 0.95, 0.75, a*0.85);" ->
                1
            "var dir = mod(i, 2)*2 - 1; var rot = t*95.0*dir + i*22.5; arc(0, 0, r*0.68, 0, 360, r*0.18, h + mod(i,2)*35, s, clamp(l+0.1, 0.2, 0.85), a); for(k, 0, 7, 1) { var ga = (rot + k*45.0)*0.017453; line(cos(ga)*r*0.55, sin(ga)*r*0.55, cos(ga)*r*0.95, sin(ga)*r*0.95, r*0.20, h + mod(i,2)*35, s, clamp(l+0.2, 0.25, 0.92), a); }; for(sp, 0, 2, 1) { var sa = (rot + sp*120.0)*0.017453; line(0, 0, cos(sa)*r*0.62, sin(sa)*r*0.62, r*0.09, h, s*0.5, 0.9, a*0.85); }; circle(0, 0, r*0.18, h, 0.2, 0.95, a, 0.1);" ->
                2
            "var jx = noise(i*0.8, t*16.0)*r*0.85; var jy = noise(i*0.8 + 9.3, t*16.0)*r*0.85; set_pos(jx, jy); hline(1, 0, 0, 0, 0, r*0.42, h, 0.95, 0.55, a*0.38); hline(1, 0, 0, 0, 0, r*0.14, h, 0.3, 0.98, a); var sx2 = noise(i*1.7, t*22.0)*r*1.3; var sy2 = noise(t*22.0, i*1.7)*r*1.3; line(0, 0, sx2, sy2, r*0.07, h+30, 0.8, 0.92, a*0.75);" ->
                3
            "var ph = t*5.0 + i*0.42; var s1 = sin(ph)*r*0.78; var z1 = cos(ph); var s2 = -s1; var z2 = -z1; line(nx*s1, ny*s1, nx*s2, ny*s2, r*0.09, h+60, 0.5, 0.85, a*0.55); circle(nx*s1, ny*s1, r*(0.22 + 0.08*z1), h, s, clamp(l + z1*0.22, 0.15, 0.95), a, 0.15); circle(nx*s2, ny*s2, r*(0.22 + 0.08*z2), mod(h+150, 360), s, clamp(l + z2*0.22, 0.15, 0.95), a, 0.15);" ->
                4
            "poly(8, 0, 0, r*0.92, t*65.0 + i*15, h, s, l, a*0.75, 0); poly(4, 0, 0, r*0.68, -t*95.0 + i*30, mod(h+60, 360), s, clamp(l+0.15, 0.2, 0.9), a*0.85, 0); poly(4, 0, 0, r*0.68, -t*95.0 + 45 + i*30, mod(h+120, 360), s, clamp(l+0.2, 0.2, 0.95), a*0.85, 0); arc(0, 0, r*0.38, t*180.0, 220, r*0.12, h, 0.2, 0.98, a);" ->
                5
            "var amp = (0.15 + 0.85*abs(sin(t*7.5 + i*0.55)*cos(t*4.2 - i*0.3)))*r*1.25; line(-nx*amp, -ny*amp, nx*amp, ny*amp, r*0.22, mod(h + amp*1.2, 360), 0.95, 0.60, a*0.85); var peak = amp + r*0.22 + abs(sin(t*3.5 + i*0.55))*r*0.25; circle(nx*peak, ny*peak, r*0.11, h, 0.1, 0.98, a, 0.05); circle(-nx*peak, -ny*peak, r*0.11, h, 0.1, 0.98, a, 0.05);" ->
                6
            "circle(0, 0, r*(0.24 + 0.06*sin(t*8.0 + i)), h, s, 0.92, a, 0.35); for(k, 0, 2, 1) { var tilt = ang + k*60.0; var tr = tilt*0.017453; oval(0, 0, r*0.92, r*0.34, tilt, mod(h + k*45, 360), s*0.8, 0.65, a*0.38, 0.1); var ea = t*(6.0 + k*1.5) + i + k*2.1; var ex = cos(ea)*r*0.92; var ey = sin(ea)*r*0.34; var rx2 = ex*cos(tr) - ey*sin(tr); var ry2 = ex*sin(tr) + ey*cos(tr); circle(rx2, ry2, r*0.14, mod(h + k*45, 360), 0.2, 0.98, a, 0.1); };" ->
                7
            "var pulse = 0.8 + 0.25*sin(t*5.0 + i*0.7); circle(0, 0, r*0.55*pulse, mod(h + sin(t*3.0 + i)*20, 360), 0.98, 0.48, a, 0.45); circle(0, 0, r*0.28*pulse, mod(h + 35, 360), 0.95, 0.82, a, 0.2); for(k, 0, 2, 1) { var life = fract(t*(0.8 + k*0.25) + i*0.19 + k*0.33); var riseY = -life*r*1.85; var swayX = sin(life*6.28 + i + k)*r*0.45; circle(swayX, riseY, r*0.22*(1.0 - life*0.75), mod(h + life*50, 360), 0.95, 0.75 - life*0.35, a*(1.0 - life), 0.3); };" ->
                8
            else -> if(code.startsWith("studio:"))code.substringAfter(":").toIntOrNull()?.takeIf{it in 9..29}?:-1 else -1
        }
}

// Packed, append-only geometry. A range includes its incoming link for ribbon and arc culling.
class MotionNodes {
    class Block {
        val f = FloatArray(32 * 12)
        var revision = 0
        var count = 0
        var left = Float.POSITIVE_INFINITY
        var top = Float.POSITIVE_INFINITY
        var right = Float.NEGATIVE_INFINITY
        var bottom = Float.NEGATIVE_INFINITY

        fun include(x: Float, y: Float, r: Float) {
            val pad = r * 4f + 6f
            left = min(left, x - pad)
            top = min(top, y - pad)
            right = max(right, x + pad)
            bottom = max(bottom, y + pad)
        }

        fun visible(rect: Rect, extra: Float) =
            right + extra >= rect.left &&
                left - extra <= rect.right &&
                bottom + extra >= rect.top &&
                top - extra <= rect.bottom
    }

    internal val blocks = ArrayList<Block>()
    var size = 0
        private set

    fun isNotEmpty() = size != 0

    fun add(n: TemporalDabNode) {
        if (size % 32 == 0) {
            val block = Block()
            if (size > 0) {
                val prev = blocks.last().f
                block.include(prev[372], prev[373], prev[376])
            }
            blocks.add(block)
        }
        val b = blocks.last()
        b.count++
        size++
        set(size - 1, n)
    }

    operator fun set(index: Int, n: TemporalDabNode) {
        val b = blocks[index / 32]
        val f = b.f
        val j = (index % 32) * 12
        f[j] = n.x
        f[j + 1] = n.y
        f[j + 2] = n.nx
        f[j + 3] = n.ny
        f[j + 4] = n.radius
        f[j + 5] = n.alpha.toFloat()
        f[j + 6] = n.phase
        f[j + 7] = n.tx
        f[j + 8] = n.ty
        f[j + 9] = n.tangentDeg
        f[j + 10] = n.pressure
        f[j + 11] = n.dabIndex.toFloat()
        b.revision++
        b.include(n.x, n.y, n.radius)
    }

    operator fun get(index: Int): TemporalDabNode {
        val f = blocks[index / 32].f
        val j = index % 32 * 12
        return TemporalDabNode(
            f[j],
            f[j + 1],
            f[j + 2],
            f[j + 3],
            f[j + 4],
            f[j + 5].toInt(),
            f[j + 6],
            f[j + 7],
            f[j + 8],
            f[j + 9],
            f[j + 10],
            f[j + 11].toInt(),
        )
    }

    fun duplicate(): MotionNodes {
        val result = MotionNodes()
        for (b in blocks) {
            val dst = Block()
            b.f.copyInto(dst.f)
            dst.count = b.count
            dst.left = b.left
            dst.top = b.top
            dst.right = b.right
            dst.bottom = b.bottom
            result.blocks.add(dst)
        }
        result.size = size
        return result
    }
}

/** One instance per VM / export worker. No mutable drawing state shared across workers. */
internal class MotionEngine(private val vm: BrushShaderVM) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val pen =
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
    private val path = Path()
    private val points = FloatArray(32)
    private val clip = Rect()
    private var out: Canvas? = null
    private var gpu: GpuShapeBatcher? = null
    private var h = 0f
    private var s = 0f
    private var l = 0f
    private var erase = false
    private val unitX = Array(9) { n -> FloatArray(n) { cos(it * 2.0 * PI / n).toFloat() } }
    private val unitY = Array(9) { n -> FloatArray(n) { sin(it * 2.0 * PI / n).toFloat() } }

    private var pigment=0
    private fun color(hue: Float, sat: Float, lit: Float, alpha: Float): Int =
        ((alpha*255f).roundToInt().coerceIn(1,255) shl 24) or pigment

    private fun disk(x: Float, y: Float, r: Float, col: Int) {
        val g = gpu
        if (g != null) g.addCircle(x, y, r, col, col ushr 24, 0f)
        else {
            fill.color = col
            out!!.drawCircle(x, y, r, fill)
        }
    }

    private fun opacity(col: Int, k: Float) =
        (col and 0xffffff) or (((col ushr 24) * k).toInt().coerceAtLeast(1) shl 24)

    private fun circle(x: Float, y: Float, radius: Float, col: Int, soft: Float = 0f) {
        val r = max(.8f, radius)
        when {
            soft <= .05f || r < 2f -> disk(x, y, r, col)
            soft <= .22f -> {
                disk(x, y, r, opacity(col, .42f))
                disk(x, y, r * (1f - soft * .65f), opacity(col, .86f))
            }
            else -> {
                disk(x, y, r, opacity(col, .24f))
                disk(x, y, r * (1f - soft * .36f), opacity(col, .5f))
                disk(x, y, r * (1f - soft * .72f), opacity(col, .86f))
            }
        }
    }

    private fun line(x: Float, y: Float, u: Float, v: Float, width: Float, col: Int) {
        val w = max(.8f, width)
        val g = gpu
        if (g != null) g.addLine(x, y, u, v, w, col, col ushr 24)
        else {
            pen.color = col
            pen.strokeWidth = w
            out!!.drawLine(x, y, u, v, pen)
        }
    }

    private fun spokes(
        x: Float,
        y: Float,
        n: Int,
        rot: Float,
        start: Float,
        end: Float,
        width: Float,
        col: Int,
    ) {
        val cs = cos(rot)
        val sn = sin(rot)
        for (k in 0 until n) {
            val dx = cs * unitX[n][k] - sn * unitY[n][k]
            val dy = sn * unitX[n][k] + cs * unitY[n][k]
            points[4 * k] = x + dx * start
            points[4 * k + 1] = y + dy * start
            points[4 * k + 2] = x + dx * end
            points[4 * k + 3] = y + dy * end
        }
        val w = max(.8f, width)
        val g = gpu
        if (g == null) {
            pen.strokeWidth = w
            pen.color = col
            out!!.drawLines(points, 0, 4 * n, pen)
        } else
            for (k in 0 until n) g.addLine(
                points[k * 4],
                points[k * 4 + 1],
                points[k * 4 + 2],
                points[k * 4 + 3],
                w,
                col,
                col ushr 24,
            )
    }

    private fun poly(
        x: Float,
        y: Float,
        n: Int,
        radius: Float,
        angle: Float,
        col: Int,
        width: Float = 0f,
    ) {
        val r = max(1f, radius)
        val rot = angle * .017453292f
        val g = gpu
        if (g != null) {
            g.addPoly(n, x, y, r, rot, col, col ushr 24, width == 0f, width)
            return
        }
        val cs = cos(rot) * r
        val sn = sin(rot) * r
        path.rewind()
        path.moveTo(x + cs, y + sn)
        for (k in 1 until n) path.lineTo(
            x + cs * unitX[n][k] - sn * unitY[n][k],
            y + sn * unitX[n][k] + cs * unitY[n][k],
        )
        path.close()
        val p = if (width == 0f) fill else pen
        if (width != 0f) p.strokeWidth = width
        p.color = col
        out!!.drawPath(path, p)
    }

    private fun arc(
        x: Float,
        y: Float,
        radius: Float,
        start: Float,
        sweep: Float,
        width: Float,
        col: Int,
    ) {
        val g = gpu
        val r = max(1f, radius)
        val w = max(1f, width)
        if (g != null) g.addArc(x, y, r, start, sweep, w, col, col ushr 24)
        else {
            pen.color = col
            pen.strokeWidth = w
            if (sweep == 360f) out!!.drawCircle(x, y, r, pen)
            else out!!.drawArc(x - r, y - r, x + r, y + r, start, sweep, false, pen)
        }
    }

    private fun ribbon(
        x: Float,
        y: Float,
        px: Float,
        py: Float,
        r: Float,
        pr: Float,
        nx: Float,
        ny: Float,
        col: Int,
    ) {
        val u = nx * .275f
        val v = ny * .275f
        val g = gpu
        if (g != null)
            g.addQuad(
                px - u * pr,
                py - v * pr,
                px + u * pr,
                py + v * pr,
                x + u * r,
                y + v * r,
                x - u * r,
                y - v * r,
                col,
                col ushr 24,
            )
        else {
            path.rewind()
            path.moveTo(px - u * pr, py - v * pr)
            path.lineTo(px + u * pr, py + v * pr)
            path.lineTo(x + u * r, y + v * r)
            path.lineTo(x - u * r, y - v * r)
            path.close()
            fill.color = col
            out!!.drawPath(path, fill)
        }
    }

    private fun orbit(x: Float, y: Float, r: Float, deg: Float, phase: Float, k: Int, a: Float) {
        val rx = max(.8f, r * .92f)
        val ry = max(.8f, r * .34f)
        val hue = h + k * 45f
        val col = color(hue, s * .8f, .65f, a * .38f)
        val g = gpu
        if (g != null) g.addOval(x, y, rx, ry, deg, col, col ushr 24, .1f)
        else {
            val c = out!!
            c.save()
            c.translate(x, y)
            c.rotate(deg)
            if (rx >= 2f) {
                fill.color = opacity(col, .36f)
                c.drawOval(-rx, -ry, rx, ry, fill)
                fill.color = opacity(col, .85f)
                c.drawOval(-rx * .92f, -ry * .92f, rx * .92f, ry * .92f, fill)
            } else {
                fill.color = col
                c.drawOval(-rx, -ry, rx, ry, fill)
            }
            c.restore()
        }
        val cs = cos(deg * .017453292f)
        val sn = sin(deg * .017453292f)
        val ex = cos(phase) * rx
        val ey = sin(phase) * ry
        circle(
            x + ex * cs - ey * sn,
            y + ex * sn + ey * cs,
            r * .14f,
            color(hue, .2f, .98f, a),
            .1f,
        )
    }

    fun render(
        canvas: Canvas?,
        batch: GpuShapeBatcher?,
        strokes: List<TemporalAnimatedStroke>,
        bitmap: Bitmap?,
        t: Float,
        first:Int=0, end:Int=strokes.size,
    ) {
        out = canvas
        gpu = batch
        try {
            val clipped = canvas != null && canvas.getClipBounds(clip)
            for (index in first until end) {
                val ts = strokes[index]
                if (ts.nodes.size == 0) continue
                pigment=ts.color and 0xffffff
                erase = ts.isErase
                batch?.setEraseMode(erase)
                val xfer = if (erase) vm.localDstOut else null
                fill.xfermode = xfer
                pen.xfermode = xfer
                h = ts.hsl[0]
                s = ts.hsl[1]
                l = ts.hsl[2]
                if (ts.kernel < 0) custom(ts, bitmap, t) else builtIn(ts, t, clipped)
            }
            batch?.flush()
        } finally {
            out = null
            gpu = null
        }
    }

    private fun custom(ts: TemporalAnimatedStroke, bitmap: Bitmap?, t: Float) {
        val program = vm.getCompiledProgram(ts.vmCode)
        if (program.bytecode.isEmpty()) return
        vm.beginStroke(ts.nodes.size, program)
        // Arbitrary programs may move far outside their source bounds or depend on previous nodes.
        for (b in ts.nodes.blocks.indices) {
            val block = ts.nodes.blocks[b]
            val f = block.f
            for (k in 0 until block.count) {
                val j = k * 12
                vm.pushHistoryNode(f[j], f[j + 1], f[j + 4])
                vm.executeCompiledNode(
                    program,
                    out,
                    gpu,
                    f[j],
                    f[j + 1],
                    f[j + 2],
                    f[j + 3],
                    f[j + 7],
                    f[j + 8],
                    f[j + 9],
                    f[j + 4],
                    f[j + 10],
                    1f,
                    f[j + 11].toInt(),
                    t,
                    h,
                    s,
                    l,
                    (f[j + 5] / 255f).coerceIn(.02f, 1f),
                    erase,
                    true,
                    null,
                    bitmap,
                    null,
                    vm.localFillPaint,
                    vm.localStrokePaint,
                    vm.localDstOut,
                )
            }
        }
        out?.let { vm.flushCanvasBatch(it, vm.localStrokePaint, vm.localDstOut) }
    }

    private fun builtIn(ts: TemporalAnimatedStroke, t: Float, clipped: Boolean) {
        var px = 0f
        var py = 0f
        var pr = 0f
        val mode = ts.kernel
        val extra = if (mode == 0) abs(ts.waveAmp) else 0f
        for (b in ts.nodes.blocks.indices) {
            val block = ts.nodes.blocks[b]
            val f = block.f
            val skip = clipped && !block.visible(clip, extra)
            // Even a skipped block must propagate its last displaced position to the next link.
            if (skip && mode != 1 && mode != 3) continue
            for (k in (if (skip) block.count - 1 else 0) until block.count) {
                val j = k * 12
                var x = f[j]
                var y = f[j + 1]
                val nx = f[j + 2]
                val ny = f[j + 3]
                val r = f[j + 4]
                val a = (f[j + 5] / 255f).coerceIn(.02f, 1f)
                val i = f[j + 11]
                val ang = f[j + 9]
                when (mode) {
                    0 -> {
                        val phase = f[j + 6]
                        val wave = sin(t * ts.speed + phase) * ts.waveAmp
                        x += nx * wave
                        y += ny * wave
                        val rad =
                            max(1.5f, r * (.78f + .28f * sin(t * (ts.speed * 1.3f) + phase * 1.7f)))
                        val rgb =
                            color(
                                h + sin(t * 2f + phase) * ts.hueShift,
                                max(.75f, s),
                                l.coerceIn(.35f, .7f),
                                1f,
                            ) and 0xffffff
                        disk(
                            x,
                            y,
                            rad * 2.1f,
                            ((f[j + 5] * .14f).toInt().coerceIn(3, 75) shl 24) or rgb,
                        )
                        disk(
                            x,
                            y,
                            rad * 1.25f,
                            ((f[j + 5] * .34f).toInt().coerceIn(6, 150) shl 24) or rgb,
                        )
                        disk(x, y, rad * .42f, (f[j + 5].toInt() shl 24) or pigment)
                    }
                    1 -> {
                        val ph = t * 6.5f - i * .45f
                        val w = sin(ph) * r * .65f
                        x += nx * w
                        y += ny * w
                        if (!skip) {
                            if (pr > 0f)
                                ribbon(x, y, px, py, r, pr, nx, ny, color(h, s, l * .45f, a))
                            poly(
                                x,
                                y,
                                6,
                                r * .48f,
                                ang + cos(ph) * 25f,
                                color(h + i * 4f, s, (l + .15f).coerceIn(.15f, .9f), a),
                            )
                            val fin = (.55f + .45f * sin(t * 8f - i * .5f)) * r * 1.15f
                            val col = color(h + 45f, .95f, .75f, a * .85f)
                            val u = x - f[j + 7] * r * .35f
                            val v = y - f[j + 8] * r * .35f
                            line(x, y, u + nx * fin, v + ny * fin, r * .1f, col)
                            line(x, y, u - nx * fin, v - ny * fin, r * .1f, col)
                        }
                    }
                    2 -> {
                        val dir = (i % 2f) * 2f - 1f
                        val rot = (t * 95f * dir + i * 22.5f) * .017453292f
                        val hue = h + (i % 2f) * 35f
                        arc(
                            x,
                            y,
                            r * .68f,
                            0f,
                            360f,
                            r * .18f,
                            color(hue, s, (l + .1f).coerceIn(.2f, .85f), a),
                        )
                        spokes(
                            x,
                            y,
                            8,
                            rot,
                            r * .55f,
                            r * .95f,
                            r * .2f,
                            color(hue, s, (l + .2f).coerceIn(.25f, .92f), a),
                        )
                        spokes(
                            x,
                            y,
                            3,
                            rot,
                            0f,
                            r * .62f,
                            r * .09f,
                            color(h, s * .5f, .9f, a * .85f),
                        )
                        circle(x, y, r * .18f, color(h, .2f, .95f, a), .1f)
                    }
                    3 -> {
                        x += vm.noise2D(i * .8f, t * 16f) * r * .85f
                        y += vm.noise2D(i * .8f + 9.3f, t * 16f) * r * .85f
                        if (!skip) {
                            if (pr > 0f) {
                                line(px, py, x, y, r * .42f, color(h, .95f, .55f, a * .38f))
                                line(px, py, x, y, r * .14f, color(h, .3f, .98f, a))
                            }
                            line(
                                x,
                                y,
                                x + vm.noise2D(i * 1.7f, t * 22f) * r * 1.3f,
                                y + vm.noise2D(t * 22f, i * 1.7f) * r * 1.3f,
                                r * .07f,
                                color(h + 30f, .8f, .92f, a * .75f),
                            )
                        }
                    }
                    4 -> {
                        val ph = t * 5f + i * .42f
                        val d = sin(ph) * r * .78f
                        val z = cos(ph)
                        val u = nx * d
                        val v = ny * d
                        line(
                            x + u,
                            y + v,
                            x - u,
                            y - v,
                            r * .09f,
                            color(h + 60f, .5f, .85f, a * .55f),
                        )
                        circle(
                            x + u,
                            y + v,
                            r * (.22f + .08f * z),
                            color(h, s, (l + z * .22f).coerceIn(.15f, .95f), a),
                            .15f,
                        )
                        circle(
                            x - u,
                            y - v,
                            r * (.22f - .08f * z),
                            color(h + 150f, s, (l - z * .22f).coerceIn(.15f, .95f), a),
                            .15f,
                        )
                    }
                    5 -> {
                        val w = max(1.2f, r * .12f)
                        poly(x, y, 8, r * .92f, t * 65f + i * 15f, color(h, s, l, a * .75f), w)
                        val angle = -t * 95f + i * 30f
                        val lum = (l + .15f).coerceIn(.2f, .9f)
                        poly(x, y, 4, r * .68f, angle, color(h + 60f, s, lum, a * .85f), w)
                        poly(x, y, 4, r * .68f, angle + 45f, color(h + 120f, s, lum, a * .85f), w)
                        arc(x, y, r * .38f, t * 180f, 220f, r * .12f, color(h, .2f, .98f, a))
                    }
                    6 -> {
                        val amp =
                            (.15f +
                                .85f * abs(sin(t * 7.5f + i * .55f) * cos(t * 4.2f - i * .3f))) *
                                r *
                                1.25f
                        line(
                            x - nx * amp,
                            y - ny * amp,
                            x + nx * amp,
                            y + ny * amp,
                            r * .22f,
                            color(h + amp * 1.2f, .95f, .6f, a * .85f),
                        )
                        val peak = amp + r * .22f + abs(sin(t * 3.5f + i * .55f)) * r * .25f
                        val col = color(h, .1f, .98f, a)
                        circle(x + nx * peak, y + ny * peak, r * .11f, col)
                        circle(x - nx * peak, y - ny * peak, r * .11f, col)
                    }
                    7 -> {
                        circle(
                            x,
                            y,
                            r * (.24f + .06f * sin(t * 8f + i)),
                            color(h, s, .92f, a),
                            .35f,
                        )
                        for (m in 0..2) orbit(
                            x,
                            y,
                            r,
                            ang + m * 60f,
                            t * (6f + m * 1.5f) + i + m * 2.1f,
                            m,
                            a,
                        )
                    }
                    8 -> {
                        val pulse = .8f + .25f * sin(t * 5f + i * .7f)
                        circle(
                            x,
                            y,
                            r * .55f * pulse,
                            color(h + sin(t * 3f + i) * 20f, .98f, .48f, a),
                            .45f,
                        )
                        circle(x, y, r * .28f * pulse, color(h + 35f, .95f, .82f, a), .2f)
                        for (m in 0..2) {
                            val q = t * (.8f + m * .25f) + i * .19f + m * .33f
                            val life = q - floor(q)
                            circle(
                                x + sin(life * 6.28f + i + m) * r * .45f,
                                y - life * r * 1.85f,
                                r * .22f * (1f - life * .75f),
                                color(h + life * 50f, .95f, .75f - life * .35f, a * (1f - life)),
                                .3f,
                            )
                        }
                    }
                    9 -> repeat(3){part->
                        val k=part.toFloat()
                        val q=t*3.2f+i*0.31f+k*2.094f

                        val dx=r*(0.0f)
                        val dy=r*(0.0f)
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.52f+0.39f*sin(q))
                        val thick=max(0.5f,r*(0.04f))
                        val col=color(h,s,l,a*(0.64f+0.3f*cos(q)))
                        arc(cx,cy,span,0.0f,360.0f,thick*2.0f,col)
                    }
                    10 -> repeat(6){part->
                        val k=part.toFloat()
                        val q=t*2.0f+i*0.25f+k*1.047f

                        val dx=r*(0.55f*cos(q))
                        val dy=r*(0.55f*sin(q))
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.34f)
                        val thick=max(0.5f,r*(0.085f))
                        val col=color(h,s,l,a*(1.0f))
                        val angle=q+0.52f
                        val ex=(ny*cos(angle)+nx*sin(angle))*span
                        val ey=(-nx*cos(angle)+ny*sin(angle))*span
                        line(cx-ex,cy-ey,cx+ex,cy+ey,thick*2.0f,col)
                    }
                    11 -> repeat(4){part->
                        val k=part.toFloat()
                        val q=t*4.0f+k*1.57f+i*0.76f

                        val dx=r*(k*0.32f-0.48f)
                        val dy=r*(sin(q))
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.24f)
                        val thick=max(0.5f,r*(0.052f))
                        val col=color(h,s,l,a*(0.52f+0.47f*cos(q)))
                        val angle=1.73f
                        val ex=(ny*cos(angle)+nx*sin(angle))*span
                        val ey=(-nx*cos(angle)+ny*sin(angle))*span
                        line(cx-ex,cy-ey,cx+ex,cy+ey,thick*2.0f,col)
                    }
                    12 -> repeat(5){part->
                        val k=part.toFloat()
                        val q=t*2.0f+i*0.77f+k*2.4f

                        val dx=r*(cos(q*1.4f)*0.86f)
                        val dy=r*(sin(q)*1.12f)
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.0f)
                        val thick=max(0.5f,r*(0.13f+0.09f*cos(q*2.0f)))
                        val col=color(h,s,l,a*(0.66f+0.33f*sin(q)))
                        disk(cx,cy,thick,col)
                    }
                    13 -> repeat(4){part->
                        val k=part.toFloat()
                        val q=t*4.8f+i*0.22f

                        val dx=r*(0.0f)
                        val dy=r*(0.0f)
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.58f+0.34f*cos(q+k*1.57f))
                        val thick=max(0.5f,r*(0.065f))
                        val col=color(h,s,l,a*(1.0f))
                        val angle=k*0.785f+q*0.3f
                        val ex=(ny*cos(angle)+nx*sin(angle))*span
                        val ey=(-nx*cos(angle)+ny*sin(angle))*span
                        line(cx-ex,cy-ey,cx+ex,cy+ey,thick*2.0f,col)
                    }
                    14 -> repeat(2){part->
                        val k=part.toFloat()
                        val q=t*3.4f+i*0.64f+k*3.142f

                        val dx=r*(0.22f*cos(q))
                        val dy=r*(0.34f*sin(q))
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.32f+0.16f*cos(q))
                        val thick=max(0.5f,r*(0.075f))
                        val col=color(h,s,l,a*(0.9f))
                        arc(cx,cy,span,0.0f,360.0f,thick*2.0f,col)
                    }
                    15 -> repeat(5){part->
                        val k=part.toFloat()
                        val q=t*2.7f+i*0.5f+k*0.8f

                        val dx=r*(0.0f)
                        val dy=r*((k-2.0f)*0.35f+0.24f*sin(q))
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.26f)
                        val thick=max(0.5f,r*(0.053f))
                        val col=color(h,s,l,a*(0.76f+0.24f*cos(q)))
                        val angle=cos(q)*0.36f
                        val ex=(ny*cos(angle)+nx*sin(angle))*span
                        val ey=(-nx*cos(angle)+ny*sin(angle))*span
                        line(cx-ex,cy-ey,cx+ex,cy+ey,thick*2.0f,col)
                    }
                    16 -> repeat(5){part->
                        val k=part.toFloat()
                        val q=t*3.7f+i*0.33f

                        val dx=r*(0.14f*k)
                        val dy=r*(0.0f)
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.86f-0.13f*k)
                        val thick=max(0.5f,r*(0.053f))
                        val col=color(h,s,l,a*(0.93f))
                        val angle=0.85f+0.6f*sin(q+k*0.4f)
                        val ex=(ny*cos(angle)+nx*sin(angle))*span
                        val ey=(-nx*cos(angle)+ny*sin(angle))*span
                        line(cx-ex,cy-ey,cx+ex,cy+ey,thick*2.0f,col)
                    }
                    17 -> repeat(8){part->
                        val k=part.toFloat()
                        val q=t*0.9f+i*0.1f+k*0.7854f

                        val dx=r*(0.85f*cos(q))
                        val dy=r*(0.85f*sin(q))
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.1f+0.06f*sin(q*4.0f))
                        val thick=max(0.5f,r*(0.04f))
                        val col=color(h,s,l,a*(1.0f))
                        arc(cx,cy,span,0.0f,360.0f,thick*2.0f,col)
                    }
                    18 -> repeat(4){part->
                        val k=part.toFloat()
                        val q=t*4.0f+i*0.913f+k*2.4f

                        val dx=r*(cos(q)*0.6f)
                        val dy=r*(sin(q)*0.6f)
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.11f+0.3f*abs(sin(q*2.0f)))
                        val thick=max(0.5f,r*(0.07f))
                        val col=color(h,s,l,a*(0.95f))
                        val angle=q
                        val ex=(ny*cos(angle)+nx*sin(angle))*span
                        val ey=(-nx*cos(angle)+ny*sin(angle))*span
                        line(cx-ex,cy-ey,cx+ex,cy+ey,thick*2.0f,col)
                    }
                    19 -> repeat(3){part->
                        val k=part.toFloat()
                        val q=t*3.1f+i*0.45f+k*2.094f

                        val dx=r*(0.3f*cos(q))
                        val dy=r*(0.3f*sin(q))
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.62f)
                        val thick=max(0.5f,r*(0.066f))
                        val col=color(h,s,l,a*(0.77f))
                        arc(cx,cy,span,0.0f,360.0f,thick*2.0f,col)
                    }
                    20 -> repeat(3){part->
                        val k=part.toFloat()
                        val q=t*5.0f-i*0.65f+k*1.71f

                        val dx=r*(0.0f)
                        val dy=r*(k*0.5f-0.5f)
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.05f+0.33f*abs(cos(q)))
                        val thick=max(0.5f,r*(0.093f))
                        val col=color(h,s,l,a*(0.57f+0.42f*sin(q)))
                        val angle=0.0f
                        val ex=(ny*cos(angle)+nx*sin(angle))*span
                        val ey=(-nx*cos(angle)+ny*sin(angle))*span
                        line(cx-ex,cy-ey,cx+ex,cy+ey,thick*2.0f,col)
                    }
                    21 -> repeat(4){part->
                        val k=part.toFloat()
                        val q=t*1.7f+i*0.27f+k*1.5708f

                        val dx=r*(cos(q)*0.56f)
                        val dy=r*(sin(q)*0.56f)
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.56f)
                        val thick=max(0.5f,r*(0.052f))
                        val col=color(h,s,l,a*(1.0f))
                        val angle=q+1.5708f
                        val ex=(ny*cos(angle)+nx*sin(angle))*span
                        val ey=(-nx*cos(angle)+ny*sin(angle))*span
                        line(cx-ex,cy-ey,cx+ex,cy+ey,thick*2.0f,col)
                    }
                    22 -> repeat(6){part->
                        val k=part.toFloat()
                        val q=t*2.8f+i*0.51f+k*1.047f

                        val dx=r*(sin(q)*0.85f)
                        val dy=r*(sin(q*2.0f)*0.55f)
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.0f)
                        val thick=max(0.5f,r*(0.13f))
                        val col=color(h,s,l,a*(0.93f-0.115f*k))
                        disk(cx,cy,thick,col)
                    }
                    23 -> repeat(6){part->
                        val k=part.toFloat()
                        val q=t*4.1f-i*0.25f-k*0.35f

                        val dx=r*(0.72f*cos(q))
                        val dy=r*(0.72f*sin(q))
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.0f)
                        val thick=max(0.5f,r*(0.255f-k*0.036f))
                        val col=color(h,s,l,a*(1.0f-k*0.14f))
                        disk(cx,cy,thick,col)
                    }
                    24 -> repeat(3){part->
                        val k=part.toFloat()
                        val q=t*3.8f+i*0.46f+k*2.094f

                        val dx=r*(k*0.47f-0.47f)
                        val dy=r*(0.65f*cos(q))
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.19f)
                        val thick=max(0.5f,r*(0.061f))
                        val col=color(h,s,l,a*(0.89f))
                        arc(cx,cy,span,0.0f,360.0f,thick*2.0f,col)
                    }
                    25 -> repeat(7){part->
                        val k=part.toFloat()
                        val q=t*3.0f+i*0.39f
                        val v=(k-3.0f)*(0.25f+0.12f*cos(q))+sin(q)
                        val dx=r*(0.5f*cos(v))
                        val dy=r*(0.5f*sin(v))
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.46f)
                        val thick=max(0.5f,r*(0.046f))
                        val col=color(h,s,l,a*(0.99f-k*0.08f))
                        val angle=v
                        val ex=(ny*cos(angle)+nx*sin(angle))*span
                        val ey=(-nx*cos(angle)+ny*sin(angle))*span
                        line(cx-ex,cy-ey,cx+ex,cy+ey,thick*2.0f,col)
                    }
                    26 -> repeat(2){part->
                        val k=part.toFloat()
                        val q=t*3.0f+i*0.38f+k*3.14159f

                        val dx=r*(0.0f)
                        val dy=r*(sin(q)*0.84f)
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.44f)
                        val thick=max(0.5f,r*(0.11f))
                        val col=color(h,s,l,a*(0.91f))
                        val angle=q
                        val ex=(ny*cos(angle)+nx*sin(angle))*span
                        val ey=(-nx*cos(angle)+ny*sin(angle))*span
                        line(cx-ex,cy-ey,cx+ex,cy+ey,thick*2.0f,col)
                    }
                    27 -> repeat(5){part->
                        val k=part.toFloat()
                        val q=t*1.6f+i*0.19f+k*1.2566f

                        val dx=r*(0.54f*cos(q))
                        val dy=r*(0.54f*sin(q))
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.26f+0.09f*sin(t*5.0f+i))
                        val thick=max(0.5f,r*(0.065f))
                        val col=color(h,s,l,a*(1.0f))
                        arc(cx,cy,span,0.0f,360.0f,thick*2.0f,col)
                    }
                    28 -> repeat(1){part->
                        val k=part.toFloat()
                        val q=t*3.6f+i*0.35f

                        val dx=r*(0.0f)
                        val dy=r*(0.6f*sin(q))
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.37f)
                        val thick=max(0.5f,r*(0.19f+0.12f*sin(q)))
                        val col=color(h,s,l,a*(1.0f))
                        val angle=cos(q)*0.67f
                        val ex=(ny*cos(angle)+nx*sin(angle))*span
                        val ey=(-nx*cos(angle)+ny*sin(angle))*span
                        line(cx-ex,cy-ey,cx+ex,cy+ey,thick*2.0f,col)
                    }
                    29 -> repeat(3){part->
                        val k=part.toFloat()
                        val q=t*2.8f+i*0.45f+k*2.0944f

                        val dx=r*(cos(q)*0.42f)
                        val dy=r*(sin(q)*0.42f)
                        val cx=x+ny*dx+nx*dy
                        val cy=y-nx*dx+ny*dy
                        val span=r*(0.7275f)
                        val thick=max(0.5f,r*(0.104f+0.041f*cos(q)))
                        val col=color(h,s,l,a*(1.0f))
                        val angle=q+1.5708f
                        val ex=(ny*cos(angle)+nx*sin(angle))*span
                        val ey=(-nx*cos(angle)+ny*sin(angle))*span
                        line(cx-ex,cy-ey,cx+ex,cy+ey,thick*2.0f,col)
                    }
                }
                px = x
                py = y
                pr = r
            }
        }
    }
}
