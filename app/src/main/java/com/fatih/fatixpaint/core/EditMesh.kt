package com.fatih.fatixpaint.core

import java.io.IOException
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Immutable-in-structure geometry: shared vertex positions (x,y,z) and triangles (3 indices each). */
class MeshGeo(val pos: FloatArray, val tri: IntArray)

/** Up to 4 bone influences per vertex. idx = index into [bones]; weights sum to 1 (or are all 0 = unskinned). */
class SkinData(val bones: List<String>, val idx: ByteArray, val w: FloatArray)

/**
 * Editable triangle mesh. Topology edits replace [geo] atomically (the GL thread may be reading),
 * moving vertices edits positions in place. Every change bumps [version].
 */
class EditMesh(geo: MeshGeo, @Volatile var smooth: Boolean = false) {
    @Volatile var geo: MeshGeo = geo
    @Volatile var version: Int = 0
    @Volatile var skin: SkinData? = null

    val pos: FloatArray get() = geo.pos
    val tri: IntArray get() = geo.tri
    val vertexCount: Int get() = geo.pos.size / 3
    val triCount: Int get() = geo.tri.size / 3

    fun copy(): EditMesh {
        val g = geo
        val m = EditMesh(MeshGeo(g.pos.copyOf(), g.tri.copyOf()), smooth)
        m.skin = skin
        m.version = version
        return m
    }

    /** Replaces this mesh's content with [o] (used by undo). */
    fun restoreFrom(o: EditMesh) {
        geo = o.geo
        smooth = o.smooth
        skin = o.skin
        version++
    }

    fun bounds(): FloatArray {
        val p = pos
        if (p.isEmpty()) return FloatArray(6)
        val b = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
        var i = 0
        while (i < p.size) {
            for (a in 0..2) {
                b[a] = min(b[a], p[i + a])
                b[3 + a] = max(b[3 + a], p[i + a])
            }
            i += 3
        }
        return b
    }

    fun faceNormal(t: Int): FloatArray = normalOf(geo.pos, geo.tri, t)

    fun edges(): LongArray {
        val set = HashSet<Long>()
        val t = tri
        for (f in 0 until t.size / 3) {
            val a = t[f * 3]; val b = t[f * 3 + 1]; val c = t[f * 3 + 2]
            set.add(edgeKey(a, b)); set.add(edgeKey(b, c)); set.add(edgeKey(c, a))
        }
        return set.toLongArray()
    }

    fun moveVertices(vs: Collection<Int>, d: FloatArray) {
        val p = pos
        for (v in vs) {
            if (v < 0 || v * 3 + 2 >= p.size) continue
            p[v * 3] += d[0]; p[v * 3 + 1] += d[1]; p[v * 3 + 2] += d[2]
        }
        version++
    }

    fun scaleVertices(vs: Collection<Int>, f: Float) {
        if (vs.isEmpty()) return
        val p = pos
        var cx = 0f; var cy = 0f; var cz = 0f
        for (v in vs) { cx += p[v * 3]; cy += p[v * 3 + 1]; cz += p[v * 3 + 2] }
        cx /= vs.size; cy /= vs.size; cz /= vs.size
        for (v in vs) {
            p[v * 3] = cx + (p[v * 3] - cx) * f
            p[v * 3 + 1] = cy + (p[v * 3 + 1] - cy) * f
            p[v * 3 + 2] = cz + (p[v * 3 + 2] - cz) * f
        }
        version++
    }

    /** Extrudes the given triangles along their average normal. Returns the (moved) selected faces. */
    fun extrude(faces0: Set<Int>, dist: Float): Set<Int> {
        val faces = faces0.filter { it in 0 until triCount }.toSet()
        if (faces.isEmpty()) return emptySet()
        val p = pos
        val t = tri
        var ax = 0f; var ay = 0f; var az = 0f
        for (f in faces) { val n = faceNormal(f); ax += n[0]; ay += n[1]; az += n[2] }
        var l = sqrt(ax * ax + ay * ay + az * az)
        if (l < 1e-6f) { ax = 0f; ay = 1f; az = 0f; l = 1f }
        ax /= l; ay /= l; az /= l

        val newIdx = HashMap<Int, Int>()
        val np = ArrayList<Float>(p.size + faces.size * 9)
        for (x in p) np.add(x)
        var nv = p.size / 3
        for (f in faces) for (k in 0..2) {
            val v = t[f * 3 + k]
            if (!newIdx.containsKey(v)) {
                newIdx[v] = nv++
                np.add(p[v * 3] + ax * dist); np.add(p[v * 3 + 1] + ay * dist); np.add(p[v * 3 + 2] + az * dist)
            }
        }
        val nt = ArrayList<Int>(t.size + faces.size * 12)
        for (x in t) nt.add(x)
        val dirEdges = ArrayList<IntArray>()
        val count = HashMap<Long, Int>()
        for (f in faces) {
            val o = intArrayOf(t[f * 3], t[f * 3 + 1], t[f * 3 + 2])
            for (k in 0..2) {
                val a = o[k]; val b = o[(k + 1) % 3]
                dirEdges.add(intArrayOf(a, b))
                count[edgeKey(a, b)] = (count[edgeKey(a, b)] ?: 0) + 1
            }
            for (k in 0..2) nt[f * 3 + k] = newIdx.getValue(o[k])
        }
        for (e in dirEdges) {
            if (count[edgeKey(e[0], e[1])] != 1) continue
            val a = e[0]; val b = e[1]
            val a2 = newIdx.getValue(a); val b2 = newIdx.getValue(b)
            nt.add(a); nt.add(b); nt.add(b2)
            nt.add(a); nt.add(b2); nt.add(a2)
        }
        if (nt.size / 3 > MAX_TRIS) throw IllegalStateException("Mesh would exceed $MAX_TRIS triangles")
        geo = MeshGeo(np.toFloatArray(), nt.toIntArray())
        skin = null
        version++
        return faces
    }

    fun deleteFaces(faces0: Set<Int>) {
        val faces = faces0.filter { it in 0 until triCount }.toSet()
        if (faces.isEmpty()) return
        val t = tri
        val p = pos
        val keep = ArrayList<Int>()
        for (f in 0 until t.size / 3) if (f !in faces) { keep.add(t[f * 3]); keep.add(t[f * 3 + 1]); keep.add(t[f * 3 + 2]) }
        compact(p, keep.toIntArray())
    }

    private fun compact(p: FloatArray, t: IntArray) {
        val used = BooleanArray(p.size / 3)
        for (i in t) used[i] = true
        val remap = IntArray(used.size) { -1 }
        val np = ArrayList<Float>()
        var n = 0
        for (v in used.indices) if (used[v]) {
            remap[v] = n++
            np.add(p[v * 3]); np.add(p[v * 3 + 1]); np.add(p[v * 3 + 2])
        }
        geo = MeshGeo(np.toFloatArray(), IntArray(t.size) { remap[t[it]] })
        skin = null
        version++
    }

    /** Splits every triangle into 4 (linear), so limbs can bend smoothly when skinned. */
    fun subdivide() {
        val p = pos
        val t = tri
        if (t.size / 3 * 4 > MAX_TRIS) throw IllegalStateException("Mesh would exceed $MAX_TRIS triangles")
        val np = ArrayList<Float>(p.size * 2)
        for (x in p) np.add(x)
        val mid = HashMap<Long, Int>()
        fun midpoint(a: Int, b: Int): Int = mid.getOrPut(edgeKey(a, b)) {
            val i = np.size / 3
            np.add((p[a * 3] + p[b * 3]) / 2f); np.add((p[a * 3 + 1] + p[b * 3 + 1]) / 2f); np.add((p[a * 3 + 2] + p[b * 3 + 2]) / 2f)
            i
        }
        val nt = IntArray(t.size * 4)
        var o = 0
        for (f in 0 until t.size / 3) {
            val a = t[f * 3]; val b = t[f * 3 + 1]; val c = t[f * 3 + 2]
            val ab = midpoint(a, b); val bc = midpoint(b, c); val ca = midpoint(c, a)
            val tris = intArrayOf(a, ab, ca, ab, b, bc, ca, bc, c, ab, bc, ca)
            for (x in tris) nt[o++] = x
        }
        geo = MeshGeo(np.toFloatArray(), nt)
        skin = null
        version++
    }

    companion object {
        const val MAX_TRIS = 21000

        fun edgeKey(a: Int, b: Int): Long = (min(a, b).toLong() shl 32) or max(a, b).toLong()
        fun edgeA(k: Long): Int = (k ushr 32).toInt()
        fun edgeB(k: Long): Int = (k and 0xFFFFFFFFL).toInt()

        fun normalOf(p: FloatArray, t: IntArray, f: Int): FloatArray {
            val a = t[f * 3] * 3; val b = t[f * 3 + 1] * 3; val c = t[f * 3 + 2] * 3
            val ux = p[b] - p[a]; val uy = p[b + 1] - p[a + 1]; val uz = p[b + 2] - p[a + 2]
            val vx = p[c] - p[a]; val vy = p[c + 1] - p[a + 1]; val vz = p[c + 2] - p[a + 2]
            val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
            val l = sqrt(nx * nx + ny * ny + nz * nz)
            return if (l < 1e-12f) floatArrayOf(0f, 1f, 0f) else floatArrayOf(nx / l, ny / l, nz / l)
        }

        /** Merges vertices at (almost) the same position and drops degenerate triangles. */
        fun weld(p: FloatArray, t: IntArray): MeshGeo {
            val map = HashMap<Triple<Int, Int, Int>, Int>()
            val remap = IntArray(p.size / 3)
            val np = ArrayList<Float>()
            for (v in 0 until p.size / 3) {
                val k = Triple((p[v * 3] * 5000f).roundToInt(), (p[v * 3 + 1] * 5000f).roundToInt(), (p[v * 3 + 2] * 5000f).roundToInt())
                remap[v] = map.getOrPut(k) {
                    val i = np.size / 3
                    np.add(p[v * 3]); np.add(p[v * 3 + 1]); np.add(p[v * 3 + 2])
                    i
                }
            }
            val npa = np.toFloatArray()
            val nt = ArrayList<Int>()
            for (f in 0 until t.size / 3) {
                val a = remap[t[f * 3]]; val b = remap[t[f * 3 + 1]]; val c = remap[t[f * 3 + 2]]
                if (a == b || b == c || a == c) continue
                val tmp = intArrayOf(a, b, c)
                val n = normalOf(npa, tmp, 0)
                if (n[0] == 0f && n[1] == 1f && n[2] == 0f) {
                    // normalOf returns (0,1,0) for zero-area triangles; confirm it really is degenerate
                    val ux = npa[b * 3] - npa[a * 3]; val uy = npa[b * 3 + 1] - npa[a * 3 + 1]; val uz = npa[b * 3 + 2] - npa[a * 3 + 2]
                    val vx = npa[c * 3] - npa[a * 3]; val vy = npa[c * 3 + 1] - npa[a * 3 + 1]; val vz = npa[c * 3 + 2] - npa[a * 3 + 2]
                    val cx = uy * vz - uz * vy; val cy = uz * vx - ux * vz; val cz = ux * vy - uy * vx
                    if (cx * cx + cy * cy + cz * cz < 1e-14f) continue
                }
                nt.add(a); nt.add(b); nt.add(c)
            }
            return MeshGeo(npa, nt.toIntArray())
        }

        fun fromPrimitive(kind: MeshKind): EditMesh {
            val d = MeshFactory.build(kind)
            val p = FloatArray(d.vertexCount * 3) { d.vertices[(it / 3) * 8 + it % 3] }
            val t = IntArray(d.indices.size) { d.indices[it].toInt() and 0xFFFF }
            return EditMesh(weld(p, t), smooth = kind == MeshKind.SPHERE || kind == MeshKind.TORUS)
        }

        /** Minimal Wavefront OBJ reader (v / f, polygons are fan-triangulated; materials and UVs are ignored). */
        fun parseObj(text: String): EditMesh {
            val vs = ArrayList<Float>()
            val ts = ArrayList<Int>()
            var hasNormals = false
            for (line in text.lineSequence()) {
                val s = line.trim()
                if (s.startsWith("vn ")) { hasNormals = true; continue }
                if (s.startsWith("v ")) {
                    val parts = s.split(Regex("\\s+"))
                    if (parts.size >= 4) {
                        vs.add(parts[1].toFloat()); vs.add(parts[2].toFloat()); vs.add(parts[3].toFloat())
                    }
                } else if (s.startsWith("f ")) {
                    val n = vs.size / 3
                    val idx = s.split(Regex("\\s+")).drop(1).filter { it.isNotEmpty() }.map { tok ->
                        val i = tok.substringBefore('/').toInt()
                        if (i < 0) n + i else i - 1
                    }
                    if (idx.size < 3) continue
                    for (k in 1 until idx.size - 1) {
                        val a = idx[0]; val b = idx[k]; val c = idx[k + 1]
                        if (a !in 0 until n || b !in 0 until n || c !in 0 until n) throw IOException("OBJ face refers to a missing vertex")
                        ts.add(a); ts.add(b); ts.add(c)
                    }
                }
            }
            if (vs.isEmpty() || ts.isEmpty()) throw IOException("No geometry found in this OBJ file")
            val p = vs.toFloatArray()
            // center and fit into a unit box like the built-in primitives
            val mn = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
            val mx = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
            for (i in p.indices step 3) for (a in 0..2) { mn[a] = min(mn[a], p[i + a]); mx[a] = max(mx[a], p[i + a]) }
            val size = max(mx[0] - mn[0], max(mx[1] - mn[1], mx[2] - mn[2]))
            val sc = if (size > 1e-9f) 1f / size else 1f
            for (i in p.indices step 3) for (a in 0..2) p[i + a] = (p[i + a] - (mn[a] + mx[a]) / 2f) * sc
            val g = weld(p, ts.toIntArray())
            if (g.tri.isEmpty()) throw IOException("The OBJ has no usable triangles")
            if (g.tri.size / 3 > MAX_TRIS) throw IOException("This mesh has ${g.tri.size / 3} triangles; the limit is $MAX_TRIS. Decimate it in a modelling tool first.")
            return EditMesh(g, smooth = hasNormals)
        }

        /**
         * Render buffer (position 3, normal 3, uv 2 per corner, 3 corners per triangle).
         * Normals come from [positions] (rest or deformed); UVs are box-projected from the rest positions.
         */
        fun soup(geo: MeshGeo, positions: FloatArray, smooth: Boolean): FloatArray {
            val t = geo.tri
            val rest = geo.pos
            val nTri = t.size / 3
            var vn: FloatArray? = null
            if (smooth) {
                val acc = FloatArray(positions.size)
                for (f in 0 until nTri) {
                    val a = t[f * 3] * 3; val b = t[f * 3 + 1] * 3; val c = t[f * 3 + 2] * 3
                    val ux = positions[b] - positions[a]; val uy = positions[b + 1] - positions[a + 1]; val uz = positions[b + 2] - positions[a + 2]
                    val vx = positions[c] - positions[a]; val vy = positions[c + 1] - positions[a + 1]; val vz = positions[c + 2] - positions[a + 2]
                    val nx = uy * vz - uz * vy; val ny = uz * vx - ux * vz; val nz = ux * vy - uy * vx
                    for (o in intArrayOf(a, b, c)) { acc[o] += nx; acc[o + 1] += ny; acc[o + 2] += nz }
                }
                for (i in 0 until acc.size / 3) {
                    val l = sqrt(acc[i * 3] * acc[i * 3] + acc[i * 3 + 1] * acc[i * 3 + 1] + acc[i * 3 + 2] * acc[i * 3 + 2])
                    if (l > 1e-12f) { acc[i * 3] /= l; acc[i * 3 + 1] /= l; acc[i * 3 + 2] /= l } else acc[i * 3 + 1] = 1f
                }
                vn = acc
            }
            val out = FloatArray(nTri * 3 * 8)
            var o = 0
            for (f in 0 until nTri) {
                val fn = normalOf(positions, t, f)
                val rn = normalOf(rest, t, f)
                val ax = abs(rn[0]); val ay = abs(rn[1]); val az = abs(rn[2])
                for (k in 0..2) {
                    val v = t[f * 3 + k]
                    out[o++] = positions[v * 3]; out[o++] = positions[v * 3 + 1]; out[o++] = positions[v * 3 + 2]
                    if (vn != null) { out[o++] = vn[v * 3]; out[o++] = vn[v * 3 + 1]; out[o++] = vn[v * 3 + 2] }
                    else { out[o++] = fn[0]; out[o++] = fn[1]; out[o++] = fn[2] }
                    val rx = rest[v * 3]; val ry = rest[v * 3 + 1]; val rz = rest[v * 3 + 2]
                    if (ax >= ay && ax >= az) { out[o++] = rz + 0.5f; out[o++] = ry + 0.5f }
                    else if (ay >= az) { out[o++] = rx + 0.5f; out[o++] = rz + 0.5f }
                    else { out[o++] = rx + 0.5f; out[o++] = ry + 0.5f }
                }
            }
            return out
        }
    }
}

/** Bone segment used to compute automatic skin weights (all coordinates in world rest space). */
class SkinSegment(val bone: Int, val ax: Float, val ay: Float, val az: Float, val bx: Float, val by: Float, val bz: Float)

object Skinning {
    private fun distToSegment(px: Float, py: Float, pz: Float, s: SkinSegment): Float {
        val dx = s.bx - s.ax; val dy = s.by - s.ay; val dz = s.bz - s.az
        val len2 = dx * dx + dy * dy + dz * dz
        var t = if (len2 < 1e-12f) 0f else ((px - s.ax) * dx + (py - s.ay) * dy + (pz - s.az) * dz) / len2
        t = t.coerceIn(0f, 1f)
        val cx = s.ax + dx * t - px; val cy = s.ay + dy * t - py; val cz = s.az + dz * t - pz
        return sqrt(cx * cx + cy * cy + cz * cz)
    }

    /** Inverse-distance weights to the 4 nearest bones (smooth blending around joints). */
    fun autoWeights(worldPos: FloatArray, boneIds: List<String>, segs: List<SkinSegment>): SkinData {
        val n = worldPos.size / 3
        val nb = boneIds.size
        require(nb in 1..127) { "Between 1 and 127 bones are required" }
        val idx = ByteArray(n * 4)
        val w = FloatArray(n * 4)
        val dist = FloatArray(nb)
        for (v in 0 until n) {
            java.util.Arrays.fill(dist, Float.MAX_VALUE)
            val px = worldPos[v * 3]; val py = worldPos[v * 3 + 1]; val pz = worldPos[v * 3 + 2]
            for (s in segs) {
                val d = distToSegment(px, py, pz, s)
                if (d < dist[s.bone]) dist[s.bone] = d
            }
            val order = (0 until nb).sortedBy { dist[it] }.take(4)
            var sum = 0f
            val raw = FloatArray(4)
            for ((k, b) in order.withIndex()) {
                val d = dist[b] + 0.02f
                raw[k] = 1f / (d * d * d)
                sum += raw[k]
            }
            for ((k, b) in order.withIndex()) {
                val wt = raw[k] / sum
                idx[v * 4 + k] = b.toByte()
                w[v * 4 + k] = if (wt < 0.02f) 0f else wt
            }
            var s2 = 0f
            for (k in 0..3) s2 += w[v * 4 + k]
            if (s2 > 0f) for (k in 0..3) w[v * 4 + k] /= s2
        }
        return SkinData(boneIds, idx, w)
    }

    /** World-space deformed positions: sum(w_i * Skin_i * (Model * p)). mats are column-major 4x4 or null (= identity). */
    fun deform(pos: FloatArray, model: FloatArray, skin: SkinData, mats: List<FloatArray?>, out: FloatArray) {
        val n = pos.size / 3
        for (v in 0 until n) {
            val x = pos[v * 3]; val y = pos[v * 3 + 1]; val z = pos[v * 3 + 2]
            val wx = model[0] * x + model[4] * y + model[8] * z + model[12]
            val wy = model[1] * x + model[5] * y + model[9] * z + model[13]
            val wz = model[2] * x + model[6] * y + model[10] * z + model[14]
            var ox = 0f; var oy = 0f; var oz = 0f; var tot = 0f
            for (k in 0..3) {
                val wt = skin.w[v * 4 + k]
                if (wt <= 0f) continue
                val m = mats.getOrNull(skin.idx[v * 4 + k].toInt())
                tot += wt
                if (m == null) { ox += wt * wx; oy += wt * wy; oz += wt * wz }
                else {
                    ox += wt * (m[0] * wx + m[4] * wy + m[8] * wz + m[12])
                    oy += wt * (m[1] * wx + m[5] * wy + m[9] * wz + m[13])
                    oz += wt * (m[2] * wx + m[6] * wy + m[10] * wz + m[14])
                }
            }
            if (tot <= 0f) { ox = wx; oy = wy; oz = wz } else if (abs(tot - 1f) > 1e-4f) { ox /= tot; oy /= tot; oz /= tot }
            out[v * 3] = ox; out[v * 3 + 1] = oy; out[v * 3 + 2] = oz
        }
    }
}
