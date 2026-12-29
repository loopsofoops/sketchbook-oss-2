package com.sketchbook.oss

import kotlin.math.*

/**
 * Midpoint quadratic, sampled by cumulative arc length rather than by raw Bézier parameter. For a
 * quadratic the interpolation error on each subinterval is |A| / (4*n*n). This also subdivides
 * collinear curves with nonuniform parameter speed.
 */
internal class StrokeSampler {
    fun interface Sink {
        fun emit(x: Float, y: Float, tx: Float, ty: Float, pressure: Float)
    }

    private var phase = 0.0
    private var pressure = 1f
    private var initial = true
    private var velocity = 0f

    private fun normalized(raw: Float) =
        if (raw.isFinite() && raw > 0f) raw.coerceIn(.08f, 1f)
        else 1f - (velocity / 85f).coerceIn(0f, .55f)

    fun reset(raw: Float) {
        initial = true
        velocity = 0f
        phase = 0.0
        pressure = normalized(raw)
    }

    fun segment(
        x0: Double,
        y0: Double,
        cx: Double,
        cy: Double,
        x1: Double,
        y1: Double,
        raw: Float,
        brush: SketchBrushItem,
        animated: Boolean,
        sink: Sink,
    ) {
        val dx = x1 - x0
        val dy = y1 - y0
        if (!dx.isFinite() || !dy.isFinite()) return
        val ax = dx - 2 * (cx - x0)
        val ay = dy - 2 * (cy - y0)
        val bx = dx - ax
        val by = dy - ay
        val chord = hypot(dx, dy)
        if (initial) {
            sink.emit(x0.toFloat(), y0.toFloat(), 1f, 0f, pressure)
            initial = false
        }
        if (chord < 1e-6 && abs(ax) + abs(ay) < 1e-6) return
        // Refuse a degenerate inverse pinch matrix before it can create an unbounded dab loop.
        if (chord > 1_000_000.0 || abs(ax) + abs(ay) > 2_000_000.0) return
        velocity = .7f * velocity + .3f * chord.toFloat()
        val endP = normalized(raw)
        val n = ceil(sqrt(hypot(ax, ay) * 8.0)).toInt().coerceIn(1, 2048)
        val floor = if (animated) 4.5 else 1.0
        val scale = brush.size * (brush.spacing / 100f).coerceIn(if (animated) .10f else .03f, 2.5f)
        val light = brush.sizeLightPressure * .01
        val range = (brush.sizeHeavyPressure - brush.sizeLightPressure) * .01
        var px = x0
        var py = y0
        for (step in 1..n) {
            val t = step.toDouble() / n
            val x = x0 + (bx + ax * t) * t
            val y = y0 + (by + ay * t) * t
            val length = hypot(x - px, y - py)
            if (length > 1e-9) {
                val midP = pressure + (endP - pressure) * (step - .5) / n
                val gap = max(floor, scale * (light + range * midP).coerceIn(.1, 1.5))
                val units = length / gap
                var next = 1.0 - phase
                while (next <= units) {
                    val u = (step - 1 + next / units) / n
                    val vx = bx + 2 * ax * u
                    val vy = by + 2 * ay * u
                    val mag = hypot(vx, vy)
                    val tx = if (mag > 1e-8) vx / mag else (x - px) / length
                    val ty = if (mag > 1e-8) vy / mag else (y - py) / length
                    sink.emit(
                        (x0 + (bx + ax * u) * u).toFloat(),
                        (y0 + (by + ay * u) * u).toFloat(),
                        tx.toFloat(),
                        ty.toFloat(),
                        (pressure + (endP - pressure) * u).toFloat(),
                    )
                    next += 1
                }
                phase = (units - next + 1).coerceIn(0.0, .9999999999999999)
            }
            px = x
            py = y
        }
        pressure = endP
    }
}
