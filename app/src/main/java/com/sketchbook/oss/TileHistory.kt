package com.sketchbook.oss

import android.graphics.*
import kotlin.math.*

/** One writer, on the workspace thread. All bounds are in layer pixels, before the write. */
internal class TileHistory(private val project: SketchProjectState) {
    private companion object {
        const val SIDE = 256
    }

    private class Tile(val bounds: Rect, val pixels: Bitmap)

    private class Change(var book:Book, tileCount: Int) {
        var target:Bitmap?=null
        val captured = BooleanArray(tileCount)
        val tiles = ArrayList<Tile>()
        var bytes = 0L
    }

    private val undo = ArrayDeque<Change>()
    private val redo = ArrayDeque<Change>()
    private var recording: Change? = null
    private var bytes = 0L
    private val cap = (Runtime.getRuntime().maxMemory() / 4).coerceIn(32L shl 20, 144L shl 20)
    private val src = Paint(0).apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC) }
    private val area = Rect()
    private val copier = Canvas()
    private var scratch: Bitmap? = null
    var lost = false
        private set

    fun canUndo() = undo.isNotEmpty()

    fun canRedo() = redo.isNotEmpty()

    internal fun sizeBytes() = bytes

    private fun discard(change: Change) {
        bytes -= change.bytes
        for (tile in change.tiles) tile.pixels.recycle()
    }

    fun clear() {
        recording = null
        while (undo.isNotEmpty()) discard(undo.removeFirst())
        while (redo.isNotEmpty()) discard(redo.removeFirst())
        scratch?.recycle()
        scratch = null
    }

    fun begin() {
        lost = false
        while (redo.isNotEmpty()) discard(redo.removeLast())
        val b = project.ensureCanvasBitmap()
        // Only the newly appended stroke may be edited. Earlier nodes are immutable.
        val change =
            Change(
                project.book.snapshot(),
                ((b.width + 255) / SIDE) * ((b.height + 255) / SIDE),
            )
        undo.addLast(change)
        recording = change
        while (undo.size > 96) discard(undo.removeFirst())
        // Bound the extra bitmaps held only by old layer operations.
        val seen=HashSet<Bitmap>()
        var total=0L
        for(i in undo.lastIndex downTo 0){
            for(layer in undo[i].book.layers)for(pass in layer.passes)
                pass.pixels?.let{if(seen.add(it))total+=it.allocationByteCount}
            if(total>maxOf(256L shl 20,project.book.bytes()+(64L shl 20))){
                repeat(i+1){discard(undo.removeFirst())}
                break
            }
        }
    }

    fun disc(x: Float, y: Float, r: Float) = touch(x - r, y - r, x + r, y + r)

    fun line(x: Float, y: Float, u: Float, v: Float, pad: Float) =
        touch(min(x, u) - pad, min(y, v) - pad, max(x, u) + pad, max(y, v) + pad)

    fun touch(left: Float, top: Float, right: Float, bottom: Float) {
        val change = recording ?: return
        val b = project.canvasBitmap ?: return
        change.target=b
        val w = b.width
        val h = b.height
        if (right < -2f || bottom < -2f || left >= w + 2f || top >= h + 2f) return
        val cols = (w + 255) / SIDE
        val x0 = (left - 2f).toInt().coerceIn(0, w - 1) / SIDE
        val y0 = (top - 2f).toInt().coerceIn(0, h - 1) / SIDE
        val x1 = (right + 2f).toInt().coerceIn(0, w - 1) / SIDE
        val y1 = (bottom + 2f).toInt().coerceIn(0, h - 1) / SIDE
        try {
            for (ty in y0..y1) for (tx in x0..x1) {
                val index = ty * cols + tx
                if (change.captured[index]) continue
                val box =
                    Rect(tx * SIDE, ty * SIDE, min(w, (tx + 1) * SIDE), min(h, (ty + 1) * SIDE))
                val cost = 4L * box.width() * box.height()
                while (bytes + cost > cap && undo.size > 1) discard(undo.removeFirst())
                // Never restore an incomplete step, or apply earlier deltas across a gap.
                if (bytes + cost > cap) {
                    clear()
                    lost = true
                    return
                }
                val pixels = Bitmap.createBitmap(box.width(), box.height(), Bitmap.Config.ARGB_8888)
                area.set(0, 0, box.width(), box.height())
                copy(b, box, pixels, area)
                change.tiles.add(Tile(box, pixels))
                bytes += cost
                change.bytes += cost
                change.captured[index] = true
            }
        } catch (_: OutOfMemoryError) {
            clear()
            lost = true
        }
    }

    private fun copy(from: Bitmap, a: Rect, to: Bitmap, z: Rect) {
        copier.setBitmap(to)
        try {
            copier.drawBitmap(from, a, z, src)
        } finally {
            copier.setBitmap(null)
        }
    }

    fun move(back: Boolean): Boolean {
        val from = if (back) undo else redo
        val to = if (back) redo else undo
        val change = from.lastOrNull() ?: return false
        val b = change.target
        val current = project.book.snapshot()
        if (change.tiles.isNotEmpty() && scratch == null) {
            scratch =
                try {
                    Bitmap.createBitmap(SIDE, SIDE, Bitmap.Config.ARGB_8888)
                } catch (_: OutOfMemoryError) {
                    return false
                }
        }
        recording = null
        if(b!=null)for (tile in change.tiles) {
            area.set(0, 0, tile.bounds.width(), tile.bounds.height())
            val swap = checkNotNull(scratch)
            copy(b, tile.bounds, swap, area)
            copy(tile.pixels, area, b, tile.bounds)
            copy(swap, area, tile.pixels, area)
        }
        project.book=change.book
        change.book=current
        to.addLast(from.removeLast())
        project.isDirty = true
        return true
    }
}
