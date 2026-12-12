package com.fatih.fatixpaint.core

import kotlin.math.abs

/** Pure (JVM-testable) pixel helpers. */
object PixelOps {

    private fun close(a: Int, b: Int, tol: Int): Boolean {
        val aa = a ushr 24
        val ba = b ushr 24
        if (aa == 0 && ba == 0) return true
        if (abs(aa - ba) > tol) return false
        if (abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) > tol) return false
        if (abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) > tol) return false
        return abs((a and 0xFF) - (b and 0xFF)) <= tol
    }

    /** 4-connected flood fill on ARGB pixels. Returns true if anything changed. */
    fun floodFill(px: IntArray, w: Int, h: Int, sx: Int, sy: Int, fill: Int, tol: Int): Boolean {
        if (sx !in 0 until w || sy !in 0 until h) return false
        val start = sy * w + sx
        val target = px[start]
        if (target == fill) return false
        val visited = BooleanArray(w * h)
        val stack = IntArray(w * h)
        var sp = 0
        stack[sp++] = start
        visited[start] = true
        while (sp > 0) {
            val p = stack[--sp]
            px[p] = fill
            val x = p % w
            val y = p / w
            if (x > 0) {
                val n = p - 1
                if (!visited[n] && close(px[n], target, tol)) { visited[n] = true; stack[sp++] = n }
            }
            if (x < w - 1) {
                val n = p + 1
                if (!visited[n] && close(px[n], target, tol)) { visited[n] = true; stack[sp++] = n }
            }
            if (y > 0) {
                val n = p - w
                if (!visited[n] && close(px[n], target, tol)) { visited[n] = true; stack[sp++] = n }
            }
            if (y < h - 1) {
                val n = p + w
                if (!visited[n] && close(px[n], target, tol)) { visited[n] = true; stack[sp++] = n }
            }
        }
        return true
    }

    fun parseHex(s: String): Int? {
        val t = s.trim().removePrefix("#")
        if (t.length != 6 || !t.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) return null
        return (0xFF000000L or t.toLong(16)).toInt()
    }

    fun toHex(color: Int): String = "%06X".format(color and 0xFFFFFF)
}
