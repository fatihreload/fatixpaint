package com.fatih.fatixpaint.core

import android.graphics.Bitmap
import android.graphics.Color
import android.opengl.Matrix
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class MeshKind(val label: String) {
    CUBE("Cube"), SPHERE("Sphere"), CYLINDER("Cylinder"), CONE("Cone"), PLANE("Plane"), TORUS("Torus")
}

class Material3D(
    var color: Int = 0xFF8B5CF6.toInt(),
    var roughness: Float = 0.5f,
    var metallic: Float = 0f,
    var emission: Float = 0f,
    var alpha: Float = 1f,
    var texture: String? = null
)

class SceneObject(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    val kind: MeshKind,
    val pos: FloatArray = floatArrayOf(0f, 0f, 0f),
    val rot: FloatArray = floatArrayOf(0f, 0f, 0f),
    val scale: FloatArray = floatArrayOf(1f, 1f, 1f),
    var visible: Boolean = true,
    val material: Material3D = Material3D(),
    var boneId: String? = null,
    /** Editable / imported / smooth-skinned geometry. When null the object is the built-in [kind] primitive. */
    @Volatile var mesh: EditMesh? = null
)

class SceneLight(
    var yaw: Float = 40f,
    var pitch: Float = 50f,
    var intensity: Float = 1f,
    var ambient: Float = 0.25f,
    var color: Int = Color.WHITE
)

class SceneCamera(
    var yaw: Float = 35f,
    var pitch: Float = 25f,
    var dist: Float = 6f,
    val target: FloatArray = floatArrayOf(0f, 0f, 0f),
    var ortho: Boolean = false
)

class Scene3D {
    val objects = CopyOnWriteArrayList<SceneObject>()
    val light = SceneLight()
    val camera = SceneCamera()
    @Volatile var grid = true
    @Volatile var shadows = true
    @Volatile var shadowStrength = 0.35f
    val textures = ConcurrentHashMap<String, Bitmap>()
    val bones = CopyOnWriteArrayList<Bone>()
    val clips = CopyOnWriteArrayList<Clip>()
    @Volatile var activeClipId: String? = null
    @Volatile var frame: Float = 0f
    @Volatile var useClip: Boolean = false
    @Volatile var rigVisible: Boolean = true

    fun usedTextureIds(): Set<String> = objects.mapNotNull { it.material.texture }.toSet()

    private fun arr(a: FloatArray) = JSONArray().put(a[0].toDouble()).put(a[1].toDouble()).put(a[2].toDouble())

    fun toJson(): JSONObject {
        val oa = JSONArray()
        for (o in objects) {
            val m = JSONObject().put("color", o.material.color).put("roughness", o.material.roughness.toDouble())
                .put("metallic", o.material.metallic.toDouble()).put("emission", o.material.emission.toDouble())
                .put("alpha", o.material.alpha.toDouble())
            o.material.texture?.let { m.put("texture", it) }
            oa.put(JSONObject().put("id", o.id).put("name", o.name).put("kind", o.kind.name)
                .put("pos", arr(o.pos)).put("rot", arr(o.rot)).put("scale", arr(o.scale))
                .put("visible", o.visible).put("material", m).also { j ->
                    o.boneId?.let { j.put("bone", it) }
                    o.mesh?.let { j.put("mesh", meshToJson(it)) }
                })
        }
        val ba = JSONArray()
        for (b in bones) {
            val bj = JSONObject().put("id", b.id).put("name", b.name).put("pos", arr(b.pos)).put("rot", arr(b.rot)).put("scl", arr(b.scl))
            b.parentId?.let { bj.put("parent", it) }
            ba.put(bj)
        }
        val ca = JSONArray()
        for (c in clips) {
            val ta = JSONArray()
            for ((bid, tr) in c.tracks) {
                val ka = JSONArray()
                for ((f, k) in tr) ka.put(JSONObject().put("f", f).put("pos", arr(k.pos)).put("rot", arr(k.rot)).put("scl", arr(k.scl)))
                ta.put(JSONObject().put("bone", bid).put("keys", ka))
            }
            ca.put(JSONObject().put("id", c.id).put("name", c.name).put("length", c.length).put("fps", c.fps).put("loop", c.loop).put("tracks", ta))
        }
        val rigJ = JSONObject().put("bones", ba).put("clips", ca).put("frame", frame.toDouble()).put("useClip", useClip).put("showBones", rigVisible)
        activeClipId?.let { rigJ.put("activeClip", it) }
        return JSONObject().put("objects", oa).put("grid", grid).put("shadows", shadows).put("shadowStrength", shadowStrength.toDouble()).put("rig", rigJ)
            .put("light", JSONObject().put("yaw", light.yaw.toDouble()).put("pitch", light.pitch.toDouble())
                .put("intensity", light.intensity.toDouble()).put("ambient", light.ambient.toDouble()).put("color", light.color))
            .put("camera", JSONObject().put("yaw", camera.yaw.toDouble()).put("pitch", camera.pitch.toDouble())
                .put("dist", camera.dist.toDouble()).put("target", arr(camera.target)).put("ortho", camera.ortho))
    }

    companion object {
        private fun b64(b: ByteArray) = android.util.Base64.encodeToString(b, android.util.Base64.NO_WRAP)
        private fun unb64(s: String) = android.util.Base64.decode(s, android.util.Base64.NO_WRAP)

        private fun packFloats(a: FloatArray): String {
            val bb = ByteBuffer.allocate(a.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            bb.asFloatBuffer().put(a)
            return b64(bb.array())
        }

        private fun unpackFloats(s: String): FloatArray {
            val bb = ByteBuffer.wrap(unb64(s)).order(ByteOrder.LITTLE_ENDIAN)
            return FloatArray(bb.remaining() / 4).also { bb.asFloatBuffer().get(it) }
        }

        private fun packInts(a: IntArray): String {
            val bb = ByteBuffer.allocate(a.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            bb.asIntBuffer().put(a)
            return b64(bb.array())
        }

        private fun unpackInts(s: String): IntArray {
            val bb = ByteBuffer.wrap(unb64(s)).order(ByteOrder.LITTLE_ENDIAN)
            return IntArray(bb.remaining() / 4).also { bb.asIntBuffer().get(it) }
        }

        fun meshToJson(m: EditMesh): JSONObject {
            val g = m.geo
            val j = JSONObject().put("pos", packFloats(g.pos)).put("tri", packInts(g.tri)).put("smooth", m.smooth)
            m.skin?.let { sk ->
                if (sk.w.size == g.pos.size / 3 * 4) {
                    j.put("skin", JSONObject().put("bones", JSONArray(sk.bones)).put("idx", b64(sk.idx)).put("w", packFloats(sk.w)))
                }
            }
            return j
        }

        fun meshFromJson(j: JSONObject): EditMesh {
            val pos = unpackFloats(j.getString("pos"))
            val tri = unpackInts(j.getString("tri"))
            val n = pos.size / 3
            require(pos.size % 3 == 0 && tri.size % 3 == 0 && tri.all { it in 0 until n }) { "A mesh in this project is corrupt" }
            val m = EditMesh(MeshGeo(pos, tri), j.optBoolean("smooth", false))
            j.optJSONObject("skin")?.let { sj ->
                val ba = sj.getJSONArray("bones")
                val bones = List(ba.length()) { ba.getString(it) }
                val idx = unb64(sj.getString("idx"))
                val w = unpackFloats(sj.getString("w"))
                if (w.size == n * 4 && idx.size == n * 4) m.skin = SkinData(bones, idx, w)
            }
            return m
        }

        private fun readArr(j: JSONArray?, into: FloatArray) {
            if (j == null) return
            for (i in 0 until minOf(3, j.length())) into[i] = j.optDouble(i, into[i].toDouble()).toFloat()
        }

        fun default(): Scene3D {
            val s = Scene3D()
            s.objects.add(SceneObject(name = "Cube 1", kind = MeshKind.CUBE, pos = floatArrayOf(0f, 0.5f, 0f)))
            return s
        }

        fun fromJson(j: JSONObject, textures: Map<String, Bitmap>): Scene3D {
            val s = Scene3D()
            s.grid = j.optBoolean("grid", true)
            s.shadows = j.optBoolean("shadows", true)
            s.shadowStrength = j.optDouble("shadowStrength", 0.35).toFloat().coerceIn(0.05f, 0.9f)
            val oa = j.getJSONArray("objects")
            for (i in 0 until oa.length()) {
                val oj = oa.getJSONObject(i)
                val kind = MeshKind.valueOf(oj.getString("kind"))
                val mj = oj.optJSONObject("material")
                val mat = Material3D()
                if (mj != null) {
                    mat.color = mj.optInt("color", mat.color)
                    mat.roughness = mj.optDouble("roughness", 0.5).toFloat()
                    mat.metallic = mj.optDouble("metallic", 0.0).toFloat()
                    mat.emission = mj.optDouble("emission", 0.0).toFloat()
                    mat.alpha = mj.optDouble("alpha", 1.0).toFloat()
                    mat.texture = mj.optString("texture", "").ifEmpty { null }
                }
                val o = SceneObject(oj.getString("id"), oj.optString("name", kind.label), kind, visible = oj.optBoolean("visible", true), material = mat)
                readArr(oj.optJSONArray("pos"), o.pos)
                readArr(oj.optJSONArray("rot"), o.rot)
                readArr(oj.optJSONArray("scale"), o.scale)
                o.boneId = oj.optString("bone", "").ifEmpty { null }
                oj.optJSONObject("mesh")?.let { o.mesh = meshFromJson(it) }
                s.objects.add(o)
            }
            j.optJSONObject("light")?.let { l ->
                s.light.yaw = l.optDouble("yaw", 40.0).toFloat()
                s.light.pitch = l.optDouble("pitch", 50.0).toFloat()
                s.light.intensity = l.optDouble("intensity", 1.0).toFloat()
                s.light.ambient = l.optDouble("ambient", 0.25).toFloat()
                s.light.color = l.optInt("color", Color.WHITE)
            }
            j.optJSONObject("camera")?.let { c ->
                s.camera.yaw = c.optDouble("yaw", 35.0).toFloat()
                s.camera.pitch = c.optDouble("pitch", 25.0).toFloat()
                s.camera.dist = c.optDouble("dist", 6.0).toFloat()
                s.camera.ortho = c.optBoolean("ortho", false)
                readArr(c.optJSONArray("target"), s.camera.target)
            }
            j.optJSONObject("rig")?.let { r ->
                val ba = r.optJSONArray("bones")
                if (ba != null) for (i in 0 until ba.length()) {
                    val bj = ba.getJSONObject(i)
                    val b = Bone(bj.getString("id"), bj.optString("name", "bone"), bj.optString("parent", "").ifEmpty { null })
                    readArr(bj.optJSONArray("pos"), b.pos); readArr(bj.optJSONArray("rot"), b.rot)
                    val sc = floatArrayOf(1f, 1f, 1f); readArr(bj.optJSONArray("scl"), sc)
                    for (k in 0..2) b.scl[k] = sc[k]
                    s.bones.add(b)
                }
                val ca = r.optJSONArray("clips")
                if (ca != null) for (i in 0 until ca.length()) {
                    val cj = ca.getJSONObject(i)
                    val c = Clip(cj.getString("id"), cj.optString("name", "Clip"), cj.optInt("length", 30).coerceIn(2, 600),
                        cj.optInt("fps", 24).coerceIn(1, 120), cj.optBoolean("loop", true))
                    val ta = cj.optJSONArray("tracks")
                    if (ta != null) for (t in 0 until ta.length()) {
                        val tj = ta.getJSONObject(t)
                        val tr = java.util.concurrent.ConcurrentSkipListMap<Int, BoneKey>()
                        val ka = tj.getJSONArray("keys")
                        for (q in 0 until ka.length()) {
                            val kj = ka.getJSONObject(q)
                            val pos = floatArrayOf(0f, 0f, 0f); val rot = floatArrayOf(0f, 0f, 0f); val scl = floatArrayOf(1f, 1f, 1f)
                            readArr(kj.optJSONArray("pos"), pos); readArr(kj.optJSONArray("rot"), rot); readArr(kj.optJSONArray("scl"), scl)
                            tr[kj.getInt("f")] = BoneKey(pos, rot, scl)
                        }
                        c.tracks[tj.getString("bone")] = tr
                    }
                    s.clips.add(c)
                }
                s.activeClipId = r.optString("activeClip", "").ifEmpty { null }
                s.frame = r.optDouble("frame", 0.0).toFloat()
                s.useClip = false
                s.rigVisible = r.optBoolean("showBones", true)
            }
            s.textures.putAll(textures)
            return s
        }
    }
}

/** Camera / picking math shared by the renderer and the touch handling. */
object Cam3D {
    private const val DEG = 0.017453292f

    fun eye(c: SceneCamera): FloatArray {
        val y = c.yaw * DEG
        val p = c.pitch * DEG
        return floatArrayOf(
            c.target[0] + c.dist * cos(p) * sin(y),
            c.target[1] + c.dist * sin(p),
            c.target[2] + c.dist * cos(p) * cos(y)
        )
    }

    fun viewProj(c: SceneCamera, aspect: Float): FloatArray {
        val e = eye(c)
        val v = FloatArray(16)
        Matrix.setLookAtM(v, 0, e[0], e[1], e[2], c.target[0], c.target[1], c.target[2], 0f, 1f, 0f)
        val p = FloatArray(16)
        if (c.ortho) {
            val hh = c.dist * 0.414f
            Matrix.orthoM(p, 0, -hh * aspect, hh * aspect, -hh, hh, 0.05f, 500f)
        } else {
            Matrix.perspectiveM(p, 0, 45f, aspect, 0.05f, 500f)
        }
        val vp = FloatArray(16)
        Matrix.multiplyMM(vp, 0, p, 0, v, 0)
        return vp
    }

    fun lightDir(l: SceneLight): FloatArray {
        val y = l.yaw * DEG
        val p = l.pitch * DEG
        return floatArrayOf(cos(p) * sin(y), sin(p), cos(p) * cos(y))
    }

    fun modelMatrix(o: SceneObject, extra: Float = 1f): FloatArray {
        val m = FloatArray(16)
        Matrix.setIdentityM(m, 0)
        Matrix.translateM(m, 0, o.pos[0], o.pos[1], o.pos[2])
        Matrix.rotateM(m, 0, o.rot[1], 0f, 1f, 0f)
        Matrix.rotateM(m, 0, o.rot[0], 1f, 0f, 0f)
        Matrix.rotateM(m, 0, o.rot[2], 0f, 0f, 1f)
        Matrix.scaleM(m, 0, o.scale[0] * extra, o.scale[1] * extra, o.scale[2] * extra)
        return m
    }

    /** Returns (origin, direction) of the world-space ray through NDC (nx, ny). */
    fun ray(vp: FloatArray, nx: Float, ny: Float): Pair<FloatArray, FloatArray> {
        val inv = FloatArray(16)
        Matrix.invertM(inv, 0, vp, 0)
        val n = FloatArray(4)
        val f = FloatArray(4)
        Matrix.multiplyMV(n, 0, inv, 0, floatArrayOf(nx, ny, -1f, 1f), 0)
        Matrix.multiplyMV(f, 0, inv, 0, floatArrayOf(nx, ny, 1f, 1f), 0)
        for (i in 0..2) { n[i] /= n[3]; f[i] /= f[3] }
        val d = floatArrayOf(f[0] - n[0], f[1] - n[1], f[2] - n[2])
        val len = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2])
        for (i in 0..2) d[i] /= len
        return Pair(floatArrayOf(n[0], n[1], n[2]), d)
    }

    /** Ray vs the object's local bounding box. Returns hit distance or null. */
    fun hit(o: SceneObject, ro: FloatArray, rd: FloatArray, skin: FloatArray? = null): Float? {
        val base = modelMatrix(o)
        val model = if (skin != null) FloatArray(16).also { Matrix.multiplyMM(it, 0, skin, 0, base, 0) } else base
        val inv = FloatArray(16)
        if (!Matrix.invertM(inv, 0, model, 0)) return null
        val lo = FloatArray(4)
        val ld = FloatArray(4)
        Matrix.multiplyMV(lo, 0, inv, 0, floatArrayOf(ro[0], ro[1], ro[2], 1f), 0)
        Matrix.multiplyMV(ld, 0, inv, 0, floatArrayOf(rd[0], rd[1], rd[2], 0f), 0)
        val mb = o.mesh?.bounds()
        val half = if (mb != null) floatArrayOf((mb[3] - mb[0]) / 2f + 0.01f, (mb[4] - mb[1]) / 2f + 0.01f, (mb[5] - mb[2]) / 2f + 0.01f)
        else floatArrayOf(0.5f, if (o.kind == MeshKind.PLANE) 0.05f else 0.5f, 0.5f)
        if (mb != null) {
            lo[0] -= (mb[3] + mb[0]) / 2f; lo[1] -= (mb[4] + mb[1]) / 2f; lo[2] -= (mb[5] + mb[2]) / 2f
        }
        var tmin = -1e9f
        var tmax = 1e9f
        for (i in 0..2) {
            if (kotlin.math.abs(ld[i]) < 1e-8f) {
                if (lo[i] < -half[i] || lo[i] > half[i]) return null
            } else {
                var t1 = (-half[i] - lo[i]) / ld[i]
                var t2 = (half[i] - lo[i]) / ld[i]
                if (t1 > t2) { val t = t1; t1 = t2; t2 = t }
                if (t1 > tmin) tmin = t1
                if (t2 < tmax) tmax = t2
                if (tmin > tmax) return null
            }
        }
        return if (tmax < 0f) null else maxOf(tmin, 0f)
    }
}
