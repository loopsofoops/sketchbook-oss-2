package com.sketchbook.oss

import android.graphics.*
import kotlin.math.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class Bench {
    @Test
    fun draw() {
        val b = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val vm = BrushShaderVM()
        for (line in
            ModCoreEngine.DEFAULT_MULTI_BUNDLE_SCRIPT.lines().filter {
                it.contains("mode=\"vm_anim\"")
            }) {
            val code = line.substringAfter("code=\"").substringBefore("\"")
            val id = line.substringAfter("id=\"").substringBefore("\"")
            val ts = TemporalAnimatedStroke(0xff2a80ef.toInt(), 3f, 14f, 3, 45f, code)
            for (i in 0..191) {
                val a = i * 0.23f
                ts.nodes.add(
                    TemporalDabNode(
                        30f + i % 16 * 29,
                        30f + i / 16 * 38,
                        -sin(a),
                        cos(a),
                        10f + i % 4,
                        210,
                        i * 0.35f,
                        cos(a),
                        sin(a),
                        a * 57.29578f,
                        1f,
                        i,
                    )
                )
            }
            val all = listOf(ts)
            val times = LongArray(13)
            for (i in times.indices) {
                b.eraseColor(0)
                val start = System.nanoTime()
                UnifiedBrushRenderer.renderTemporalStrokes(c, all, b, 1.25f + i * 0.0125f, vm)
                times[i] = System.nanoTime() - start
            }
            val pixels = IntArray(512 * 512)
            b.getPixels(pixels, 0, 512, 0, 0, 512, 512)
            val n = pixels.count { it != 0 }
            println("BENCH $id ${times.sorted()[6]/1000} us $n ${pixels.contentHashCode()}")
            check(n > 0)
        }
    }
}
