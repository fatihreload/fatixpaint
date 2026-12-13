package com.fatih.fatixpaint.core

import android.graphics.Bitmap
import java.util.UUID

/** One animation frame. cels: trackId (= PaintLayer.id) -> bitmap. Missing cel = empty. */
class Frame(
    val id: String = UUID.randomUUID().toString(),
    var hold: Int = 1,
    val cels: MutableMap<String, Bitmap> = HashMap()
)

class AnimInfo(
    var fps: Int,
    val frames: MutableList<Frame>,
    var current: Int = 0,
    var onionEnabled: Boolean = true,
    var onionPrev: Int = 1,
    var onionNext: Int = 1,
    var onionOpacity: Float = 0.35f
)

class ExportOpts(val format: String, val height: Int, val quality: Int)

val FPS_PRESETS = listOf(12, 15, 24, 30, 60)

class HybridInfo(
    var bakeTrackId: String? = null,
    var turntable: Boolean = false,
    var matchLength: Boolean = true
)

object HybridMath {
    /** Maps a 2D timeline frame to a 3D clip frame (shared timeline, same real time). */
    fun clipFrame(frame: Int, projectFps: Int, clipFps: Int, clipLength: Int, loop: Boolean): Float {
        val cf = frame.toFloat() / projectFps * clipFps
        return if (loop) cf % clipLength else cf.coerceAtMost((clipLength - 1).toFloat())
    }

    fun framesNeeded(clipLength: Int, clipFps: Int, projectFps: Int): Int =
        Math.ceil(clipLength.toDouble() * projectFps / clipFps).toInt().coerceIn(1, 240)
}
