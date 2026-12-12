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
