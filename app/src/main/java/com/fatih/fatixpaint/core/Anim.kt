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
    var onionOpacity: Float = 0.35f,
    var audio: AudioClip? = null,
    val audioTracks: MutableList<AudioClip> = mutableListOf<AudioClip>().apply { audio?.let { add(it) } }
)

class ExportOpts(val format: String, val height: Int, val quality: Int)

val FPS_PRESETS = listOf(12, 15, 24, 30, 60)

class AudioClip(val name: String, val ext: String, val bytes: ByteArray, var volume: Float = 1f, var startFrame: Int = 0, val id: String = UUID.randomUUID().toString())

class HybridInfo(
    var bakeTrackId: String? = null,
    var turntable: Boolean = false,
    var matchLength: Boolean = true,
    /** 2D frame -> [yaw, pitch, dist, targetX, targetY, targetZ] */
    val cameraKeys: java.util.concurrent.ConcurrentSkipListMap<Int, FloatArray> = java.util.concurrent.ConcurrentSkipListMap()
)

object HybridMath {
    /** Maps a 2D timeline frame to a 3D clip frame (shared timeline, same real time). */
    fun clipFrame(frame: Int, projectFps: Int, clipFps: Int, clipLength: Int, loop: Boolean): Float {
        val cf = frame.toFloat() / projectFps * clipFps
        return if (loop) cf % clipLength else cf.coerceAtMost((clipLength - 1).toFloat())
    }

    /** Linear camera interpolation between keys (held before the first / after the last key); null if no keys. */
    fun camAt(keys: java.util.NavigableMap<Int, FloatArray>, frame: Int): FloatArray? {
        if (keys.isEmpty()) return null
        val lo = keys.floorEntry(frame)
        val hi = keys.ceilingEntry(frame)
        if (lo == null) return hi.value.copyOf()
        if (hi == null || lo.key == hi.key) return lo.value.copyOf()
        val t = (frame - lo.key).toFloat() / (hi.key - lo.key)
        return FloatArray(6) { lo.value[it] + (hi.value[it] - lo.value[it]) * t }
    }

    fun framesNeeded(clipLength: Int, clipFps: Int, projectFps: Int): Int =
        Math.ceil(clipLength.toDouble() * projectFps / clipFps).toInt().coerceIn(1, 240)
}
