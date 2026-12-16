package com.fatih.fatixpaint

import com.fatih.fatixpaint.core.ShapeSnap
import org.junit.Assert.assertEquals
import org.junit.Test
import kotlin.math.*
import kotlin.random.Random

class ShapeSnapTest {
    private val rnd = Random(7)
    private fun jitter() = rnd.nextFloat() * 12f - 6f
    private fun path(vararg c: Pair<Float, Float>) = (1 until c.size).flatMap { i ->
        (0 until 25).map {
            val f = it / 25f
            ShapeSnap.P(c[i - 1].first + (c[i].first - c[i - 1].first) * f + jitter(), c[i - 1].second + (c[i].second - c[i - 1].second) * f + jitter())
        }
    }
    private fun oval(rx: Float, ry: Float) = (0..90).map {
        val t = (2 * PI * it / 90).toFloat()
        ShapeSnap.P(500 + rx * cos(t) + jitter(), 500 + ry * sin(t) + jitter())
    }
    private fun check(name: String, pts: List<ShapeSnap.P>) = assertEquals(name, ShapeSnap.recognize(pts)?.name)

    @Test fun line() = check("Line", path(100f to 100f, 500f to 120f))
    @Test fun circle() = check("Circle", oval(200f, 190f))
    @Test fun ovalShape() = check("Oval", oval(300f, 140f))
    @Test fun square() = check("Square", path(100f to 100f, 400f to 105f, 395f to 400f, 100f to 395f, 100f to 100f))
    @Test fun rectangle() = check("Rectangle", path(100f to 100f, 600f to 100f, 600f to 350f, 100f to 350f, 100f to 100f))
    @Test fun triangle() = check("Triangle", path(300f to 100f, 500f to 450f, 100f to 450f, 300f to 100f))
}
