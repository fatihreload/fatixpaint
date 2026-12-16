package com.fatih.fatixpaint.core

import kotlin.math.*

/** Recognises a freehand stroke and returns the clean outline to draw instead (null = keep the stroke). */
object ShapeSnap {
    class P(val x: Float, val y: Float)
    class Result(val name: String, val points: List<P>)

    fun recognize(raw: List<P>): Result? {
        if (raw.size < 4) return null
        val len = (1 until raw.size).sumOf { dist(raw[it - 1], raw[it]).toDouble() }.toFloat()
        val diag = hypot(raw.maxOf { it.x } - raw.minOf { it.x }, raw.maxOf { it.y } - raw.minOf { it.y })
        if (diag < 24f) return null
        val a = raw.first()
        val b = raw.last()
        val chord = dist(a, b)
        if (chord / len > 0.9f && raw.all { toSegment(it, a, b) < chord * 0.08f }) return line(a, b)
        if (chord > diag * 0.3f) return null

        val pts = resample(raw + a, 64)
        val tri = largestTriangle(pts)
        val fourth = pts.indices.maxByOrNull { toOutline(pts[it], tri.map { i -> pts[i] } + pts[tri[0]]) }!!
        val triangle = level(tri.map { pts[it] })
        val quad = level((tri + fourth).sorted().map { pts[it] })
        val ellipse = ellipse(pts)
        val rect = rect(pts)

        fun error(r: Result) = pts.sumOf { toOutline(it, r.points).toDouble() }.toFloat() / pts.size / diag
        val triR = Result("Triangle", triangle)
        val quadR = Result("Quadrilateral", quad)
        val eE = error(ellipse)
        val eR = error(rect)
        val eT = error(triR)
        val eQ = error(quadR)
        // A free quadrilateral always fits well, so it must clearly beat the simpler shapes.
        val best = listOf(ellipse to eE, rect to eR, triR to eT).minByOrNull { it.second }!!
        if (eQ < best.second * 0.55f && eQ < 0.025f) return quadR
        return if (best.second < 0.045f) best.first else null
    }

    private fun line(a: P, b: P): Result {
        val length = dist(a, b)
        var angle = atan2(b.y - a.y, b.x - a.x)
        val step = (PI / 4).toFloat()
        val near = (angle / step).roundToInt() * step
        if (abs(angle - near) < 0.09f) angle = near
        return Result("Line", listOf(a, P(a.x + length * cos(angle), a.y + length * sin(angle))))
    }

    private fun ellipse(pts: List<P>): Result {
        val mx = pts.map { it.x }.average().toFloat()
        val my = pts.map { it.y }.average().toFloat()
        var sxx = 0f; var syy = 0f; var sxy = 0f
        pts.forEach { sxx += (it.x - mx) * (it.x - mx); syy += (it.y - my) * (it.y - my); sxy += (it.x - mx) * (it.y - my) }
        var th = 0.5f * atan2(2 * sxy, sxx - syy)
        val quarter = (PI / 2).toFloat()
        // nearly axis-aligned ovals are straightened
        if (abs(th - (th / quarter).roundToInt() * quarter) < 0.17f) th = 0f
        val u = pts.map { it.x * cos(th) + it.y * sin(th) }
        val v = pts.map { -it.x * sin(th) + it.y * cos(th) }
        var rx = (u.maxOf { it } - u.minOf { it }) / 2
        var ry = (v.maxOf { it } - v.minOf { it }) / 2
        val cu = (u.maxOf { it } + u.minOf { it }) / 2
        val cv = (v.maxOf { it } + v.minOf { it }) / 2
        val circle = min(rx, ry) / max(rx, ry) > 0.82f
        if (circle) { rx = (rx + ry) / 2; ry = rx }
        val out = (0..96).map {
            val t = (2 * PI * it / 96).toFloat()
            rotate(cu + rx * cos(t), cv + ry * sin(t), th)
        }
        return Result(if (circle) "Circle" else "Oval", out)
    }

    /** Smallest-area rectangle around the stroke, snapped to a square / upright when close. */
    private fun rect(pts: List<P>): Result {
        fun box(th: Float): FloatArray {
            val u = pts.map { it.x * cos(th) + it.y * sin(th) }
            val v = pts.map { -it.x * sin(th) + it.y * cos(th) }
            return floatArrayOf(u.minOf { it }, v.minOf { it }, u.maxOf { it }, v.maxOf { it })
        }
        var th = (-45..44).map { (it * PI / 180).toFloat() }
            .minByOrNull { val b = box(it); (b[2] - b[0]) * (b[3] - b[1]) }!!
        if (abs(th) < 0.17f) th = 0f
        val b = box(th)
        var w = b[2] - b[0]
        var h = b[3] - b[1]
        val cu = (b[0] + b[2]) / 2
        val cv = (b[1] + b[3]) / 2
        val square = min(w, h) / max(w, h) > 0.85f
        if (square) { w = (w + h) / 2; h = w }
        val out = listOf(-1 to -1, 1 to -1, 1 to 1, -1 to 1, -1 to -1)
            .map { (i, j) -> rotate(cu + i * w / 2, cv + j * h / 2, th) }
        return Result(if (square) "Square" else "Rectangle", out)
    }

    /** Flattens edges that are almost horizontal or vertical, then closes the polygon. */
    private fun level(v: List<P>): List<P> {
        val x = FloatArray(v.size) { v[it].x }
        val y = FloatArray(v.size) { v[it].y }
        for (i in v.indices) {
            val j = (i + 1) % v.size
            val dx = abs(x[j] - x[i])
            val dy = abs(y[j] - y[i])
            if (dy < dx * 0.14f) { val m = (y[i] + y[j]) / 2; y[i] = m; y[j] = m }
            if (dx < dy * 0.14f) { val m = (x[i] + x[j]) / 2; x[i] = m; x[j] = m }
        }
        val out = v.indices.map { P(x[it], y[it]) }
        return out + out.first()
    }

    private fun largestTriangle(p: List<P>): List<Int> {
        var best = listOf(0, 1, 2)
        var area = -1f
        for (i in p.indices) for (j in i + 1 until p.size) for (k in j + 1 until p.size) {
            val s = abs((p[j].x - p[i].x) * (p[k].y - p[i].y) - (p[k].x - p[i].x) * (p[j].y - p[i].y))
            if (s > area) { area = s; best = listOf(i, j, k) }
        }
        return best
    }

    private fun resample(p: List<P>, n: Int): List<P> {
        val cum = FloatArray(p.size)
        for (i in 1 until p.size) cum[i] = cum[i - 1] + dist(p[i - 1], p[i])
        var j = 1
        return (0 until n).map { k ->
            val d = cum.last() * k / n
            while (j < p.size - 1 && cum[j] < d) j++
            val seg = cum[j] - cum[j - 1]
            val f = if (seg > 0f) (d - cum[j - 1]) / seg else 0f
            P(p[j - 1].x + (p[j].x - p[j - 1].x) * f, p[j - 1].y + (p[j].y - p[j - 1].y) * f)
        }
    }

    private fun rotate(u: Float, v: Float, th: Float) = P(u * cos(th) - v * sin(th), u * sin(th) + v * cos(th))
    private fun dist(a: P, b: P) = hypot(b.x - a.x, b.y - a.y)

    private fun toSegment(p: P, a: P, b: P): Float {
        val dx = b.x - a.x
        val dy = b.y - a.y
        val l2 = dx * dx + dy * dy
        val t = if (l2 > 0f) (((p.x - a.x) * dx + (p.y - a.y) * dy) / l2).coerceIn(0f, 1f) else 0f
        return hypot(p.x - a.x - dx * t, p.y - a.y - dy * t)
    }

    private fun toOutline(p: P, o: List<P>) = (1 until o.size).minOf { toSegment(p, o[it - 1], o[it]) }
}
