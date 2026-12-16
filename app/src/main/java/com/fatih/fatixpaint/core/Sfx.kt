package com.fatih.fatixpaint.core

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

/** Built-in sound effects, synthesised as 16-bit mono WAV so the app ships no audio assets. */
enum class Sfx(val label: String, private val seconds: Double) {
    PUNCH("Punch", 0.18),
    WHOOSH("Whoosh", 0.30),
    BLOCK("Block", 0.12),
    KO("KO thud", 0.70),
    BELL("Bell", 1.40),
    CHEER("Cheer", 1.60),
    JUMP("Jump", 0.30),
    BEEP("Beep", 0.15);

    fun wav(): ByteArray {
        val n = (seconds * RATE).toInt()
        val rnd = Random(ordinal + 1)
        val out = ByteBuffer.allocate(44 + n * 2).order(ByteOrder.LITTLE_ENDIAN)
        out.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVEfmt ".toByteArray())
        out.putInt(16).putShort(1).putShort(1).putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        out.put("data".toByteArray()).putInt(n * 2)
        var low = 0.0
        for (i in 0 until n) {
            val t = i.toDouble() / RATE
            val p = t / seconds
            val noise = rnd.nextDouble() * 2 - 1
            low += (noise - low) * 0.12
            val v = when (this) {
                PUNCH -> sine(110.0 - 300 * t, t) * exp(-22 * t) + low * 1.6 * exp(-35 * t)
                WHOOSH -> (noise * p * 0.3 + low * 1.5) * sin(PI * p)
                BLOCK -> noise * 0.6 * exp(-60 * t) + sine(320.0, t) * 0.5 * exp(-35 * t)
                KO -> sine(75.0 - 35 * t, t) * exp(-5 * t) + low * 1.2 * exp(-14 * t)
                BELL -> (sine(880.0, t) + 0.6 * sine(2217.0, t) + 0.4 * sine(3136.0, t)) * 0.45 * exp(-3 * t)
                CHEER -> (low * 1.8 + noise * 0.15) * sin(PI * p) * (0.8 + 0.2 * sine(7.0, t))
                JUMP -> sine(250.0 + 900 * t, t) * 0.7 * (1 - p)
                BEEP -> sine(1000.0, t) * 0.6
            }
            // 2 ms fade in/out avoids clicks
            val fade = min(1.0, min(t, seconds - t) / 0.002)
            out.putShort(((v * fade).coerceIn(-1.0, 1.0) * 32000).toInt().toShort())
        }
        return out.array()
    }

    private fun sine(hz: Double, t: Double) = sin(2 * PI * hz * t)

    private companion object { const val RATE = 22050 }
}
