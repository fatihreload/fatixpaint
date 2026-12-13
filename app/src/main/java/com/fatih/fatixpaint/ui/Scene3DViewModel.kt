package com.fatih.fatixpaint.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.first
import com.fatih.fatixpaint.FatiXApp
import android.opengl.Matrix
import android.os.SystemClock
import androidx.compose.runtime.mutableFloatStateOf
import com.fatih.fatixpaint.core.Bone
import com.fatih.fatixpaint.core.BoneKey
import com.fatih.fatixpaint.core.CharacterFactory
import com.fatih.fatixpaint.core.Clip
import com.fatih.fatixpaint.core.Rig
import com.fatih.fatixpaint.core.Cam3D
import com.fatih.fatixpaint.core.MeshKind
import com.fatih.fatixpaint.core.Scene3D
import com.fatih.fatixpaint.core.SceneObject
import com.fatih.fatixpaint.data.ProjectEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.util.UUID
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class TransformMode(val label: String) { ORBIT("Orbit"), MOVE("Move"), ROTATE("Rotate"), SCALE("Scale"), IK("IK") }

enum class Workspace { MODEL, RIG }

class Scene3DViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as FatiXApp).repository

    var loaded by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var projectName by mutableStateOf("")
    var scene: Scene3D? = null; private set
    var revision by mutableIntStateOf(0); private set
    var selectedId by mutableStateOf<String?>(null)
    var mode by mutableStateOf(TransformMode.ORBIT)
    var saving by mutableStateOf(false); private set

    private var entity: ProjectEntity? = null
    private var loadStarted = false
    private var autosaveJob: Job? = null
    private var autosaveMs = 2000L
    private var dirty = false
    private val maxObjects = 200

    fun load(projectId: String) {
        if (loadStarted) return
        loadStarted = true
        viewModelScope.launch {
            try {
                val e = repo.get(projectId) ?: throw IOException("Project not found")
                val s = withContext(Dispatchers.IO) { repo.loadScene(projectId) }
                entity = e
                projectName = e.name
                scene = s
                autosaveMs = (getApplication<Application>() as FatiXApp).settings.autosaveMs.first()
                loaded = true
            } catch (t: Throwable) {
                error = "Could not open project: ${t.message}"
            }
        }
    }

    fun selected(): SceneObject? = scene?.objects?.firstOrNull { it.id == selectedId }

    private fun markDirty() {
        dirty = true
        autosaveJob?.cancel()
        if (autosaveMs <= 0L) return
        autosaveJob = viewModelScope.launch {
            delay(autosaveMs)
            save()
        }
    }

    fun saveIfDirty(onDone: () -> Unit = {}) {
        if (dirty) save(onDone) else onDone()
    }

    fun changed() {
        revision++
        markDirty()
    }

    private var host: (() -> Unit)? = null

    /** Embedded mode (hybrid project): the scene belongs to the host; saving just notifies it. */
    fun attachEmbedded(s: Scene3D, title: String, onChanged: () -> Unit) {
        if (loadStarted) return
        loadStarted = true
        scene = s
        projectName = title
        host = onChanged
        loaded = true
    }

    fun save(onDone: () -> Unit = {}) {
        host?.let { it(); dirty = false; onDone(); return }
        val s = scene
        val e = entity
        if (s == null || e == null) { onDone(); return }
        autosaveJob?.cancel()
        val json = s.toJson()
        val used = s.usedTextureIds()
        val tex = HashMap<String, Bitmap>()
        used.forEach { id -> s.textures[id]?.let { tex[id] = it } }
        val name = projectName
        viewModelScope.launch {
            saving = true
            try {
                repo.saveScene(e.copy(name = name), json, tex)
                dirty = false
            } catch (t: Throwable) {
                error = "Save failed: ${t.message}"
            } finally {
                saving = false
                onDone()
            }
        }
    }

    fun release() {
        autosaveJob?.cancel()
        playJob?.cancel()
        playing = false
        loaded = false
        scene = null
    }

    // ---------- objects ----------

    fun addObject(kind: MeshKind) {
        val s = scene ?: return
        if (s.objects.size >= maxObjects) { message = "Object limit reached ($maxObjects)"; return }
        val n = s.objects.count { it.kind == kind } + 1
        val y = if (kind == MeshKind.PLANE) 0f else 0.5f
        val o = SceneObject(name = "${kind.label} $n", kind = kind, pos = floatArrayOf(s.camera.target[0], y, s.camera.target[2]))
        s.objects.add(o)
        selectedId = o.id
        changed()
    }

    fun deleteSelected() {
        val s = scene ?: return
        val o = selected() ?: return
        s.objects.remove(o)
        selectedId = null
        changed()
    }

    fun duplicateSelected() {
        val s = scene ?: return
        val o = selected() ?: return
        if (s.objects.size >= maxObjects) { message = "Object limit reached ($maxObjects)"; return }
        val m = o.material
        val c = SceneObject(
            name = "${o.name} copy", kind = o.kind, pos = o.pos.copyOf().also { it[0] += 0.5f },
            rot = o.rot.copyOf(), scale = o.scale.copyOf(), visible = o.visible,
            material = com.fatih.fatixpaint.core.Material3D(m.color, m.roughness, m.metallic, m.emission, m.alpha, m.texture)
        )
        s.objects.add(c)
        selectedId = c.id
        changed()
    }

    fun rename(o: SceneObject, name: String) { o.name = name.ifBlank { o.kind.label }; changed() }
    fun toggleVisible(o: SceneObject) { o.visible = !o.visible; changed() }

    // ---------- textures ----------

    fun importTexture(uri: Uri) {
        val s = scene ?: return
        val o = selected() ?: return
        viewModelScope.launch {
            try {
                val bmp = withContext(Dispatchers.IO) {
                    val cr = getApplication<Application>().contentResolver
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    cr.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
                    var sample = 1
                    while (bounds.outWidth / sample > 1024 || bounds.outHeight / sample > 1024) sample *= 2
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    cr.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, opts) }
                } ?: throw IOException("Cannot read this image")
                val id = UUID.randomUUID().toString()
                s.textures[id] = bmp
                o.material.texture = id
                changed()
            } catch (t: Throwable) {
                error = "Texture import failed: ${t.message}"
            }
        }
    }

    fun removeTexture() {
        selected()?.material?.texture = null
        changed()
    }

    // ---------- camera / interaction ----------

    fun viewPreset(name: String) {
        val c = scene?.camera ?: return
        when (name) {
            "Persp" -> c.ortho = false
            "Front" -> { c.yaw = 0f; c.pitch = 0f; c.ortho = true }
            "Right" -> { c.yaw = 90f; c.pitch = 0f; c.ortho = true }
            "Top" -> { c.yaw = 0f; c.pitch = 89f; c.ortho = true }
        }
        revision++
        markDirty()
    }

    fun resetCamera() {
        val c = scene?.camera ?: return
        c.yaw = 35f; c.pitch = 25f; c.dist = 6f; c.ortho = false
        c.target[0] = 0f; c.target[1] = 0f; c.target[2] = 0f
        revision++
        markDirty()
    }

    fun orbit(dx: Float, dy: Float) {
        val c = scene?.camera ?: return
        c.yaw -= dx * 0.4f
        c.pitch = (c.pitch + dy * 0.4f).coerceIn(-89f, 89f)
        revision++
    }

    fun zoom(factor: Float) {
        val c = scene?.camera ?: return
        c.dist = (c.dist / factor).coerceIn(0.5f, 100f)
        revision++
    }

    private fun camVectors(): Array<FloatArray> {
        val c = scene!!.camera
        val y = c.yaw * (PI.toFloat() / 180f)
        val p = c.pitch * (PI.toFloat() / 180f)
        val fx = -cos(p) * sin(y); val fy = -sin(p); val fz = -cos(p) * cos(y)
        val rx = cos(y); val ry = 0f; val rz = -sin(y)
        val ux = ry * fz - rz * fy
        val uy = rz * fx - rx * fz
        val uz = rx * fy - ry * fx
        val ul = sqrt(ux * ux + uy * uy + uz * uz).coerceAtLeast(1e-6f)
        return arrayOf(floatArrayOf(rx, ry, rz), floatArrayOf(ux / ul, uy / ul, uz / ul))
    }

    fun panCamera(dx: Float, dy: Float, viewH: Float) {
        val c = scene?.camera ?: return
        val (r, u) = camVectors().let { it[0] to it[1] }
        val k = c.dist * 0.828f / viewH
        for (i in 0..2) c.target[i] += -r[i] * dx * k + u[i] * dy * k
        revision++
    }

    fun dragTransform(dx: Float, dy: Float, viewH: Float) {
        if (workspace == Workspace.RIG) { rigDrag(dx, dy, viewH); return }
        val o = selected() ?: return
        val c = scene?.camera ?: return
        when (mode) {
            TransformMode.MOVE -> {
                val (r, u) = camVectors().let { it[0] to it[1] }
                val k = c.dist * 0.828f / viewH
                for (i in 0..2) o.pos[i] += r[i] * dx * k - u[i] * dy * k
            }
            TransformMode.ROTATE -> {
                o.rot[1] = wrap(o.rot[1] + dx * 0.5f)
                o.rot[0] = wrap(o.rot[0] + dy * 0.5f)
            }
            TransformMode.SCALE -> {
                val f = (1f - dy * 0.005f).coerceIn(0.5f, 2f)
                for (i in 0..2) o.scale[i] = (o.scale[i] * f).coerceIn(0.05f, 20f)
            }
            else -> return
        }
        revision++
        markDirty()
    }

    private fun wrap(a: Float): Float {
        var v = a
        while (v > 180f) v -= 360f
        while (v < -180f) v += 360f
        return v
    }

    fun pick(px: Float, py: Float, vw: Float, vh: Float) {
        val s = scene ?: return
        val vp = Cam3D.viewProj(s.camera, vw / vh)
        val (ro, rd) = Cam3D.ray(vp, px / vw * 2f - 1f, 1f - py / vh * 2f)
        val skins = if (s.bones.isNotEmpty()) Rig.skinMatrices(s) else emptyMap()
        var best: SceneObject? = null
        var bt = Float.MAX_VALUE
        for (o in s.objects) {
            if (!o.visible) continue
            val t = Cam3D.hit(o, ro, rd, o.boneId?.let { skins[it] }) ?: continue
            if (t < bt) { bt = t; best = o }
        }
        selectedId = best?.id
        revision++
    }

    // ================= Phase 4: rig & character animation =================

    var workspace by mutableStateOf(Workspace.MODEL); private set
    var selectedBoneId by mutableStateOf<String?>(null)
    var playing by mutableStateOf(false); private set
    var frameTick by mutableIntStateOf(0); private set
    private var playJob: Job? = null
    private var ikTarget: FloatArray? = null

    fun activeClip(): Clip? = scene?.let { Rig.activeClip(it) }
    fun selectedBone(): Bone? = scene?.bones?.firstOrNull { it.id == selectedBoneId }
    val animateMode: Boolean get() = scene?.useClip == true

    fun switchWorkspace(w: Workspace) {
        stopPlay()
        workspace = w
        mode = TransformMode.ORBIT
        if (w == Workspace.MODEL) scene?.useClip = false
        revision++
    }

    fun setAnimate(on: Boolean) {
        val s = scene ?: return
        if (on && activeClip() == null) { message = "Create or select a clip first (Clips)"; return }
        if (!on) stopPlay()
        s.useClip = on
        ikTarget = null
        revision++
        frameTick++
    }

    fun showBones(v: Boolean) { scene?.rigVisible = v; revision++ }

    // ----- bones -----

    fun selectBone(id: String?) { selectedBoneId = id; ikTarget = null; revision++; frameTick++ }

    fun addBone() {
        val s = scene ?: return
        if (animateMode) { message = "Switch to Setup to add bones"; return }
        val parent = selectedBone()
        val b = Bone(name = "Bone ${s.bones.size + 1}", parentId = parent?.id,
            pos = if (parent != null) floatArrayOf(0f, 0.2f, 0f) else floatArrayOf(0f, 1f, 0f))
        s.bones.add(b)
        selectedBoneId = b.id
        changed()
    }

    fun deleteBone() {
        val s = scene ?: return
        val b = selectedBone() ?: return
        if (animateMode) { message = "Switch to Setup to delete bones"; return }
        val dead = HashSet<String>()
        dead.add(b.id)
        var grew = true
        while (grew) {
            grew = false
            for (x in s.bones) {
                val pid = x.parentId
                if (pid != null && dead.contains(pid) && dead.add(x.id)) grew = true
            }
        }
        s.bones.removeAll { it.id in dead }
        s.objects.forEach { o -> val bid = o.boneId; if (bid != null && dead.contains(bid)) o.boneId = null }
        s.clips.forEach { c -> dead.forEach { c.tracks.remove(it) } }
        selectedBoneId = null
        changed()
    }

    fun renameBone(b: Bone, name: String) { b.name = name.ifBlank { "Bone" }; changed() }

    fun bindSelectedObject() {
        val o = selected() ?: run { message = "Select an object first (Model tab)"; return }
        val b = selectedBone() ?: run { message = "Select a bone first"; return }
        if (animateMode) { message = "Switch to Setup before binding"; return }
        o.boneId = b.id
        changed()
        message = "${o.name} bound to ${b.name}"
    }

    fun unbindSelectedObject() {
        val o = selected() ?: return
        o.boneId = null
        changed()
    }

    fun addCharacter() {
        val s = scene ?: return
        if (s.bones.isNotEmpty()) { message = "This scene already has a skeleton"; return }
        if (s.objects.size + 20 > maxObjects) { message = "Not enough free object slots"; return }
        s.useClip = false
        CharacterFactory.addHumanoid(s)
        selectedBoneId = s.bones.firstOrNull()?.id
        s.frame = 0f
        changed()
        message = "Humanoid added: 20 bones, 11 animation clips"
    }

    // ----- clips -----

    fun newClip() {
        val s = scene ?: return
        val c = Clip(name = "Clip ${s.clips.size + 1}")
        s.clips.add(c)
        s.activeClipId = c.id
        s.frame = 0f
        changed()
        frameTick++
    }

    fun selectClip(id: String) {
        val s = scene ?: return
        stopPlay()
        s.activeClipId = id
        s.frame = 0f
        revision++
        frameTick++
        markDirty()
    }

    fun deleteClip() {
        val s = scene ?: return
        val c = activeClip() ?: return
        stopPlay()
        s.clips.remove(c)
        s.activeClipId = s.clips.firstOrNull()?.id
        if (s.activeClipId == null) s.useClip = false
        s.frame = 0f
        changed()
        frameTick++
    }

    fun duplicateClip() {
        val s = scene ?: return
        val c = activeClip() ?: return
        val n = Clip(name = "${c.name} copy", length = c.length, fps = c.fps, loop = c.loop)
        for ((bid, tr) in c.tracks) {
            val t2 = java.util.concurrent.ConcurrentSkipListMap<Int, BoneKey>()
            for ((f, k) in tr) t2[f] = k.copy()
            n.tracks[bid] = t2
        }
        s.clips.add(n)
        s.activeClipId = n.id
        changed()
    }

    fun renameClip(name: String) { activeClip()?.name = name.ifBlank { "Clip" }; changed() }

    fun setClipLength(n: Int) {
        val c = activeClip() ?: return
        val len = n.coerceIn(2, 240)
        c.length = len
        c.tracks.values.forEach { tr -> tr.keys.filter { it >= len }.forEach { tr.remove(it) } }
        scene?.let { if (it.frame >= len) it.frame = (len - 1).toFloat() }
        changed()
        frameTick++
    }

    fun setClipFps(v: Int) { activeClip()?.fps = v; changed() }
    fun toggleLoop() { activeClip()?.let { it.loop = !it.loop }; changed() }

    // ----- timeline & keys -----

    fun currentFrameInt(): Int = Math.round(scene?.frame ?: 0f)

    fun setFrame(f: Int) {
        val s = scene ?: return
        val c = activeClip() ?: return
        if (playing) stopPlay()
        s.frame = f.coerceIn(0, c.length - 1).toFloat()
        ikTarget = null
        revision++
        frameTick++
    }

    fun hasKey(boneId: String?, f: Int): Boolean {
        if (boneId == null) return false
        return activeClip()?.tracks?.get(boneId)?.containsKey(f) == true
    }

    private fun putKey(c: Clip, b: Bone, f: Int, k: BoneKey) {
        c.tracks.getOrPut(b.id) { java.util.concurrent.ConcurrentSkipListMap() }[f.coerceIn(0, c.length - 1)] = k
    }

    fun keyBone() {
        val s = scene ?: return
        val c = activeClip() ?: run { message = "No active clip"; return }
        val b = selectedBone() ?: run { message = "Select a bone first"; return }
        if (!s.useClip) { message = "Switch to Animate to set keys"; return }
        putKey(c, b, currentFrameInt(), Rig.poseOf(s, b))
        changed()
        frameTick++
    }

    fun keyAll() {
        val s = scene ?: return
        val c = activeClip() ?: run { message = "No active clip"; return }
        if (!s.useClip) { message = "Switch to Animate to set keys"; return }
        val f = currentFrameInt()
        s.bones.forEach { putKey(c, it, f, Rig.poseOf(s, it)) }
        changed()
        frameTick++
    }

    fun deleteKey() {
        val c = activeClip() ?: return
        val b = selectedBone() ?: return
        c.tracks[b.id]?.remove(currentFrameInt())
        changed()
        frameTick++
    }

    fun clearBoneKeys() {
        val c = activeClip() ?: return
        val b = selectedBone() ?: return
        c.tracks.remove(b.id)
        changed()
        frameTick++
    }

    // ----- pose editing -----

    fun poseOf(b: Bone): BoneKey = scene?.let { Rig.poseOf(it, b) } ?: BoneKey(b.pos, b.rot, b.scl)

    private fun writePose(b: Bone, ch: Int, vals: FloatArray) {
        val s = scene ?: return
        if (!s.useClip) {
            val dst = when (ch) { 0 -> b.pos; 1 -> b.rot; else -> b.scl }
            for (i in 0..2) dst[i] = if (ch == 2) vals[i].coerceAtLeast(0.01f) else vals[i]
        } else {
            val c = activeClip() ?: run { message = "Create or select a clip first (Clips)"; return }
            val k = Rig.poseOf(s, b)
            val dst = when (ch) { 0 -> k.pos; 1 -> k.rot; else -> k.scl }
            for (i in 0..2) dst[i] = if (ch == 2) vals[i].coerceAtLeast(0.01f) else vals[i]
            putKey(c, b, currentFrameInt(), k)
        }
    }

    /** ch: 0 position, 1 rotation (deg), 2 scale. In Animate mode this auto-keys the current frame. */
    fun editBone(b: Bone, ch: Int, axis: Int, v: Float) {
        val k = poseOf(b)
        val cur = when (ch) { 0 -> k.pos; 1 -> k.rot; else -> k.scl }.copyOf()
        cur[axis] = v
        writePose(b, ch, cur)
        changed()
        frameTick++
    }

    // ----- viewport interaction in the rig workspace -----

    private fun rigDrag(dx: Float, dy: Float, viewH: Float) {
        val s = scene ?: return
        val b = selectedBone() ?: return
        when (mode) {
            TransformMode.ROTATE -> {
                val k = poseOf(b)
                val r = k.rot.copyOf()
                r[1] += dx * 0.5f
                r[0] += dy * 0.5f
                writePose(b, 1, r)
                changed()
            }
            TransformMode.IK -> {
                val path = Rig.path(s, b.id)
                if (path.size < 2) { message = "Pick a bone that has a parent for IK"; return }
                if (ikTarget == null) ikTarget = Rig.endPosition(s, path)
                val t = ikTarget ?: return
                val (r, u) = camVectors().let { it[0] to it[1] }
                val c = s.camera
                val k = c.dist * 0.828f / viewH
                for (i in 0..2) t[i] += r[i] * dx * k - u[i] * dy * k
                val sol = Rig.solveIk(s, path, 2, t) ?: return
                sol.first.forEachIndexed { i, cb ->
                    writePose(cb, 1, floatArrayOf(sol.second[i * 3], sol.second[i * 3 + 1], sol.second[i * 3 + 2]))
                }
                changed()
            }
            else -> {}
        }
        frameTick++
    }

    fun endDrag() { ikTarget = null }

    fun pickBone(px: Float, py: Float, vw: Float, vh: Float) {
        val s = scene ?: return
        if (s.bones.isEmpty()) return
        val vp = Cam3D.viewProj(s.camera, vw / vh)
        val world = Rig.compute(s).poseWorld
        var best: String? = null
        var bd = 56f * 56f
        for (b in s.bones) {
            val w = world[b.id] ?: continue
            val out = FloatArray(4)
            Matrix.multiplyMV(out, 0, vp, 0, floatArrayOf(w[12], w[13], w[14], 1f), 0)
            if (out[3] <= 0f) continue
            val sx = (out[0] / out[3] * 0.5f + 0.5f) * vw
            val sy = (1f - (out[1] / out[3] * 0.5f + 0.5f)) * vh
            val d = (sx - px) * (sx - px) + (sy - py) * (sy - py)
            if (d < bd) { bd = d; best = b.id }
        }
        selectBone(best)
    }

    // ----- playback -----

    fun togglePlay() { if (playing) stopPlay() else startPlay() }

    private fun startPlay() {
        val s = scene ?: return
        val clip = activeClip() ?: run { message = "Select a clip first (Clips)"; return }
        s.useClip = true
        playing = true
        playJob = viewModelScope.launch {
            var last = SystemClock.elapsedRealtime()
            while (true) {
                delay(16)
                val now = SystemClock.elapsedRealtime()
                val dt = (now - last) / 1000f
                last = now
                var f = s.frame + dt * clip.fps
                if (f >= clip.length) {
                    if (clip.loop) f %= clip.length.toFloat() else {
                        s.frame = (clip.length - 1).toFloat()
                        revision++
                        frameTick++
                        playing = false
                        break
                    }
                }
                s.frame = f
                revision++
                frameTick++
            }
        }
    }

    fun stopPlay() {
        playJob?.cancel()
        playing = false
    }
}
