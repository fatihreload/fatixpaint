package com.fatih.fatixpaint.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import java.util.UUID
import kotlin.math.roundToInt

enum class Tool(val label: String, val paints: Boolean) {
    PENCIL("Pencil", true),
    PEN("Pen", true),
    BRUSH("Brush", true),
    AIRBRUSH("Airbrush", true),
    MARKER("Marker", true),
    ERASER("Eraser", true),
    FILL("Fill", false),
    PICKER("Picker", false),
    LINE("Line", true),
    RECT("Rectangle", true),
    ELLIPSE("Ellipse", true),
    TEXT("Text", false),
    SEL_RECT("Select ▭", false),
    SEL_ELLIPSE("Select ◯", false),
    LASSO("Lasso", false);

    val isShape: Boolean get() = this == LINE || this == RECT || this == ELLIPSE
    val isSelect: Boolean get() = this == SEL_RECT || this == SEL_ELLIPSE || this == LASSO
}

enum class BlendMode(val label: String, val mode: PorterDuff.Mode?) {
    NORMAL("Normal", null),
    MULTIPLY("Multiply", PorterDuff.Mode.MULTIPLY),
    SCREEN("Screen", PorterDuff.Mode.SCREEN),
    OVERLAY("Overlay", PorterDuff.Mode.OVERLAY),
    DARKEN("Darken", PorterDuff.Mode.DARKEN),
    LIGHTEN("Lighten", PorterDuff.Mode.LIGHTEN),
    ADD("Add", PorterDuff.Mode.ADD)
}

class PaintLayer(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var bitmap: Bitmap,
    var visible: Boolean = true,
    var opacity: Float = 1f,
    var locked: Boolean = false,
    /** true if the bitmap holds (or may hold) drawing; animation cels that were never drawn stay false */
    var touched: Boolean = true,
    var blend: BlendMode = BlendMode.NORMAL,
    /** ALPHA_8 layer mask (255 = visible). Only in drawing projects. */
    var mask: Bitmap? = null,
    /** clip to the nearest non-clipped layer below */
    var clip: Boolean = false,
    var alphaLock: Boolean = false
) {
    fun deepCopy(newId: Boolean = false): PaintLayer = PaintLayer(
        id = if (newId) UUID.randomUUID().toString() else id,
        name = name,
        bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, true),
        visible = visible,
        opacity = opacity,
        locked = locked,
        touched = touched,
        blend = blend,
        mask = mask?.copy(Bitmap.Config.ALPHA_8, true),
        clip = clip,
        alphaLock = alphaLock
    )

    val usesAdvancedFlags: Boolean get() = blend != BlendMode.NORMAL || mask != null || clip || alphaLock
}

/** Composites layers with blend modes, masks and clipping. */
object LayerRender {
    private val xfers = HashMap<BlendMode, PorterDuffXfermode>()

    fun xfer(b: BlendMode): PorterDuffXfermode? {
        val m = b.mode ?: return null
        return synchronized(xfers) { xfers.getOrPut(b) { PorterDuffXfermode(m) } }
    }

    class Scratch(private val w: Int, private val h: Int) {
        private var a0: Bitmap? = null
        private var b0: Bitmap? = null
        fun a(): Bitmap = a0 ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { a0 = it }
        fun b(): Bitmap = b0 ?: Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { b0 = it }
        fun recycle() { a0?.recycle(); b0?.recycle(); a0 = null; b0 = null }
    }

    /** [after] runs after each drawn layer (used for live stroke / floating selection previews). */
    fun draw(
        c: Canvas, layers: List<PaintLayer>, bitmapOf: (PaintLayer) -> Bitmap?, scratch: Scratch,
        filter: Boolean, after: ((PaintLayer) -> Unit)? = null
    ) {
        val paint = Paint()
        val maskPaint = Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }
        var base: PaintLayer? = null
        var baseBmp: Bitmap? = null
        var baseVisible = false
        for (l in layers) {
            val bmp = bitmapOf(l)
            if (!l.clip) {
                base = l
                baseBmp = bmp
                baseVisible = l.visible && bmp != null
            }
            if (!l.visible || bmp == null) continue
            if (l.clip && !baseVisible) continue
            var eff: Bitmap = bmp
            val bb = baseBmp
            val clipBase = l.clip && bb != null && base != null
            if (l.mask != null || clipBase) {
                val sa = scratch.a()
                sa.eraseColor(0)
                val sc = Canvas(sa)
                sc.drawBitmap(bmp, 0f, 0f, null)
                l.mask?.let { sc.drawBitmap(it, 0f, 0f, maskPaint) }
                if (clipBase && bb != null && base != null) {
                    val bm = base.mask
                    val src: Bitmap = if (bm != null) {
                        val sb = scratch.b()
                        sb.eraseColor(0)
                        val c2 = Canvas(sb)
                        c2.drawBitmap(bb, 0f, 0f, null)
                        c2.drawBitmap(bm, 0f, 0f, maskPaint)
                        sb
                    } else bb
                    sc.drawBitmap(src, 0f, 0f, maskPaint)
                }
                eff = sa
            }
            paint.alpha = (l.opacity * 255f).roundToInt().coerceIn(0, 255)
            paint.xfermode = xfer(l.blend)
            paint.isFilterBitmap = filter
            c.drawBitmap(eff, 0f, 0f, paint)
            after?.invoke(l)
        }
    }
}

class PaintDocument(
    val width: Int,
    val height: Int,
    var background: Int,
    val layers: MutableList<PaintLayer>,
    var activeLayer: Int = 0,
    var backgroundBitmap: Bitmap? = null
) {
    fun snapshot(): PaintDocument =
        PaintDocument(width, height, background, layers.map { it.deepCopy() }.toMutableList(), activeLayer, backgroundBitmap?.copy(Bitmap.Config.ARGB_8888, true))

    fun recycle() {
        backgroundBitmap?.let { if (!it.isRecycled) it.recycle() }
        backgroundBitmap = null
        layers.forEach {
            if (!it.bitmap.isRecycled) it.bitmap.recycle()
            it.mask?.let { m -> if (!m.isRecycled) m.recycle() }
        }
    }

    /** Flattens visible layers (and the background if it is not transparent). */
    fun compose(withBackground: Boolean = true): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        if (withBackground) {
            if ((background ushr 24) != 0) c.drawColor(background)
            backgroundBitmap?.takeUnless { it.isRecycled }?.let { c.drawBitmap(it, null, android.graphics.RectF(0f, 0f, width.toFloat(), height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG)) }
        }
        val scratch = LayerRender.Scratch(width, height)
        LayerRender.draw(c, layers, { it.bitmap }, scratch, true)
        scratch.recycle()
        return out
    }
}
