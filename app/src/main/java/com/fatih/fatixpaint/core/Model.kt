package com.fatih.fatixpaint.core

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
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
    PICKER("Picker", false)
}

class PaintLayer(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var bitmap: Bitmap,
    var visible: Boolean = true,
    var opacity: Float = 1f,
    var locked: Boolean = false,
    /** true if the bitmap holds (or may hold) drawing; animation cels that were never drawn stay false */
    var touched: Boolean = true
) {
    fun deepCopy(newId: Boolean = false): PaintLayer = PaintLayer(
        id = if (newId) UUID.randomUUID().toString() else id,
        name = name,
        bitmap = bitmap.copy(Bitmap.Config.ARGB_8888, true),
        visible = visible,
        opacity = opacity,
        locked = locked,
        touched = touched
    )
}

class PaintDocument(
    val width: Int,
    val height: Int,
    var background: Int,
    val layers: MutableList<PaintLayer>,
    var activeLayer: Int = 0
) {
    fun snapshot(): PaintDocument =
        PaintDocument(width, height, background, layers.map { it.deepCopy() }.toMutableList(), activeLayer)

    fun recycle() {
        layers.forEach { if (!it.bitmap.isRecycled) it.bitmap.recycle() }
    }

    /** Flattens visible layers (and the background if it is not transparent). */
    fun compose(withBackground: Boolean = true): Bitmap {
        val out = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        if (withBackground && (background ushr 24) != 0) c.drawColor(background)
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        for (l in layers) {
            if (!l.visible) continue
            p.alpha = (l.opacity * 255f).roundToInt().coerceIn(0, 255)
            c.drawBitmap(l.bitmap, 0f, 0f, p)
        }
        return out
    }
}
