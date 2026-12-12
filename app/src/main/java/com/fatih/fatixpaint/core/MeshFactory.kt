package com.fatih.fatixpaint.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Interleaved vertices: position(3) normal(3) uv(2) = 8 floats per vertex. */
class MeshData(val vertices: FloatArray, val indices: ShortArray) {
    val vertexCount: Int get() = vertices.size / 8
}

/** Unit-size primitives (bounding box about -0.5..0.5). */
object MeshFactory {

    private class Builder {
        val v = ArrayList<Float>()
        val idx = ArrayList<Short>()
        fun vert(px: Float, py: Float, pz: Float, nx: Float, ny: Float, nz: Float, u: Float, w: Float): Int {
            v.add(px); v.add(py); v.add(pz); v.add(nx); v.add(ny); v.add(nz); v.add(u); v.add(w)
            return v.size / 8 - 1
        }

        /** Adds a triangle wound counter-clockwise as seen from the side the normal of vertex a points to. */
        fun tri(a: Int, b: Int, c: Int) {
            val ax = v[a * 8]; val ay = v[a * 8 + 1]; val az = v[a * 8 + 2]
            val e1x = v[b * 8] - ax; val e1y = v[b * 8 + 1] - ay; val e1z = v[b * 8 + 2] - az
            val e2x = v[c * 8] - ax; val e2y = v[c * 8 + 1] - ay; val e2z = v[c * 8 + 2] - az
            val cx = e1y * e2z - e1z * e2y
            val cy = e1z * e2x - e1x * e2z
            val cz = e1x * e2y - e1y * e2x
            val d = cx * v[a * 8 + 3] + cy * v[a * 8 + 4] + cz * v[a * 8 + 5]
            if (d >= 0f) { idx.add(a.toShort()); idx.add(b.toShort()); idx.add(c.toShort()) }
            else { idx.add(a.toShort()); idx.add(c.toShort()); idx.add(b.toShort()) }
        }

        fun grid(nu: Int, nv: Int, f: (Float, Float) -> FloatArray) {
            val base = v.size / 8
            for (i in 0..nv) for (j in 0..nu) {
                val s = f(j.toFloat() / nu, i.toFloat() / nv)
                vert(s[0], s[1], s[2], s[3], s[4], s[5], j.toFloat() / nu, i.toFloat() / nv)
            }
            for (i in 0 until nv) for (j in 0 until nu) {
                val a = base + i * (nu + 1) + j
                val b = a + 1
                val c = a + nu + 1
                val d = c + 1
                tri(a, b, c)
                tri(b, d, c)
            }
        }

        fun build() = MeshData(v.toFloatArray(), idx.toShortArray())
    }

    fun build(kind: MeshKind): MeshData = when (kind) {
        MeshKind.CUBE -> cube()
        MeshKind.SPHERE -> sphere()
        MeshKind.CYLINDER -> cylinder()
        MeshKind.CONE -> cone()
        MeshKind.PLANE -> plane()
        MeshKind.TORUS -> torus()
    }

    private fun face(b: Builder, n: FloatArray, u: FloatArray, w: FloatArray) {
        val cx = n[0] * 0.5f; val cy = n[1] * 0.5f; val cz = n[2] * 0.5f
        fun corner(su: Float, sw: Float, tu: Float, tv: Float) = b.vert(
            cx + u[0] * 0.5f * su + w[0] * 0.5f * sw,
            cy + u[1] * 0.5f * su + w[1] * 0.5f * sw,
            cz + u[2] * 0.5f * su + w[2] * 0.5f * sw,
            n[0], n[1], n[2], tu, tv
        )
        val a = corner(-1f, -1f, 0f, 0f)
        val bb = corner(1f, -1f, 1f, 0f)
        val c = corner(1f, 1f, 1f, 1f)
        val d = corner(-1f, 1f, 0f, 1f)
        b.tri(a, bb, c)
        b.tri(a, c, d)
    }

    private fun cube(): MeshData {
        val b = Builder()
        face(b, floatArrayOf(0f, 0f, 1f), floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 1f, 0f))
        face(b, floatArrayOf(0f, 0f, -1f), floatArrayOf(-1f, 0f, 0f), floatArrayOf(0f, 1f, 0f))
        face(b, floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 0f, -1f), floatArrayOf(0f, 1f, 0f))
        face(b, floatArrayOf(-1f, 0f, 0f), floatArrayOf(0f, 0f, 1f), floatArrayOf(0f, 1f, 0f))
        face(b, floatArrayOf(0f, 1f, 0f), floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 0f, -1f))
        face(b, floatArrayOf(0f, -1f, 0f), floatArrayOf(1f, 0f, 0f), floatArrayOf(0f, 0f, 1f))
        return b.build()
    }

    private fun plane(): MeshData {
        val b = Builder()
        val a = b.vert(-0.5f, 0f, 0.5f, 0f, 1f, 0f, 0f, 0f)
        val bb = b.vert(0.5f, 0f, 0.5f, 0f, 1f, 0f, 1f, 0f)
        val c = b.vert(0.5f, 0f, -0.5f, 0f, 1f, 0f, 1f, 1f)
        val d = b.vert(-0.5f, 0f, -0.5f, 0f, 1f, 0f, 0f, 1f)
        b.tri(a, bb, c)
        b.tri(a, c, d)
        return b.build()
    }

    private fun sphere(): MeshData {
        val b = Builder()
        b.grid(24, 16) { u, v ->
            val th = PI.toFloat() * v
            val ph = 2f * PI.toFloat() * u
            val x = sin(th) * cos(ph); val y = cos(th); val z = sin(th) * sin(ph)
            floatArrayOf(0.5f * x, 0.5f * y, 0.5f * z, x, y, z)
        }
        return b.build()
    }

    private fun torus(): MeshData {
        val b = Builder()
        val big = 0.35f
        val small = 0.15f
        b.grid(32, 16) { u, v ->
            val ph = 2f * PI.toFloat() * u
            val th = 2f * PI.toFloat() * v
            val nx = cos(th) * cos(ph); val ny = sin(th); val nz = cos(th) * sin(ph)
            floatArrayOf((big + small * cos(th)) * cos(ph), small * sin(th), (big + small * cos(th)) * sin(ph), nx, ny, nz)
        }
        return b.build()
    }

    private fun cylinder(): MeshData {
        val b = Builder()
        val seg = 32
        b.grid(seg, 1) { u, v ->
            val ph = 2f * PI.toFloat() * u
            floatArrayOf(0.5f * cos(ph), 0.5f - v, 0.5f * sin(ph), cos(ph), 0f, sin(ph))
        }
        cap(b, seg, 0.5f, 1f)
        cap(b, seg, -0.5f, -1f)
        return b.build()
    }

    private fun cone(): MeshData {
        val b = Builder()
        val seg = 32
        val inv = 1f / sqrt(1.25f)
        b.grid(seg, 1) { u, v ->
            val ph = 2f * PI.toFloat() * u
            val r = 0.5f * v
            floatArrayOf(r * cos(ph), 0.5f - v, r * sin(ph), cos(ph) * inv, 0.5f * inv, sin(ph) * inv)
        }
        cap(b, seg, -0.5f, -1f)
        return b.build()
    }

    private fun cap(b: Builder, seg: Int, y: Float, ny: Float) {
        val c = b.vert(0f, y, 0f, 0f, ny, 0f, 0.5f, 0.5f)
        val ring = IntArray(seg + 1) { j ->
            val ph = 2f * PI.toFloat() * j / seg
            b.vert(0.5f * cos(ph), y, 0.5f * sin(ph), 0f, ny, 0f, 0.5f + 0.5f * cos(ph), 0.5f + 0.5f * sin(ph))
        }
        for (j in 0 until seg) b.tri(c, ring[j], ring[j + 1])
    }
}
