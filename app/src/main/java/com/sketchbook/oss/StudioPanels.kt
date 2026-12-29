package com.sketchbook.oss

import android.app.AlertDialog
import android.content.Context
import android.graphics.*
import android.view.*
import android.widget.*
import kotlin.math.*

internal class StudioPanels(private val host: SketchWorkspaceView) {
    private val ctx get() = host.context
    private val doc get() = host.project
    private val book get() = doc.book
    private val prefs = ctx.getSharedPreferences("studio_v2", Context.MODE_PRIVATE)
    var names = prefs.getBoolean("names", false)
    var open = false
    var modalOpen = false
    private var pinned = false

    var tool = 0
    var symmetry = 0
    val copies get() = host.tools.symmetryCopies()

    private val blue = 0xff1677db.toInt()
    private val dark = 0xff374150.toInt()
    private val sheetDark = 0xff333333.toInt()
    private val cardDark = 0xff2b2b2b.toInt()
    private val labels = "e63854 ff7143 f4a522 f7d436 99c231 20aa68 04a99e 00bde7 2277ea 4344ac 8d52df c934ae ed77a0 956047 8d97a7 283449"
        .split(" ").map { Color.parseColor("#$it") }

    private val ink = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND; strokeWidth = 4.2f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private var clipboardLayer: ArtLayer? = null

    private var startY = 0f; private var downX = 0f; private var scroll = 0f; private var lastScroll = 0f
    private var captured = false; private var draggingOpacity = false; private var opacityUndoRecorded = false
    private val opacityTrackRect = RectF(); private val modalRect = RectF()
    private val modalHits = ArrayList<Pair<String, RectF>>()
    private val thumbs = java.util.IdentityHashMap<ArtLayer, Bitmap>()
    private val vm by lazy { BrushShaderVM() }

    private val drawerLeft = 816f; private val drawerTop = 131f; private val drawerW = 264f
    private val headerH = 112f; private val bgRowH = 196f; private val wheelRowH = 148f
    private val rowH get() = if (names) 264f else 224f

    private fun visibleDrawerIndices(): List<Int> {
        val out = ArrayList<Int>(book.layers.size)
        for (i in book.layers.indices.reversed()) {
            val l = book.layers[i]
            val g = if (l.groupId > 0) book.groups.firstOrNull { it.id == l.groupId } else null
            if (g != null && g.collapsed && i != book.index) {
                val topOfGroup = book.layers.indexOfLast { it.groupId == g.id }
                if (i != topOfGroup) continue
            }
            out.add(i)
        }
        return out
    }

    private fun drawerBottomPx(sx: Float): Float = (host.height / sx).coerceAtLeast(900f)
    private fun listViewportH(sx: Float): Float = (drawerBottomPx(sx) - drawerTop - headerH - bgRowH - wheelRowH).coerceAtLeast(180f)
    private fun clamp(sx: Float) {
        val maxScroll = max(0f, visibleDrawerIndices().size * rowH - listViewportH(sx))
        scroll = scroll.coerceIn(0f, maxScroll)
    }

    fun invalidateThumbs() { thumbs.clear(); host.invalidate() }
    fun reset() {
        open = false; modalOpen = false; pinned = false; scroll = 0f; captured = false
        draggingOpacity = false; tool = 0; symmetry = 0
        host.brushAndColorModal.editingPaper = false; invalidateThumbs()
    }
    fun toggle() { if (modalOpen) { modalOpen = false; host.invalidate(); return }; open = !open; captured = false; invalidateThumbs() }
    fun toggleNames() { names = !names; prefs.edit().putBoolean("names", names).apply(); host.showBanner("Layer names " + if (names) "on" else "off"); invalidateThumbs() }
    fun tools() = host.tools.toggleToolsGrid()
    fun guides(c: Canvas, r: RectF, scale: Float) = host.tools.drawCanvasOverlays(c, r, scale)
    fun points(first: PointF, end: PointF): List<PointF> = host.tools.drawStylePoints(first, end)
    fun place(pt: PointF) = host.tools.handleCanvasToolTap(pt)

    private fun thumb(l: ArtLayer, t: Float): Bitmap = thumbs[l] ?: run {
        val ratio = min(1f, 384f / max(doc.width, doc.height))
        val w = max(1, (doc.width * ratio).roundToInt()); val h = max(1, (doc.height * ratio).roundToInt())
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.scale(w.toFloat() / doc.width, h.toFloat() / doc.height)
        Layers.layer(c, doc, l, t, vm)
        val result = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888); result.eraseColor(Color.WHITE)
        val fit = min(184f / w, 184f / h); val dw = w * fit; val dh = h * fit
        Canvas(result).drawBitmap(b, null, RectF((200f - dw) * 0.5f, (200f - dh) * 0.5f, (200f + dw) * 0.5f, (200f + dh) * 0.5f), Paint(Paint.FILTER_BITMAP_FLAG))
        b.recycle(); if (thumbs.size > 28) thumbs.clear(); thumbs[l] = result; result
    }

    fun draw(c: Canvas, sx: Float, t: Float) {
        if (!open && !modalOpen) return
        clamp(sx); val viewBottom = drawerBottomPx(sx)
        if (open) {
            c.save(); c.scale(sx, sx); c.translate(drawerLeft, drawerTop)
            val panelH = (viewBottom - drawerTop).coerceAtLeast(500f)
            ink.color = 0x1c000000; c.drawRect(-6f, 0f, 0f, panelH, ink)
            ink.color = 0xfffafafa.toInt(); c.drawRect(0f, 0f, drawerW, panelH, ink)
            ink.color = 0xffdddddd.toInt(); c.drawLine(0f, 0f, 0f, panelH, ink)

            ink.color = Color.WHITE; c.drawRect(0f, 0f, drawerW, headerH, ink)
            val pinPath = Path().apply { moveTo(0f, 0f); lineTo(56f, 0f); lineTo(0f, 56f); close() }
            ink.color = if (pinned) blue else 0xffe4e4e4.toInt(); c.drawPath(pinPath, ink)
            icon.color = if (pinned) Color.WHITE else 0xff5a5a5a.toInt(); icon.strokeWidth = 2.6f
            c.drawLine(14f, 12f, 26f, 12f, icon); c.drawLine(20f, 12f, 20f, 26f, icon); c.drawLine(13f, 22f, 27f, 22f, icon)
            icon.color = 0xff555555.toInt(); icon.strokeWidth = 5.4f
            c.drawLine(drawerW * 0.5f - 22f, headerH * 0.52f, drawerW * 0.5f + 22f, headerH * 0.52f, icon)
            c.drawLine(drawerW * 0.5f, headerH * 0.52f - 22f, drawerW * 0.5f, headerH * 0.52f + 22f, icon)
            ink.color = 0xffe6e6e6.toInt(); c.drawLine(0f, headerH, drawerW, headerH, ink)

            val listTop = headerH; val listH = listViewportH(sx); val indices = visibleDrawerIndices()
            val bottomAnchorOffset = max(0f, listH - indices.size * rowH)

            c.save(); c.clipRect(0f, listTop, drawerW, listTop + listH)
            var y = listTop + bottomAnchorOffset - scroll
            textPaint.textAlign = Paint.Align.LEFT; textPaint.textSize = 24f
            textPaint.typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)

            for (i in indices) {
                if (y + rowH > listTop && y < listTop + listH) {
                    val l = book.layers[i]; val isActive = (i == book.index)
                    val r = RectF(8f, y + 4f, drawerW - 6f, y + rowH - 4f)
                    val g = if (l.groupId > 0) book.groups.firstOrNull { it.id == l.groupId } else null
                    val isGroupTop = g != null && i == book.layers.indexOfLast { it.groupId == g.id }
                    val thumbTop = if (names) r.top + 34f else r.top + 2f
                    val thumbRect = RectF(r.left + 2f, thumbTop, r.right - 2f, r.bottom - 2f)

                    ink.color = Color.WHITE; c.drawRect(r, ink)
                    ink.alpha = if (l.shown) 255 else 95
                    c.drawBitmap(thumb(l, t), null, thumbRect, ink); ink.alpha = 255
                    if (names) {
                        textPaint.color = dark
                        val title = (if (l.clipping) "↳ " else "") + l.name
                        c.drawText(title.take(textPaint.breakText(title, true, thumbRect.width() - 12f, null)), r.left + 10f, r.top + 26f, textPaint)
                    }
                    icon.strokeWidth = if (isActive) 7f else if (l.label > 0) 5f else 2.5f
                    icon.color = if (isActive) blue else if (l.label > 0) labels[l.label - 1] else 0xffe0e0e0.toInt()
                    c.drawRect(r, icon)

                    if (g != null) {
                        ink.color = blue; c.drawRect(r.right - 8f, r.top, r.right, r.bottom, ink)
                        if (isGroupTop) {
                            val pill = RectF(r.right - 56f, thumbRect.top + 8f, r.right - 12f, thumbRect.top + 48f)
                            ink.color = if (g.collapsed) blue else 0xee333333.toInt()
                            c.drawRoundRect(pill, 8f, 8f, ink)
                            textPaint.color = Color.WHITE; textPaint.textSize = 22f; textPaint.textAlign = Paint.Align.CENTER
                            c.drawText(if (g.collapsed) "▸" else "▾", pill.centerX(), pill.centerY() + 8f, textPaint)
                            textPaint.textAlign = Paint.Align.LEFT; textPaint.textSize = 24f
                        }
                    }
                    drawMiniEye(c, thumbRect.left + 32f, thumbRect.top + 30f, l.shown)
                    if (isActive || l.preserve) drawMiniAlphaLock(c, thumbRect.left + 32f, thumbRect.bottom - 30f, l.preserve)
                    if (l.locked) drawMiniPadlock(c, thumbRect.right - (if (isGroupTop) 76f else 28f), thumbRect.top + 28f, 0xff5a5a5a.toInt())
                    if (l.clipping) {
                        icon.color = blue; icon.strokeWidth = 3.2f
                        val ax = thumbRect.right - 30f; val ay = thumbRect.bottom - 30f
                        c.drawLine(ax - 8f, ay - 10f, ax - 8f, ay + 4f, icon); c.drawLine(ax - 8f, ay + 4f, ax + 8f, ay + 4f, icon)
                        c.drawLine(ax + 2f, ay - 2f, ax + 8f, ay + 4f, icon); c.drawLine(ax + 2f, ay + 10f, ax + 8f, ay + 4f, icon)
                    }
                    if (l.animated()) {
                        ink.color = blue; c.drawCircle(thumbRect.right - 28f, thumbRect.bottom - 28f, 16f, ink)
                        ink.color = Color.WHITE
                        c.drawPath(Path().apply { moveTo(thumbRect.right - 32f, thumbRect.bottom - 35f); lineTo(thumbRect.right - 21f, thumbRect.bottom - 28f); lineTo(thumbRect.right - 32f, thumbRect.bottom - 21f); close() }, ink)
                    }
                }
                y += rowH
            }
            c.restore()

            val bgTop = listTop + listH
            val bgRect = RectF(8f, bgTop + 4f, drawerW - 6f, bgTop + bgRowH - 4f)
            c.save(); c.clipRect(bgRect)
            if (book.paper.visible) { c.translate(bgRect.left, bgRect.top); Papers.draw(c, book.paper, bgRect.width(), bgRect.height(), host.modEngine.resolveUiPalette().paperTint) }
            else c.drawRect(bgRect, Papers.checker)
            c.restore()
            if (book.paper.visible && (!book.paper.custom || book.paper.color == Color.WHITE) && book.paper.pattern == 0) { ink.color = 0xffa6a6a6.toInt(); c.drawRect(bgRect, ink) }
            icon.color = 0xffe0e0e0.toInt(); icon.strokeWidth = 2.2f; c.drawRect(bgRect, icon)
            drawMiniEye(c, bgRect.left + 32f, bgRect.top + 30f, book.paper.visible, onDark = true)
            textPaint.color = 0xff111111.toInt(); textPaint.textSize = 27f; textPaint.textAlign = Paint.Align.CENTER
            textPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            c.drawText("Background", bgRect.centerX(), bgRect.bottom - 28f, textPaint)

            val wheelTop = bgTop + bgRowH
            ink.color = 0xfff5f5f5.toInt(); c.drawRect(0f, wheelTop, drawerW, wheelTop + wheelRowH, ink)
            SketchIcons.drawTopIcon6ColorWheel(c, drawerW * 0.5f, wheelTop + wheelRowH * 0.48f, 152f)
            c.restore()
        }
        if (modalOpen) drawLayerModal(c, sx, viewBottom)
    }

    private fun drawLayerModal(c: Canvas, sx: Float, viewBottom: Float) {
        modalHits.clear(); c.save(); c.scale(sx, sx)
        ink.color = 0x66000000; c.drawRect(0f, 0f, 1080f, viewBottom, ink)
        val mLeft = 128f; val mRight = 952f; val mTop = 124f; val mBot = (viewBottom - 224f).coerceAtLeast(1560f)
        modalRect.set(mLeft, mTop, mRight, mBot); ink.color = sheetDark; c.drawRect(modalRect, ink)

        val l = doc.active
        textPaint.textAlign = Paint.Align.LEFT; textPaint.textSize = 48f; textPaint.color = Color.WHITE
        textPaint.typeface = Typeface.create("sans-serif", Typeface.NORMAL)
        val displayTitle = l.name.take(textPaint.breakText(l.name, true, 680f, null))
        val nameX = mLeft + 54f; val nameY = mTop + 128f
        c.drawText(displayTitle, nameX, nameY, textPaint)
        ink.color = 0xffe53935.toInt(); c.drawRect(nameX, nameY + 10f, nameX + max(120f, textPaint.measureText(displayTitle)), nameY + 15f, ink)
        modalHits.add("MODAL_RENAME" to RectF(nameX - 16f, nameY - 56f, mRight - 50f, nameY + 28f))
        textPaint.textSize = 30f; textPaint.color = 0xffcccccc.toInt(); c.drawText("${book.index + 1} / ${book.layers.size}", nameX, nameY + 62f, textPaint)

        val canPaste = clipboardLayer != null && doc.canAdd(clipboardLayer!!.passes.size) && book.layers.size < 128
        val canMerge = run {
            val lower = book.layers.getOrNull(book.index - 1)
            lower != null && !lower.locked && lower.shown && l.shown && lower.blend == 0 && l.blend == 0 &&
                l.opacity == 100 && lower.opacity == 100 && l.passes.none { it.op != 0 || it.tracks.any { st -> st.isErase } }
        }
        val canDeleteHidden = book.layers.any { !it.shown } && book.layers.count { it.shown } >= 1
        data class ActionItem(val id: String, val label: String, val enabled: Boolean, val active: Boolean = false)
        val actions = listOf(
            ActionItem("ACT_COPY", "Copy", true), ActionItem("ACT_CUT", "Cut", !l.locked),
            ActionItem("ACT_PASTE", "Paste", canPaste), ActionItem("ACT_DUP", "Duplicate", doc.canAdd(l.passes.size) && book.layers.size < 128),
            ActionItem("ACT_CLEAR", "Clear", !l.locked), ActionItem("ACT_MERGE", "Merge", canMerge),
            ActionItem("ACT_DEL_HIDDEN", "Delete Hidden\nLayers", canDeleteHidden), ActionItem("ACT_DELETE", "Delete", book.layers.size > 1),
            ActionItem("ACT_LOCK", if (l.locked) "Unlock Layer" else "Lock Layer", true, l.locked),
            ActionItem("ACT_ALPHA", "Lock\nTransparency", true, l.preserve),
            ActionItem("ACT_ADJUST", "Adjust / FX", !l.locked && l.shown), ActionItem("ACT_CLIP", "Clipping Mask", book.index > 0, l.clipping),
            ActionItem("ACT_GROUP", if (l.groupId > 0) "Ungroup" else "Make Group", true, l.groupId > 0)
        )
        val gridTop = mTop + 236f; val colW = (mRight - mLeft - 44f) / 4f; val cellH = 212f
        for ((idx, act) in actions.withIndex()) {
            val cx = mLeft + 22f + colW * (idx % 4 + 0.5f); val cy = gridTop + (idx / 4) * cellH + 74f
            val tint = if (act.active) 0xff49a2ff.toInt() else if (act.enabled) Color.WHITE else 0xff6e6e6e.toInt()
            drawLayerActionIcon(c, act.id, cx, cy, tint)
            textPaint.textSize = 27f; textPaint.textAlign = Paint.Align.CENTER
            textPaint.color = if (act.active) 0xff49a2ff.toInt() else if (act.enabled) 0xffeaeaea.toInt() else 0xff6e6e6e.toInt()
            act.label.split("\n").forEachIndexed { li, line -> c.drawText(line, cx, cy + 68f + li * 32f, textPaint) }
            if (act.enabled) modalHits.add(act.id to RectF(cx - colW * 0.48f, cy - 66f, cx + colW * 0.48f, cy + 114f))
        }

        val opTop = gridTop + 4 * cellH + 46f
        textPaint.textAlign = Paint.Align.LEFT; textPaint.textSize = 35f; textPaint.color = Color.WHITE; c.drawText("Opacity:", mLeft + 44f, opTop, textPaint)
        textPaint.textAlign = Paint.Align.RIGHT; c.drawText("${l.opacity}", mRight - 44f, opTop, textPaint)
        val trackL = mLeft + 52f; val trackR = mRight - 52f; val trackY = opTop + 76f
        opacityTrackRect.set(trackL - 28f, trackY - 46f, trackR + 28f, trackY + 46f)
        val thumbX = trackL + (trackR - trackL) * (l.opacity / 100f).coerceIn(0f, 1f)
        icon.strokeWidth = 5f; icon.color = 0xff767676.toInt(); c.drawLine(thumbX, trackY, trackR, trackY, icon)
        icon.color = 0xff4d9cf0.toInt(); c.drawLine(trackL, trackY, thumbX, trackY, icon)
        ink.color = Color.WHITE; c.drawCircle(thumbX, trackY, 27f, ink)

        val blendRect = RectF(mLeft + 26f, trackY + 110f, mRight - 26f, trackY + 214f)
        ink.color = cardDark; c.drawRoundRect(blendRect, 14f, 14f, ink)
        drawBlendCirclesIcon(c, blendRect.left + 44f, blendRect.centerY(), Color.WHITE)
        textPaint.textAlign = Paint.Align.LEFT; textPaint.textSize = 34f; textPaint.color = Color.WHITE; c.drawText("Blending", blendRect.left + 102f, blendRect.centerY() + 12f, textPaint)
        textPaint.textAlign = Paint.Align.RIGHT; textPaint.color = 0xffe0e0e0.toInt(); c.drawText(Layers.names[l.blend], blendRect.right - 88f, blendRect.centerY() + 12f, textPaint)
        drawChevronRight(c, blendRect.right - 46f, blendRect.centerY(), Color.WHITE)
        modalHits.add("MODAL_BLENDING" to blendRect)

        val lblRect = RectF(mLeft + 26f, blendRect.bottom + 24f, mRight - 26f, blendRect.bottom + 128f)
        ink.color = cardDark; c.drawRoundRect(lblRect, 14f, 14f, ink)
        icon.color = Color.WHITE; icon.strokeWidth = 3f
        c.drawRoundRect(RectF(lblRect.left + 22f, lblRect.centerY() - 22f, lblRect.left + 66f, lblRect.centerY() + 22f), 6f, 6f, icon)
        val lblDotCol = if (l.label > 0) labels[l.label - 1] else Color.WHITE
        ink.color = lblDotCol; c.drawCircle(lblRect.left + 44f, lblRect.centerY(), 8f, ink)
        textPaint.textAlign = Paint.Align.LEFT; textPaint.color = Color.WHITE; c.drawText("Color Label", lblRect.left + 102f, lblRect.centerY() + 12f, textPaint)
        ink.color = lblDotCol; c.drawCircle(lblRect.right - 108f, lblRect.centerY(), 16f, ink)
        drawChevronRight(c, lblRect.right - 46f, lblRect.centerY(), Color.WHITE)
        modalHits.add("MODAL_LABEL" to lblRect)

        val cy = viewBottom - 128f; val r = 61f
        ink.color = 0xff212121.toInt(); c.drawCircle(291f, cy, r, ink)
        SketchIcons.drawTopIcon6ColorWheel(c, 291f, cy, r * 2.1f)
        modalHits.add("MODAL_TO_COLOR" to RectF(291f - r, cy - r, 291f + r, cy + r))
        ink.color = 0xff212121.toInt(); c.drawCircle(539f, cy, r, ink)
        icon.color = 0xff4595e6.toInt(); icon.strokeWidth = 5f
        c.drawLine(520f, cy - 19f, 558f, cy + 19f, icon); c.drawLine(558f, cy - 19f, 520f, cy + 19f, icon)
        modalHits.add("MODAL_CLOSE" to RectF(539f - r, cy - r, 539f + r, cy + r))
        ink.color = 0xff212121.toInt(); c.drawCircle(787f, cy, r, ink)
        ink.color = 0xff4595e6.toInt()
        c.drawPath(Path().apply { moveTo(787f, cy - 24f); lineTo(774f, cy + 6f); lineTo(800f, cy + 6f); close() }, ink)
        icon.color = 0xff4595e6.toInt(); icon.strokeWidth = 4.2f
        c.drawLine(762f, cy + 16f, 812f, cy + 16f, icon); c.drawCircle(787f, cy + 16f, 5.5f, ink)
        modalHits.add("MODAL_TO_BRUSH" to RectF(787f - r, cy - r, 787f + r, cy + r))
        c.restore()
    }

    fun touch(e: MotionEvent, sx: Float): Boolean {
        val ux = e.x / sx; val uy = e.y / sx
        if (modalOpen) {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    draggingOpacity = false; opacityUndoRecorded = false
                    if (opacityTrackRect.contains(ux, uy)) { draggingOpacity = true; updateOpacityFromTouch(ux); return true }
                    val onBottom = modalHits.any { (it.first.startsWith("MODAL_TO_") || it.first == "MODAL_CLOSE") && it.second.contains(ux, uy) }
                    if (!modalRect.contains(ux, uy) && !onBottom) { modalOpen = false; host.invalidate() }
                    return true
                }
                MotionEvent.ACTION_MOVE -> { if (draggingOpacity) updateOpacityFromTouch(ux); return true }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val wasDrag = draggingOpacity; draggingOpacity = false; opacityUndoRecorded = false
                    if (!wasDrag && e.actionMasked == MotionEvent.ACTION_UP) handleModalTap(ux, uy)
                    return true
                }
            }
            return true
        }

        val x = ux - drawerLeft; val y = uy - drawerTop
        val panelH = (drawerBottomPx(sx) - drawerTop).coerceAtLeast(500f)
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            captured = open && x in 0f..drawerW && y in 0f..panelH
            if (!captured && open && !pinned && !(uy < 131f && ux in 810f..945f)) { open = false; host.invalidate() }
            startY = y; downX = x; lastScroll = scroll
        }
        if (!captured) return false
        if (e.actionMasked == MotionEvent.ACTION_MOVE && y > headerH && y < headerH + listViewportH(sx)) {
            scroll = lastScroll + startY - y; clamp(sx); host.invalidate()
        }
        if (e.actionMasked == MotionEvent.ACTION_CANCEL) captured = false
        if (e.actionMasked == MotionEvent.ACTION_UP) {
            captured = false
            if (abs(y - startY) > 26f || abs(x - downX) > 28f) return true
            host.stopAgents()
            val listTop = headerH; val listH = listViewportH(sx); val bgTop = listTop + listH; val wheelTop = bgTop + bgRowH
            when {
                y <= headerH -> {
                    if (x < 68f && y < 68f) { pinned = !pinned; host.showBanner(if (pinned) "Layers pinned" else "Layers unpinned") }
                    else safe {
                        if (doc.addLayer()) { scroll = 0f; host.markSessionDirty(); RunLog.event("layer add") }
                        else host.showBanner("Layer memory limit")
                    }
                }
                y >= wheelTop -> host.brushAndColorModal.paperMenu()
                y >= bgTop -> {
                    if (x < 78f && y - bgTop < 78f) change("paper visibility") { book.paper.visible = !book.paper.visible }
                    else host.brushAndColorModal.paperMenu()
                }
                else -> {
                    val indices = visibleDrawerIndices()
                    val bottomAnchorOffset = max(0f, listH - indices.size * rowH)
                    val rel = y - listTop - bottomAnchorOffset + scroll
                    val pos = floor(rel / rowH).toInt()
                    if (pos in indices.indices) {
                        val idx = indices[pos]; val l = book.layers[idx]
                        val localY = rel - pos * rowH; val topOff = if (names) 34f else 2f
                        val g = if (l.groupId > 0) book.groups.firstOrNull { it.id == l.groupId } else null
                        val isGroupTop = g != null && idx == book.layers.indexOfLast { it.groupId == g.id }
                        val grpHit = isGroupTop && x > drawerW - 68f && localY in topOff..(topOff + 60f)
                        val eyeHit = x < 78f && localY in topOff..(topOff + 74f)
                        val alphaHit = x < 78f && localY > rowH - 76f
                        when {
                            grpHit -> change("group collapse") { g!!.collapsed = !g.collapsed }
                            eyeHit -> change("visibility") { l.shown = !l.shown }
                            alphaHit && (idx == book.index || l.preserve) -> change("preserve") { l.preserve = !l.preserve }
                            idx == book.index -> { modalOpen = true; host.invalidate() }
                            else -> { doc.select(idx); invalidateThumbs() }
                        }
                    }
                }
            }
            host.invalidate()
        }
        return true
    }

    private fun updateOpacityFromTouch(ux: Float) {
        val left = opacityTrackRect.left + 28f; val right = opacityTrackRect.right - 28f
        val v = (((ux - left) / (right - left)).coerceIn(0f, 1f) * 100f).roundToInt().coerceIn(0, 100)
        if (!opacityUndoRecorded) { opacityUndoRecorded = true; doc.pushUndoSnapshot() }
        doc.active.opacity = v; doc.isDirty = true; host.markSessionDirty(); host.invalidate()
    }

    private fun handleModalTap(ux: Float, uy: Float) {
        val hit = modalHits.lastOrNull { it.second.contains(ux, uy) } ?: return
        val l = doc.active; val at = book.index
        safe {
            when (hit.first) {
                "MODAL_CLOSE" -> modalOpen = false
                "MODAL_TO_COLOR" -> { modalOpen = false; host.popupState = TopPopupState.COLOR_MENU }
                "MODAL_TO_BRUSH" -> { modalOpen = false; host.popupState = TopPopupState.BRUSH_MENU }
                "MODAL_RENAME" -> host.showSimpleInputModal("Rename Layer", l.name) { n -> if (n.isNotBlank()) change("rename") { l.name = n.trim().take(96) } }
                "MODAL_BLENDING" -> AlertDialog.Builder(ctx).setTitle("Blend mode").setSingleChoiceItems(Layers.names, l.blend) { d, m -> change("blend $m") { l.blend = m }; d.dismiss() }.show()
                "MODAL_LABEL" -> label(l)
                "ACT_COPY" -> { clipboardLayer = cloneLayer(l, l.name.take(90)); host.showBanner("Layer copied") }
                "ACT_CUT" -> {
                    clipboardLayer = cloneLayer(l, l.name.take(90))
                    val fresh = blank()
                    change("cut") { l.passes.clear(); l.passes.add(Pass(fresh)); doc.select(at) }
                    host.showBanner("Layer cut to clipboard")
                }
                "ACT_PASTE" -> {
                    val clip = clipboardLayer ?: return@safe
                    if (!doc.canAdd(clip.passes.size) || book.layers.size >= 128) { host.showBanner("Layer memory limit"); return@safe }
                    val pasted = cloneLayer(clip, clip.name.take(88) + " paste")
                    change("paste") { book.layers.add(at + 1, pasted); doc.select(at + 1) }
                }
                "ACT_DUP" -> {
                    if (!doc.canAdd(l.passes.size) || book.layers.size >= 128) { host.showBanner("Layer memory limit"); return@safe }
                    val copy = cloneLayer(l, l.name.take(90) + " copy")
                    change("duplicate") { book.layers.add(at + 1, copy); doc.select(at + 1) }
                }
                "ACT_CLEAR" -> ask("Clear this layer?") { val fresh = blank(); change("clear") { l.passes.clear(); l.passes.add(Pass(fresh)); doc.select(at) } }
                "ACT_MERGE" -> {
                    val lower = book.layers.getOrNull(at - 1)
                    if (lower == null || lower.locked || !lower.shown || !l.shown || lower.blend != 0 || l.blend != 0 || l.opacity != 100 || lower.opacity != 100 || l.passes.any { it.op != 0 || it.tracks.any { st -> st.isErase } })
                        host.showBanner("Merge needs two visible, unlocked normal layers at 100%")
                    else change("merge") { lower.passes.addAll(l.passes); book.layers.removeAt(at); doc.select(at - 1) }
                }
                "ACT_DEL_HIDDEN" -> ask("Delete all hidden layers?") {
                    change("delete_hidden") {
                        val activeRef = doc.active
                        book.layers.removeAll { !it.shown }
                        if (book.layers.isEmpty()) book.layers.add(ArtLayer("Layer 1", passes = mutableListOf(Pass(blank()))))
                        doc.select(book.layers.indexOfFirst { it === activeRef }.takeIf { it >= 0 } ?: book.layers.lastIndex)
                    }
                }
                "ACT_DELETE" -> if (book.layers.size == 1) host.showBanner("Keep one layer") else ask("Delete this layer?") {
                    change("delete") { book.layers.removeAt(at); doc.select(min(at, book.layers.lastIndex)) }
                }
                "ACT_LOCK" -> change("lock") { l.locked = !l.locked }
                "ACT_ALPHA" -> change("preserve") { l.preserve = !l.preserve }
                "ACT_ADJUST" -> adjust()
                "ACT_CLIP" -> if (at > 0) change("clipping") { l.clipping = !l.clipping }
                "ACT_GROUP" -> change("group") {
                    if (l.groupId > 0) {
                        val oldId = l.groupId; l.groupId = 0
                        if (book.layers.none { it.groupId == oldId }) book.groups.removeAll { it.id == oldId }
                    } else {
                        val nextId = (book.groups.maxOfOrNull { it.id } ?: 0) + 1
                        book.groups.add(LayerGroup(nextId, "Group $nextId", collapsed = false))
                        l.groupId = nextId
                        book.layers.getOrNull(at - 1)?.let { prev -> if (prev.groupId == 0) prev.groupId = nextId }
                    }
                }
            }
        }
        host.invalidate()
    }

    private fun cloneLayer(l: ArtLayer, newName: String) = l.copy(
        name = newName,
        passes = l.passes.mapTo(ArrayList()) { p ->
            Pass(p.pixels?.copy(Bitmap.Config.ARGB_8888, true), p.tracks.mapTo(ArrayList()) { it.deepCopy() }, p.op)
        }
    )

    private fun safe(job: () -> Unit) {
        try { job() } catch (e: OutOfMemoryError) { RunLog.error("layer memory", e); host.showBanner("Not enough memory") }
    }
    private fun change(action: String, op: () -> Unit) {
        if (host.isSavingInProgress) return
        host.stopAgents(); doc.pushUndoSnapshot(); op(); doc.isDirty = true
        host.markSessionDirty(); invalidateThumbs()
        RunLog.event("layer $action index=${book.index} count=${book.layers.size}")
    }
    private fun menu(title: String, options: List<String>, choose: (Int) -> Unit) {
        AlertDialog.Builder(ctx).setTitle(title).setItems(options.toTypedArray()) { _, i -> safe { choose(i) } }.show()
    }
    private fun ask(title: String, go: () -> Unit) {
        AlertDialog.Builder(ctx).setMessage(title).setNegativeButton("Cancel", null).setPositiveButton("Continue") { _, _ -> safe(go) }.show()
    }
    private fun label(l: ArtLayer) {
        val box = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
        val d = AlertDialog.Builder(ctx).setTitle("Color Label").setView(ScrollView(ctx).apply { addView(box) }).setNegativeButton("None") { _, _ -> change("label") { l.label = 0 } }.create()
        for (i in labels.indices) {
            val line = LinearLayout(ctx).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(dp(20), 0, dp(12), 0) }
            line.addView(View(ctx).apply { background = android.graphics.drawable.GradientDrawable().apply { setColor(labels[i]); cornerRadius = dp(4).toFloat() } }, dp(20), dp(20))
            val name = TextView(ctx).apply { text = book.labels[i]; textSize = 16f; setTextColor(if (l.label == i + 1) blue else dark); setPadding(dp(14), 0, 0, 0) }
            line.addView(name, LinearLayout.LayoutParams(0, -2, 1f))
            line.setOnClickListener { change("label") { l.label = i + 1 }; d.dismiss() }
            line.addView(TextView(ctx).apply {
                text = "Rename"; setTextColor(blue); gravity = Gravity.CENTER
                setOnClickListener { host.showSimpleInputModal("Label name", book.labels[i]) { v -> if (v.isNotBlank()) change("label rename") { book.labels[i] = v.trim().take(64); name.text = book.labels[i] } } }
            }, dp(76), dp(48))
            box.addView(line)
        }
        d.show()
    }
    fun insertImage(data: ImportResult, name: String) = safe {
        host.stopAgents()
        if (LayerEdits.insert(doc, name, data)) {
            scroll = 0f; open = true; host.markSessionDirty(); invalidateThumbs()
            RunLog.event("layer image ${data.bitmap.width}x${data.bitmap.height}")
            if (data.book != null || data.strokes.isNotEmpty()) host.showBanner("Inserted current frame as an image")
            host.tools.enterTransformMode()
        } else host.showBanner("Layer memory limit")
    }
    private fun adjust() {
        if (doc.active.locked || !doc.active.shown) { host.showBanner("Choose an unlocked visible layer"); return }
        if (!doc.canAdd(doc.active.passes.size)) { host.showBanner("Layer memory limit"); return }
        menu("Adjust / Studio FX", listOf("Studio FX (Liquify, Blur, Halftone, Oil Paint…)") + LayerEdits.filters) { i ->
            if (i == 0) { modalOpen = false; host.fx.openMenu(); return@menu }
            host.stopAgents(); LayerEdits.adjust(doc, i - 1, host.brushAndColorModal.colorState.currentColor)
            host.markSessionDirty(); invalidateThumbs(); RunLog.event("layer adjustment ${i - 1}")
        }
    }
    private fun dp(n: Int) = (n * ctx.resources.displayMetrics.density).roundToInt()
    private fun blank() = Bitmap.createBitmap(doc.width, doc.height, Bitmap.Config.ARGB_8888)

    private fun drawMiniEye(c: Canvas, x: Float, y: Float, on: Boolean, onDark: Boolean = false) {
        val col = if (onDark) Color.WHITE else if (on) 0xff4a4a4a.toInt() else 0xff9e9e9e.toInt()
        icon.color = col; icon.strokeWidth = 3.2f
        c.drawPath(Path().apply { moveTo(x - 19f, y); quadTo(x, y - 22f, x + 19f, y); quadTo(x, y + 22f, x - 19f, y) }, icon)
        ink.color = col; c.drawCircle(x, y, 5.5f, ink)
        if (!on) c.drawLine(x - 17f, y - 15f, x + 17f, y + 15f, icon)
    }
    private fun drawMiniAlphaLock(c: Canvas, x: Float, y: Float, on: Boolean) {
        val r = 16f; val col = if (on) blue else 0xff5a5a5a.toInt()
        ink.color = Color.WHITE; c.drawCircle(x, y, r + 3f, ink)
        c.save(); c.clipPath(Path().apply { addCircle(x, y, r, Path.Direction.CW) })
        for (j in 0..1) for (i in 0..1) { ink.color = if ((i + j) % 2 == 0) col else Color.WHITE; c.drawRect(x - r + i * r, y - r + j * r, x + i * r, y + j * r, ink) }
        c.restore(); icon.color = col; icon.strokeWidth = 2.6f; c.drawCircle(x, y, r, icon)
    }
    private fun drawMiniPadlock(c: Canvas, x: Float, y: Float, col: Int) {
        ink.color = col; icon.color = col; icon.strokeWidth = 3f
        c.drawRoundRect(RectF(x - 10f, y - 2f, x + 10f, y + 13f), 3f, 3f, ink)
        c.drawArc(RectF(x - 7f, y - 12f, x + 7f, y + 4f), 180f, 180f, false, icon)
    }
    private fun drawBlendCirclesIcon(c: Canvas, cx: Float, cy: Float, col: Int) {
        icon.color = col; icon.strokeWidth = 3f; c.drawCircle(cx - 10f, cy, 14f, icon)
        ink.color = col; c.drawCircle(cx + 10f, cy, 14f, ink)
    }
    private fun drawChevronRight(c: Canvas, cx: Float, cy: Float, col: Int) {
        icon.color = col; icon.strokeWidth = 4.2f
        c.drawLine(cx - 9f, cy - 16f, cx + 9f, cy, icon); c.drawLine(cx + 9f, cy, cx - 9f, cy + 16f, icon)
    }
    private fun drawLayerActionIcon(c: Canvas, id: String, cx: Float, cy: Float, col: Int) {
        icon.color = col; ink.color = col; icon.strokeWidth = 3.8f
        when (id) {
            "ACT_COPY" -> {
                icon.pathEffect = DashPathEffect(floatArrayOf(6f, 5f), 0f)
                c.drawRect(cx - 26f, cy - 26f, cx + 10f, cy + 8f, icon)
                c.drawRect(cx - 12f, cy - 12f, cx + 22f, cy + 22f, icon); icon.pathEffect = null
                ink.color = col; c.drawCircle(cx + 34f, cy + 6f, 11f, ink)
                icon.color = sheetDark; icon.strokeWidth = 3f
                c.drawLine(cx + 28f, cy + 6f, cx + 40f, cy + 6f, icon); c.drawLine(cx + 34f, cy, cx + 34f, cy + 12f, icon)
            }
            "ACT_CUT" -> {
                c.drawCircle(cx - 14f, cy + 16f, 9f, icon); c.drawCircle(cx + 14f, cy + 16f, 9f, icon)
                c.drawLine(cx - 8f, cy + 9f, cx + 16f, cy - 22f, icon); c.drawLine(cx + 8f, cy + 9f, cx - 16f, cy - 22f, icon)
            }
            "ACT_PASTE" -> {
                c.drawRoundRect(RectF(cx - 19f, cy - 18f, cx + 19f, cy + 24f), 4f, 4f, icon)
                c.drawRoundRect(RectF(cx - 9f, cy - 25f, cx + 9f, cy - 13f), 3f, 3f, icon)
                c.drawLine(cx - 9f, cy, cx + 9f, cy, icon); c.drawLine(cx - 9f, cy + 10f, cx + 9f, cy + 10f, icon)
            }
            "ACT_DUP" -> {
                c.drawRect(cx - 20f, cy - 24f, cx + 10f, cy + 12f, icon)
                ink.color = sheetDark; c.drawRect(cx - 8f, cy - 12f, cx + 22f, cy + 24f, ink)
                c.drawRect(cx - 8f, cy - 12f, cx + 22f, cy + 24f, icon)
            }
            "ACT_CLEAR" -> { c.drawRect(cx - 20f, cy - 18f, cx + 6f, cy + 14f, icon); c.drawRect(cx - 2f, cy - 10f, cx + 24f, cy + 24f, ink) }
            "ACT_MERGE" -> {
                c.drawRect(cx - 20f, cy - 24f, cx + 10f, cy + 12f, icon)
                c.drawLine(cx - 5f, cy - 10f, cx - 5f, cy + 18f, icon)
                c.drawLine(cx - 14f, cy + 9f, cx - 5f, cy + 18f, icon); c.drawLine(cx + 4f, cy + 9f, cx - 5f, cy + 18f, icon)
                ink.color = col; c.drawCircle(cx + 30f, cy + 4f, 11f, ink)
                icon.color = sheetDark; icon.strokeWidth = 3f
                c.drawLine(cx + 24f, cy + 4f, cx + 36f, cy + 4f, icon); c.drawLine(cx + 30f, cy - 2f, cx + 30f, cy + 10f, icon)
            }
            "ACT_DEL_HIDDEN" -> { SketchIcons.drawTrashIcon(c, cx, cy + 4f, 44f, col); icon.color = col; icon.strokeWidth = 3.6f; c.drawLine(cx - 16f, cy - 22f, cx + 16f, cy + 16f, icon) }
            "ACT_DELETE" -> SketchIcons.drawTrashIcon(c, cx, cy + 2f, 46f, col)
            "ACT_LOCK" -> { c.drawRoundRect(RectF(cx - 17f, cy - 4f, cx + 17f, cy + 24f), 4f, 4f, ink); c.drawArc(RectF(cx - 12f, cy - 26f, cx + 12f, cy + 4f), 180f, 180f, false, icon) }
            "ACT_ALPHA" -> {
                val r = 24f; c.save(); c.clipPath(Path().apply { addCircle(cx, cy, r, Path.Direction.CW) })
                for (j in 0..3) for (i in 0..3) if ((i + j) % 2 == 0) { ink.color = col; c.drawRect(cx - r + i * 12f, cy - r + j * 12f, cx - r + (i + 1) * 12f, cy - r + (j + 1) * 12f, ink) }
                c.restore(); icon.color = col; icon.strokeWidth = 3.2f; c.drawCircle(cx, cy, r, icon)
            }
            "ACT_ADJUST" -> {
                c.drawRect(cx - 24f, cy - 24f, cx + 22f, cy + 6f, icon)
                c.drawPath(Path().apply { moveTo(cx - 24f, cy + 6f); lineTo(cx - 8f, cy - 10f); lineTo(cx + 4f, cy + 2f); lineTo(cx + 12f, cy - 6f); lineTo(cx + 22f, cy + 6f); close() }, ink)
                c.drawLine(cx - 26f, cy + 20f, cx + 24f, cy + 20f, icon); c.drawCircle(cx - 4f, cy + 20f, 6f, ink)
                ink.color = col; c.drawCircle(cx + 36f, cy - 12f, 11f, ink); drawChevronRight(c, cx + 36f, cy - 12f, sheetDark)
            }
            "ACT_CLIP" -> {
                icon.strokeWidth = 5f; c.drawLine(cx - 12f, cy - 22f, cx + 14f, cy - 22f, icon); c.drawLine(cx + 14f, cy - 22f, cx + 14f, cy + 22f, icon)
                c.drawLine(cx + 2f, cy + 10f, cx + 14f, cy + 22f, icon); c.drawLine(cx + 26f, cy + 10f, cx + 14f, cy + 22f, icon)
            }
            "ACT_GROUP" -> c.drawPath(Path().apply {
                moveTo(cx - 26f, cy - 16f); lineTo(cx - 6f, cy - 16f); lineTo(cx, cy - 9f); lineTo(cx + 26f, cy - 9f); lineTo(cx + 26f, cy + 20f); lineTo(cx - 26f, cy + 20f); close()
            }, icon)
        }
    }
}
