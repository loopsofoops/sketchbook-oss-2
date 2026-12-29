package com.sketchbook.oss

import android.content.Context
import android.graphics.*
import android.view.MotionEvent
import kotlin.math.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.*
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EngineTest {
    private fun pixels(b: Bitmap) =
        IntArray(b.width * b.height).also { b.getPixels(it, 0, b.width, 0, 0, b.width, b.height) }

    private val codes =
        ModCoreEngine.DEFAULT_MULTI_BUNDLE_SCRIPT.lines()
            .filter { it.contains("mode=\"vm_anim\"") }
            .map { it.substringAfter("code=\"").substringBefore("\"") }
    private val ctx
        get() = RuntimeEnvironment.getApplication() as Context

    @Test
    fun programs() {
        val m = ModCoreEngine(ctx) {}
        check(codes.size == 8)
        check(
            m.getInjectedModBrushes().count {
                it.modMode == "vm_anim" && MotionPrograms.lookup(it.modParams["code"]!!) > 0
            } == 8
        )
        val vm = BrushShaderVM()
        val a = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val b = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val batch = GpuShapeBatcher(4096)
        var vertices = 0
        batch.onFlushCallback = { vertices += it.vertexCount }
        for ((id, code) in codes.withIndex()) {
            val ts = TemporalAnimatedStroke(0xff2a80ef.toInt(), 3f, 14f, 3, 45f, code)
            check(ts.kernel == id + 1)
            for (i in 0..191) {
                val z = i * .23f
                ts.nodes.add(
                    TemporalDabNode(
                        30f + i % 16 * 29,
                        30f + i / 16 * 38,
                        -sin(z),
                        cos(z),
                        10f + i % 4,
                        210,
                        i * .35f,
                        cos(z),
                        sin(z),
                        z * 57.29578f,
                        1f,
                        i,
                    )
                )
            }
            val general = ts.copy(vmCode = code + " ")
            check(general.kernel == -1)
            var worst = 0.0
            for (t in listOf(0f, .7f, 1.4f, 13.1f)) {
                a.eraseColor(0)
                b.eraseColor(0)
                UnifiedBrushRenderer.renderTemporalStrokes(Canvas(a), listOf(ts), a, t, vm)
                UnifiedBrushRenderer.renderTemporalStrokes(Canvas(b), listOf(general), b, t, vm)
                val p = pixels(a)
                val q = pixels(b)
                var diff = 0L
                var ink = 0L
                for (i in p.indices) {
                    val x = p[i] ushr 24
                    val y = q[i] ushr 24
                    diff += abs(x - y)
                    ink += y
                }
                check(ink > 0)
                worst = max(worst, diff.toDouble() / ink)
                vertices = 0
                UnifiedBrushRenderer.renderTemporalStrokesGpu(batch, listOf(ts), a, t, vm)
                check(vertices > 0 && vertices % 3 == 0)
            }
            println("BRUSH ${id+1} alpha delta $worst")
            check(worst < .04)
        }
    }

    @Test
    fun history() {
        val p = SketchProjectState(width = 1025, height = 780)
        val b = p.ensureCanvasBitmap()
        b.eraseColor(0x3388aaff)
        val before = pixels(b)
        p.pushUndoSnapshot()
        p.history.disc(255f, 255f, 12f)
        val paint = Paint(1).apply { color = 0xaaefb203.toInt() }
        p.raster().drawCircle(255f, 255f, 12f, paint)
        p.history.disc(255f, 255f, 2f)
        check(p.history.sizeBytes() == 1048576L)
        p.history.disc(1024f, 779f, 13f)
        p.raster().drawCircle(1024f, 779f, 13f, paint)
        val after = pixels(b)
        check(!after.contentEquals(before))
        val total = p.history.sizeBytes()
        p.pushUndoSnapshot()
        p.temporalStrokes.add(TemporalAnimatedStroke(Color.RED, 1f, 2f, 3, 4f))
        check(p.history.sizeBytes() == total)
        repeat(3) {
            check(p.undo() && p.temporalStrokes.isEmpty())
            check(p.undo() && pixels(b).contentEquals(before))
            check(p.redo() && pixels(b).contentEquals(after))
            check(p.redo() && p.temporalStrokes.size == 1)
        }
        check(p.undo())
        p.pushUndoSnapshot()
        check(!p.canRedo())
    }

    @Test
    fun raster() {
        val p = SketchProjectState(width = 800, height = 600)
        val b = p.ensureCanvasBitmap()
        val mods = ModCoreEngine(ctx) {}.getInjectedModBrushes()
        val custom =
            SketchBrushItem(
                "test",
                "test",
                BrushIconStyle.TECHNICAL_PEN,
                modParams =
                    mapOf(
                        "code" to
                            "circle(310, 0, 50); line(-200, -200, 340, 170, 4); poly(5, -100, 10, 38); oval(70, 200, 40, 12); arc(0, 0, 45); hline(3); ribbon(2);"
                    ),
            )
        for (brush in
            DefaultBrushCatalog.createDefaultSets().flatMap { it.brushes } + mods + custom) {
            b.eraseColor(0x77777777)
            val before = pixels(b)
            p.pushUndoSnapshot()
            val pts = mutableListOf<PointF>()
            val carry = intArrayOf(Color.RED)
            for (i in 0..192) UnifiedBrushRenderer.renderSingleDab(
                p.raster(),
                brush,
                256f + i,
                256f,
                20f,
                1f,
                Color.BLUE,
                false,
                i,
                false,
                pts,
                b,
                carry,
                p.history,
            )
            val after = pixels(b)
            check(p.undo() && pixels(b).contentEquals(before)) { brush.id }
            check(p.redo() && pixels(b).contentEquals(after)) { brush.id }
        }
    }

    @Test
    fun curve() {
        val brush =
            SketchBrushItem("test", "test", BrushIconStyle.TECHNICAL_PEN, size = 10f, spacing = 10f)
        val sampler = StrokeSampler()
        val points = mutableListOf<PointF>()
        val sink =
            StrokeSampler.Sink { x, y, u, v, p ->
                check(abs(hypot(u, v) - 1) < .0001 && p in .08f..1f)
                points.add(PointF(x, y))
            }
        sampler.reset(1f)
        sampler.segment(0.0, 0.0, 0.0, 100.0, 100.0, 100.0, 1f, brush, false, sink)
        check(points.size == 163)
        for (i in 1 until points.size) check(
            abs(hypot(points[i].x - points[i - 1].x, points[i].y - points[i - 1].y) - 1) < .05
        )
    }

    @Test
    fun workspace() {
        val cb =
            java.lang.reflect.Proxy.newProxyInstance(
                javaClass.classLoader,
                arrayOf(SketchWorkspaceView.HostCallbacks::class.java),
            ) { _, _, _ ->
                null
            } as SketchWorkspaceView.HostCallbacks
        val v = SketchWorkspaceView(ctx, cb)
        v.layout(0, 0, 1080, 2408)
        val c = Canvas(Bitmap.createBitmap(1080, 2408, Bitmap.Config.ARGB_8888))
        v.draw(c)
        val before = pixels(v.project.ensureCanvasBitmap())
        fun send(t: Long, action: Int, x: Float, y: Float) {
            val e = MotionEvent.obtain(20, t, action, x, y, 0)
            if (action == 2) e.addBatch(t + 4, x + 2f, y + 2f, 1f, 1f, 0)
            v.onTouchEvent(e)
            e.recycle()
        }
        send(20, 0, 450f, 800f)
        send(48, 2, 485f, 895f)
        send(70, 2, 520f, 920f)
        send(84, 1, 585f, 960f)
        v.draw(c)
        check(v.project.canUndo())
        check(
            !pixels(v.project.ensureCanvasBitmap()).contentEquals(before) ||
                v.project.hasAnimatedStrokes()
        )
        check(v.project.undo() && pixels(v.project.ensureCanvasBitmap()).contentEquals(before))
    }

    @Test
    fun clipped() {
        val b = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val vm = BrushShaderVM()
        for (code in codes + listOf("", "circle(650, 0, r);")) {
            val ts = TemporalAnimatedStroke(Color.RED, 3f, -15f, 3, 45f, code)
            for (i in 0..96) {
                val x = if (i in 32..63) -410f else 261f
                ts.nodes.add(TemporalDabNode(x, 210f + i, 0f, 1f, 17f, 218, .35f * i, dabIndex = i))
            }
            b.eraseColor(0)
            UnifiedBrushRenderer.renderTemporalStrokes(c, listOf(ts), b, 1f, vm)
            val full = pixels(b)
            val small = Bitmap.createBitmap(512, 512, Bitmap.Config.ARGB_8888)
            val cropped = Canvas(small)
            cropped.clipRect(200, 180, 300, 340)
            UnifiedBrushRenderer.renderTemporalStrokes(cropped, listOf(ts), b, 1f, vm)
            val sub = pixels(small)
            // Compare with culling disabled under the same Skia clip to isolate the spatial index.
            for (block in ts.nodes.blocks) {
                block.left = -9999f
                block.right = 9999f
                block.top = -9999f
                block.bottom = 9999f
            }
            small.eraseColor(0)
            UnifiedBrushRenderer.renderTemporalStrokes(cropped, listOf(ts), b, 1f, vm)
            check(sub.contentEquals(pixels(small))) { "clipping changed mode ${ts.kernel}" }
        }
    }

    @Test
    fun export() {
        val p = SketchProjectState(width = 240, height = 200)
        val bitmap = p.ensureCanvasBitmap()
        val rng = java.util.Random(128)
        val data = IntArray(48000) { rng.nextInt() or -0x1000000 }
        bitmap.setPixels(data, 0, 240, 0, 0, 240, 200)
        val t = TemporalAnimatedStroke(Color.RED, 3f, 14f, 3, 45f, codes[3])
        for (i in 0..80) t.nodes.add(
            TemporalDabNode(i * 3f, 100f, 0f, 1f, 21f, 240, .35f * i, dabIndex = i)
        )
        p.temporalStrokes.add(t)
        val target = java.io.File.createTempFile("motion-test-", ".gif", ctx.cacheDir)
        ProjectStorageManager.writeGif(
            target,
            240,
            200,
            10,
            5,
            bitmap,
            p.temporalStrokes,
            Color.WHITE,
            0f,
            20,
        ) { _, _ ->
        }
        check(target.length() > 10000)
        val optionalDir = System.getProperty("sketchbook.test.output")?.let { java.io.File(it) }
        if (optionalDir != null) target.copyTo(java.io.File(optionalDir, "test.gif"), true)
        // Android's compile classpath excludes java.desktop. Exercise the JDK decoder at runtime.
        val io=Class.forName("javax.imageio.ImageIO")
        val reader=Class.forName("javax.imageio.ImageReader")
        val input=io.getMethod("createImageInputStream",Any::class.java).invoke(null,target)
        (input as java.io.Closeable).use {
            val gif=(io.getMethod("getImageReaders",Any::class.java).invoke(null,input) as Iterator<*>).next()
            try {
                reader.getMethod("setInput",Any::class.java).invoke(gif,input)
                check(reader.getMethod("getNumImages",Boolean::class.javaPrimitiveType).invoke(gif,true)==10)
                repeat(10){ i ->
                    val img=reader.getMethod("read",Int::class.javaPrimitiveType).invoke(gif,i)
                    check(img.javaClass.getMethod("getWidth").invoke(img)==240)
                }
            } finally { reader.getMethod("dispose").invoke(gif) }
        }
        target.delete()
        val out = java.io.ByteArrayOutputStream()
        ProjectStorageManager.writeSketchbookTiff(bitmap, out, 240, 200)
        val bytes = out.toByteArray()
        check(bytes.size > 240 * 200 * 4)
        if (optionalDir != null) java.io.File(optionalDir, "test.tif").writeBytes(bytes)
    }

    @Test
    fun longHistory() {
        val p = SketchProjectState(width = 4096, height = 4096)
        val b = p.ensureCanvasBitmap()
        p.pushUndoSnapshot()
        for (i in 0 until 2000) p.history.disc(256f, 256f, 14f)
        check(p.history.sizeBytes() == 1048576L)
        check(p.undo())
        p.pushUndoSnapshot()
        val ts = TemporalAnimatedStroke(Color.BLUE, 2f, 5f, 1, 20f, codes[2])
        repeat(4000) { i ->
            ts.nodes.add(
                TemporalDabNode(i.toFloat(), 700f, 0f, 1f, 17f, 220, i * .35f, dabIndex = i)
            )
        }
        p.temporalStrokes.add(ts)
        check(p.history.sizeBytes() == 0L)
        check(p.undo() && p.redo() && p.temporalStrokes.single().nodes.size == 4000)
        p.releaseAll()
        check(b.isRecycled)
    }
}
