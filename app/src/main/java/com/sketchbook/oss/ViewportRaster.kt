package com.sketchbook.oss

import android.graphics.*

/**
 * Very large source images exceed hardware Canvas upload limits. Only project the visible window
 * for display, keeping the full-resolution layer for edits and saves.
 */
internal class ViewportRaster {
    private var pixels: Bitmap? = null
    private var source: Bitmap? = null
    private val last = Matrix()
    private var generation = 0
    private val raster = Canvas()
    private val displayPaint = Paint(0)

    fun reset() {
        pixels = null
        source = null
        raster.setBitmap(null)
    }

    fun draw(
        canvas: Canvas,
        bitmap: Bitmap,
        paint: Paint,
        transform: Matrix,
        inverse: Matrix,
        w: Int,
        h: Int,
    ) {
        if (
            !canvas.isHardwareAccelerated ||
                (bitmap.byteCount <= 80 * 1024 * 1024 &&
                    bitmap.width <= canvas.maximumBitmapWidth &&
                    bitmap.height <= canvas.maximumBitmapHeight)
        ) {
            canvas.drawBitmap(bitmap, 0f, 0f, paint)
            return
        }
        val old = pixels
        val buffer =
            if (old == null || old.width != w || old.height != h) {
                Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
                    pixels = it
                    source = null
                    raster.setBitmap(it)
                }
            } else old
        if (source !== bitmap || generation != bitmap.generationId || last != transform) {
            buffer.eraseColor(Color.TRANSPARENT)
            raster.drawBitmap(bitmap, transform, paint)
            generation = bitmap.generationId
            source = bitmap
            last.set(transform)
        }
        canvas.drawBitmap(buffer, inverse, displayPaint)
    }
}
