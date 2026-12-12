package com.fatih.fatixpaint.core

import android.opengl.Matrix
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentSkipListMap
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.cos

class Bone(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var parentId: String?,
    val pos: FloatArray = floatArrayOf(0f, 0f, 0f),
    val rot: FloatArray = floatArrayOf(0f, 0f, 0f),
    val scl: FloatArray = floatArrayOf(1f, 1f, 1f)
)

class BoneKey(val pos: FloatArray, val rot: FloatArray, val scl: FloatArray) {
    fun copy() = BoneKey(pos.copyOf(), rot.copyOf(), scl.copyOf())
}

class Clip(
    val id: String = UUID.randomUUID().toString(),
    var name: String,
    var length: Int = 30,
    var fps: Int = 24,
    var loop: Boolean = true,
    val tracks: ConcurrentHashMap<String, ConcurrentSkipListMap<Int, BoneKey>> = ConcurrentHashMap()
)

object Rig {
    fun activeClip(s: Scene3D): Clip? = s.clips.firstOrNull { it.id == s.activeClipId }

    fun local(pos: FloatArray, rot: FloatArray, scl: FloatArray): FloatArray {
        val m = FloatArray(16)
        Matrix.setIdentityM(m, 0)
        Matrix.translateM(m, 0, pos[0], pos[1], pos[2])
        Matrix.rotateM(m, 0, rot[1], 0f, 1f, 0f)
        Matrix.rotateM(m, 0, rot[0], 1f, 0f, 0f)
        Matrix.rotateM(m, 0, rot[2], 0f, 0f, 1f)
        Matrix.scaleM(m, 0, scl[0], scl[1], scl[2])
        return m
    }

    private fun lerp(a: FloatArray, b: FloatArray, t: Float) = FloatArray(3) { a[it] + (b[it] - a[it]) * t }

    fun evalKey(clip: Clip, boneId: String, t: Float): BoneKey? {
        val tr = clip.tracks[boneId] ?: return null
        if (tr.isEmpty()) return null
        val tf = floor(t).toInt()
        var a = tr.floorEntry(tf)
        var b = tr.higherEntry(tf)
        val fa: Float
        val fb: Float
        if (a == null) {
            if (!clip.loop) return tr.firstEntry().value.copy()
            a = tr.lastEntry()
            fa = a.key - clip.length.toFloat()
        } else fa = a.key.toFloat()
        if (b == null) {
            if (!clip.loop) return a!!.value.copy()
            b = tr.firstEntry()
            fb = b.key + clip.length.toFloat()
        } else fb = b.key.toFloat()
        val ka = a!!.value
        val kb = b!!.value
        val d = fb - fa
        val al = if (d <= 0f) 0f else ((t - fa) / d).coerceIn(0f, 1f)
        return BoneKey(lerp(ka.pos, kb.pos, al), lerp(ka.rot, kb.rot, al), lerp(ka.scl, kb.scl, al))
    }

    /** Pose of a bone at the scene's current time (rest pose unless an animation clip is active). */
    fun poseOf(s: Scene3D, b: Bone): BoneKey {
        val rest = BoneKey(b.pos.copyOf(), b.rot.copyOf(), b.scl.copyOf())
        if (!s.useClip) return rest
        val clip = activeClip(s) ?: return rest
        return evalKey(clip, b.id, s.frame) ?: rest
    }

    class State(val restWorld: Map<String, FloatArray>, val poseWorld: Map<String, FloatArray>)

    fun compute(s: Scene3D): State {
        val rest = HashMap<String, FloatArray>()
        val pose = HashMap<String, FloatArray>()
        val ident = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        for (b in s.bones) {
            val pr = b.parentId?.let { rest[it] } ?: ident
            val pp = b.parentId?.let { pose[it] } ?: ident
            val rw = FloatArray(16)
            Matrix.multiplyMM(rw, 0, pr, 0, local(b.pos, b.rot, b.scl), 0)
            rest[b.id] = rw
            val k = poseOf(s, b)
            val pw = FloatArray(16)
            Matrix.multiplyMM(pw, 0, pp, 0, local(k.pos, k.rot, k.scl), 0)
            pose[b.id] = pw
        }
        return State(rest, pose)
    }

    /** boneId -> poseWorld * inverse(restWorld); apply to an object authored in the rest pose. */
    fun skinMatrices(s: Scene3D, st: State = compute(s)): Map<String, FloatArray> {
        val out = HashMap<String, FloatArray>()
        for (b in s.bones) {
            val inv = FloatArray(16)
            val m = FloatArray(16)
            if (Matrix.invertM(inv, 0, st.restWorld[b.id]!!, 0)) {
                Matrix.multiplyMM(m, 0, st.poseWorld[b.id]!!, 0, inv, 0)
            } else Matrix.setIdentityM(m, 0)
            out[b.id] = m
        }
        return out
    }

    // ---------- inverse kinematics (numeric Jacobian transpose) ----------

    fun path(s: Scene3D, id: String): List<Bone> {
        val map = s.bones.associateBy { it.id }
        val out = ArrayList<Bone>()
        var cur = map[id]
        var guard = 0
        while (cur != null && guard++ < 100) {
            out.add(cur)
            cur = cur.parentId?.let { map[it] }
        }
        out.reverse()
        return out
    }

    private fun fkEnd(path: List<Bone>, poses: List<BoneKey>, chainStart: Int, params: FloatArray?): FloatArray {
        var w = FloatArray(16).also { Matrix.setIdentityM(it, 0) }
        for (i in path.indices) {
            val k = poses[i]
            val rot = if (params != null && i >= chainStart && i < path.size - 1) {
                val o = (i - chainStart) * 3
                floatArrayOf(params[o], params[o + 1], params[o + 2])
            } else k.rot
            val n = FloatArray(16)
            Matrix.multiplyMM(n, 0, w, 0, local(k.pos, rot, k.scl), 0)
            w = n
        }
        return floatArrayOf(w[12], w[13], w[14])
    }

    fun endPosition(s: Scene3D, path: List<Bone>): FloatArray =
        fkEnd(path, path.map { poseOf(s, it) }, 0, null)

    /** Returns new rotations (3 per chain bone, parents of the end bone, nearest last) or null if no chain. */
    fun solveIk(s: Scene3D, path: List<Bone>, chainLen: Int, target: FloatArray): Pair<List<Bone>, FloatArray>? {
        val n = minOf(chainLen, path.size - 1)
        if (n < 1) return null
        val chainStart = path.size - 1 - n
        val poses = path.map { poseOf(s, it) }
        val p = FloatArray(n * 3)
        for (i in 0 until n) for (a in 0..2) p[i * 3 + a] = poses[chainStart + i].rot[a]
        val eps = 0.5f
        for (iter in 0 until 40) {
            val end = fkEnd(path, poses, chainStart, p)
            val ex = target[0] - end[0]; val ey = target[1] - end[1]; val ez = target[2] - end[2]
            if (ex * ex + ey * ey + ez * ez < 1e-6f) break
            val j = Array(p.size) { FloatArray(3) }
            for (i in p.indices) {
                val q = p.copyOf()
                q[i] += eps
                val e2 = fkEnd(path, poses, chainStart, q)
                j[i][0] = (e2[0] - end[0]) / eps; j[i][1] = (e2[1] - end[1]) / eps; j[i][2] = (e2[2] - end[2]) / eps
            }
            val g = FloatArray(p.size) { j[it][0] * ex + j[it][1] * ey + j[it][2] * ez }
            var jx = 0f; var jy = 0f; var jz = 0f
            for (i in p.indices) { jx += j[i][0] * g[i]; jy += j[i][1] * g[i]; jz += j[i][2] * g[i] }
            val alpha = (ex * jx + ey * jy + ez * jz) / (jx * jx + jy * jy + jz * jz + 1e-9f)
            for (i in p.indices) p[i] += (alpha * g[i]).coerceIn(-10f, 10f)
        }
        return Pair(path.subList(chainStart, path.size - 1), p)
    }
}

/** Builds a ready-to-animate humanoid: 20 bones, rigidly skinned body parts, 11 keyframed clips. */
object CharacterFactory {
    private class Delta(val rot: FloatArray, val pos: FloatArray, val scl: FloatArray)

    private fun d(rx: Float = 0f, ry: Float = 0f, rz: Float = 0f, px: Float = 0f, py: Float = 0f, pz: Float = 0f,
                  sx: Float = 1f, sy: Float = 1f, sz: Float = 1f) =
        Delta(floatArrayOf(rx, ry, rz), floatArrayOf(px, py, pz), floatArrayOf(sx, sy, sz))

    fun addHumanoid(scene: Scene3D) {
        val ids = HashMap<String, String>()
        fun bone(name: String, parent: String?, x: Float, y: Float, z: Float) {
            val b = Bone(name = name, parentId = parent?.let { ids[it] }, pos = floatArrayOf(x, y, z))
            ids[name] = b.id
            scene.bones.add(b)
        }
        bone("hips", null, 0f, 0.95f, 0f)
        bone("spine", "hips", 0f, 0.15f, 0f)
        bone("chest", "spine", 0f, 0.2f, 0f)
        bone("neck", "chest", 0f, 0.2f, 0f)
        bone("head", "neck", 0f, 0.1f, 0f)
        bone("eyeL", "head", 0.08f, 0.12f, 0.13f)
        bone("eyeR", "head", -0.08f, 0.12f, 0.13f)
        bone("mouth", "head", 0f, 0.04f, 0.12f)
        for ((sfx, sx) in listOf("L" to 1f, "R" to -1f)) {
            bone("arm$sfx", "chest", 0.22f * sx, 0.15f, 0f)
            bone("foreArm$sfx", "arm$sfx", 0f, -0.28f, 0f)
            bone("hand$sfx", "foreArm$sfx", 0f, -0.26f, 0f)
            bone("leg$sfx", "hips", 0.1f * sx, 0f, 0f)
            bone("shin$sfx", "leg$sfx", 0f, -0.45f, 0f)
            bone("foot$sfx", "shin$sfx", 0f, -0.45f, 0f)
        }
        val skin = 0xFFF1C27D.toInt(); val shirt = 0xFF3B82F6.toInt(); val pants = 0xFF1E293B.toInt(); val dark = 0xFF111111.toInt()
        fun part(name: String, kind: MeshKind, bone: String, x: Float, y: Float, z: Float, sx: Float, sy: Float, sz: Float, color: Int) {
            scene.objects.add(SceneObject(name = name, kind = kind, pos = floatArrayOf(x, y, z), scale = floatArrayOf(sx, sy, sz),
                material = Material3D(color = color, roughness = 0.7f), boneId = ids[bone]))
        }
        part("Pelvis", MeshKind.CUBE, "hips", 0f, 0.98f, 0f, 0.3f, 0.18f, 0.2f, pants)
        part("Torso", MeshKind.CUBE, "chest", 0f, 1.22f, 0f, 0.38f, 0.45f, 0.2f, shirt)
        part("Neck", MeshKind.CYLINDER, "neck", 0f, 1.53f, 0f, 0.08f, 0.1f, 0.08f, skin)
        part("Head", MeshKind.SPHERE, "head", 0f, 1.72f, 0f, 0.26f, 0.3f, 0.28f, skin)
        part("Eye L", MeshKind.SPHERE, "eyeL", 0.08f, 1.72f, 0.13f, 0.06f, 0.06f, 0.06f, dark)
        part("Eye R", MeshKind.SPHERE, "eyeR", -0.08f, 1.72f, 0.13f, 0.06f, 0.06f, 0.06f, dark)
        part("Mouth", MeshKind.CUBE, "mouth", 0f, 1.64f, 0.12f, 0.1f, 0.02f, 0.02f, 0xFF8B1A1A.toInt())
        for ((sfx, sx) in listOf("L" to 1f, "R" to -1f)) {
            part("Upper arm $sfx", MeshKind.CYLINDER, "arm$sfx", 0.22f * sx, 1.31f, 0f, 0.09f, 0.28f, 0.09f, shirt)
            part("Forearm $sfx", MeshKind.CYLINDER, "foreArm$sfx", 0.22f * sx, 1.04f, 0f, 0.08f, 0.26f, 0.08f, skin)
            part("Hand $sfx", MeshKind.SPHERE, "hand$sfx", 0.22f * sx, 0.88f, 0f, 0.1f, 0.1f, 0.1f, skin)
            part("Thigh $sfx", MeshKind.CYLINDER, "leg$sfx", 0.1f * sx, 0.725f, 0f, 0.13f, 0.45f, 0.13f, pants)
            part("Shin $sfx", MeshKind.CYLINDER, "shin$sfx", 0.1f * sx, 0.275f, 0f, 0.11f, 0.45f, 0.11f, pants)
            part("Foot $sfx", MeshKind.CUBE, "foot$sfx", 0.1f * sx, 0.03f, 0.07f, 0.12f, 0.06f, 0.26f, dark)
        }

        fun clip(name: String, len: Int, fps: Int, loop: Boolean, frames: List<Int>, f: (Int) -> Map<String, Delta>) {
            val c = Clip(name = name, length = len, fps = fps, loop = loop)
            for (fr in frames) for ((bn, dl) in f(fr)) {
                val b = scene.bones.first { it.id == ids[bn] }
                val tr = c.tracks.getOrPut(b.id) { ConcurrentSkipListMap() }
                tr[fr] = BoneKey(
                    FloatArray(3) { b.pos[it] + dl.pos[it] }, FloatArray(3) { b.rot[it] + dl.rot[it] },
                    FloatArray(3) { b.scl[it] * dl.scl[it] }
                )
            }
            scene.clips.add(c)
        }
        fun ph(f: Int, len: Int) = (2.0 * PI * f / len).toFloat()
        fun every(len: Int, step: Int) = (0 until len step step).toList()

        clip("Stand", 48, 24, true, every(48, 4)) { f ->
            val p = ph(f, 48)
            mapOf("spine" to d(rx = 1.5f * sin(p)), "chest" to d(rx = sin(p)), "head" to d(rx = -sin(p)),
                "armL" to d(rz = 2f + sin(p)), "armR" to d(rz = -2f - sin(p)))
        }
        clip("Walk", 24, 24, true, every(24, 2)) { f ->
            val p = ph(f, 24)
            mapOf("legL" to d(rx = 30f * sin(p)), "legR" to d(rx = -30f * sin(p)),
                "shinL" to d(rx = 30f * max(0f, -cos(p))), "shinR" to d(rx = 30f * max(0f, cos(p))),
                "armL" to d(rx = -25f * sin(p)), "armR" to d(rx = 25f * sin(p)),
                "foreArmL" to d(rx = -20f), "foreArmR" to d(rx = -20f),
                "hips" to d(py = 0.03f * cos(2f * p)), "spine" to d(ry = 5f * sin(p)))
        }
        clip("Run", 16, 24, true, every(16, 2)) { f ->
            val p = ph(f, 16)
            mapOf("legL" to d(rx = 50f * sin(p)), "legR" to d(rx = -50f * sin(p)),
                "shinL" to d(rx = 70f * max(0f, -cos(p))), "shinR" to d(rx = 70f * max(0f, cos(p))),
                "armL" to d(rx = -45f * sin(p)), "armR" to d(rx = 45f * sin(p)),
                "foreArmL" to d(rx = -80f), "foreArmR" to d(rx = -80f),
                "hips" to d(py = 0.06f * cos(2f * p)), "spine" to d(rx = 10f, ry = 8f * sin(p)))
        }
        fun jump(hy: Float, leg: Float, shin: Float, arm: Float) = mapOf(
            "hips" to d(py = hy), "legL" to d(rx = leg), "legR" to d(rx = leg),
            "shinL" to d(rx = shin), "shinR" to d(rx = shin), "armL" to d(rx = arm), "armR" to d(rx = arm))
        val jumpKeys = mapOf(0 to jump(0f, 0f, 0f, 0f), 6 to jump(-0.12f, -45f, 80f, 30f), 12 to jump(0.45f, -15f, 25f, -120f),
            20 to jump(0.3f, -10f, 20f, -60f), 26 to jump(-0.1f, -35f, 65f, 20f), 29 to jump(0f, 0f, 0f, 0f))
        clip("Jump", 30, 24, false, jumpKeys.keys.sorted()) { f -> jumpKeys.getValue(f) }
        clip("Turn", 36, 24, false, listOf(0, 9, 18, 27, 35)) { f ->
            val p = ph(f, 18)
            mapOf("hips" to d(ry = 360f * f / 35f), "legL" to d(rx = 20f * sin(p)), "legR" to d(rx = -20f * sin(p)),
                "shinL" to d(rx = 15f * max(0f, -cos(p))), "shinR" to d(rx = 15f * max(0f, cos(p))))
        }
        clip("Hand wave", 24, 24, true, every(24, 2)) { f ->
            val p = ph(f, 24)
            mapOf("armR" to d(rz = -120f), "foreArmR" to d(rz = -20f + 25f * sin(p)), "handR" to d(rz = 15f * sin(2f * p)))
        }
        clip("Head look", 36, 24, true, every(36, 3)) { f ->
            val p = ph(f, 36)
            mapOf("head" to d(rx = 5f * sin(2f * p), ry = 35f * sin(p)), "neck" to d(ry = 10f * sin(p)))
        }
        clip("Blink", 48, 24, true, listOf(0, 6, 8, 10)) { f ->
            val v = if (f == 8) 0.1f else 1f
            mapOf("eyeL" to d(sy = v), "eyeR" to d(sy = v))
        }
        clip("Talk", 24, 24, true, every(24, 2)) { f ->
            val p = ph(f, 24)
            mapOf("mouth" to d(sx = 1f - 0.1f * abs(sin(2f * p)), sy = 1f + 3f * abs(sin(2f * p))))
        }
        clip("Smile", 2, 24, false, listOf(0, 1)) { _ ->
            mapOf("mouth" to d(sx = 1.7f, sy = 1.3f, py = 0.005f), "eyeL" to d(sy = 0.8f), "eyeR" to d(sy = 0.8f))
        }
        clip("Surprise", 2, 24, false, listOf(0, 1)) { _ ->
            mapOf("mouth" to d(sx = 0.6f, sy = 6f), "eyeL" to d(sx = 1.4f, sy = 1.4f, sz = 1.4f), "eyeR" to d(sx = 1.4f, sy = 1.4f, sz = 1.4f))
        }
        scene.activeClipId = scene.clips.firstOrNull { it.name == "Walk" }?.id
    }
}
