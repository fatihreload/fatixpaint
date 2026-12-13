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
import com.fatih.fatixpaint.core.EditMesh
import com.fatih.fatixpaint.core.SkinSegment
import com.fatih.fatixpaint.core.Skinning
import android.provider.OpenableColumns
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

enum class Workspace { MODEL, RIG, MESH }

enum class MeshSel { VERTEX, EDGE, FACE }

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
        if (workspace == Workspace.MESH) { meshDrag(dx, dy, viewH); return }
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

    @JvmName("updateWorkspace")
    fun setWorkspace(w: Workspace) {
        stopPlay()
        workspace = w
        mode = TransformMode.ORBIT
        if (w != Workspace.RIG) scene?.useClip = false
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

    fun endDrag() { ikTarget = null; meshDragUndo = false }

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

    // ================= Phase 7: mesh editing, OBJ import, smooth skinning =================

    var meshSelMode by mutableStateOf(MeshSel.VERTEX); private set
    var meshAdditive by mutableStateOf(false)
    var extrudeAmount by mutableFloatStateOf(0.2f)
    var editView by mutableStateOf<MeshEditView?>(null); private set
    var canMeshUndo by mutableStateOf(false); private set
    private var meshObjId: String? = null
    private val selV = HashSet<Int>()
    private val selE = HashSet<Long>()
    private val selF = HashSet<Int>()
    private val meshUndo = ArrayDeque<EditMesh>()
    private var meshDragUndo = false

    fun editedObject(): SceneObject? = scene?.objects?.firstOrNull { it.id == meshObjId }
    fun editedMesh(): EditMesh? = editedObject()?.mesh
    fun selectionCount(): Int = when (meshSelMode) { MeshSel.VERTEX -> selV.size; MeshSel.EDGE -> selE.size; MeshSel.FACE -> selF.size }
    fun hasMeshSelection(): Boolean = selectionCount() > 0

    private fun publishView() {
        val id = meshObjId
        editView = if (id == null) null else MeshEditView(id, meshSelMode.ordinal, selV.toSet(), selE.toSet(), selF.toSet())
        revision++
    }

    private fun clearSel() { selV.clear(); selE.clear(); selF.clear() }

    fun enterMesh() {
        val o = selected() ?: run { message = "Select an object first"; return }
        if (o.mesh == null) o.mesh = EditMesh.fromPrimitive(o.kind)
        meshObjId = o.id
        clearSel()
        meshUndo.clear()
        canMeshUndo = false
        setWorkspace(Workspace.MESH)
        publishView()
        if (o.mesh?.skin != null) message = "This mesh is skinned: vertex moves keep weights, topology edits clear them."
    }

    fun exitMesh() {
        meshObjId = null
        editView = null
        clearSel()
        setWorkspace(Workspace.MODEL)
    }

    @JvmName("updateMeshSelMode")
    fun setMeshSelMode(m: MeshSel) {
        meshSelMode = m
        clearSel()
        publishView()
    }

    private fun pushMeshUndo() {
        val m = editedMesh() ?: return
        meshUndo.addLast(m.copy())
        while (meshUndo.size > 10) meshUndo.removeFirst()
        canMeshUndo = true
    }

    fun meshUndoStep() {
        val m = editedMesh() ?: return
        val c = meshUndo.removeLastOrNull() ?: return
        m.restoreFrom(c)
        canMeshUndo = meshUndo.isNotEmpty()
        clearSel()
        changed()
        publishView()
    }

    private fun affectedVerts(): Set<Int> {
        val m = editedMesh() ?: return emptySet()
        return when (meshSelMode) {
            MeshSel.VERTEX -> selV
            MeshSel.EDGE -> selE.flatMap { listOf(EditMesh.edgeA(it), EditMesh.edgeB(it)) }.toSet()
            MeshSel.FACE -> selF.filter { it * 3 + 2 < m.tri.size }.flatMap { listOf(m.tri[it * 3], m.tri[it * 3 + 1], m.tri[it * 3 + 2]) }.toSet()
        }
    }

    fun selectAllMesh() {
        val m = editedMesh() ?: return
        clearSel()
        when (meshSelMode) {
            MeshSel.VERTEX -> for (v in 0 until m.vertexCount) selV.add(v)
            MeshSel.EDGE -> m.edges().forEach { selE.add(it) }
            MeshSel.FACE -> for (f in 0 until m.triCount) selF.add(f)
        }
        publishView()
    }

    fun clearMeshSelection() { clearSel(); publishView() }

    private fun meshChanged() {
        changed()
        publishView()
    }

    fun meshExtrude() {
        val m = editedMesh() ?: return
        if (meshSelMode != MeshSel.FACE || selF.isEmpty()) { message = "Switch to Face mode and select faces first"; return }
        pushMeshUndo()
        try {
            val keep = m.extrude(selF, extrudeAmount)
            selF.clear(); selF.addAll(keep)
            meshChanged()
        } catch (e: IllegalStateException) {
            meshUndo.removeLastOrNull()
            canMeshUndo = meshUndo.isNotEmpty()
            message = e.message
        }
    }

    fun meshDeleteFaces() {
        val m = editedMesh() ?: return
        if (meshSelMode != MeshSel.FACE || selF.isEmpty()) { message = "Switch to Face mode and select faces first"; return }
        pushMeshUndo()
        m.deleteFaces(selF)
        clearSel()
        if (m.triCount == 0) { message = "Mesh is empty now (undo to restore)" }
        meshChanged()
    }

    fun meshSubdivide() {
        val m = editedMesh() ?: return
        pushMeshUndo()
        try {
            m.subdivide()
            clearSel()
            meshChanged()
        } catch (e: IllegalStateException) {
            meshUndo.removeLastOrNull()
            canMeshUndo = meshUndo.isNotEmpty()
            message = e.message
        }
    }

    fun meshScale(f: Float) {
        val m = editedMesh() ?: return
        val v = affectedVerts()
        if (v.isEmpty()) { message = "Select something first"; return }
        pushMeshUndo()
        m.scaleVertices(v, f)
        meshChanged()
    }

    fun toggleSmooth() {
        val m = editedMesh() ?: return
        m.smooth = !m.smooth
        m.version++
        meshChanged()
    }

    private fun meshDrag(dx: Float, dy: Float, viewH: Float) {
        val s = scene ?: return
        val o = editedObject() ?: return
        val m = o.mesh ?: return
        if (mode != TransformMode.MOVE) return
        val verts = affectedVerts()
        if (verts.isEmpty()) return
        if (!meshDragUndo) { pushMeshUndo(); meshDragUndo = true }
        val (r, u) = camVectors().let { it[0] to it[1] }
        val k = s.camera.dist * 0.828f / viewH
        val wd = floatArrayOf(0f, 0f, 0f, 0f)
        for (i in 0..2) wd[i] = r[i] * dx * k - u[i] * dy * k
        val model = Cam3D.modelMatrix(o)
        val inv = FloatArray(16)
        if (!Matrix.invertM(inv, 0, model, 0)) return
        val ld = FloatArray(4)
        Matrix.multiplyMV(ld, 0, inv, 0, wd, 0)
        m.moveVertices(verts, floatArrayOf(ld[0], ld[1], ld[2]))
        changed()
    }

    private fun toggle(set: MutableSet<Int>, v: Int) { if (!set.remove(v)) set.add(v) }

    fun pickMesh(px: Float, py: Float, vw: Float, vh: Float) {
        val s = scene ?: return
        val o = editedObject() ?: return
        val m = o.mesh ?: return
        val geo = m.geo
        val p = geo.pos
        val model = Cam3D.modelMatrix(o)
        val vp = Cam3D.viewProj(s.camera, vw / vh)
        val mvp = FloatArray(16)
        Matrix.multiplyMM(mvp, 0, vp, 0, model, 0)
        val tmp = FloatArray(4)
        fun project(v: Int): FloatArray? {
            Matrix.multiplyMV(tmp, 0, mvp, 0, floatArrayOf(p[v * 3], p[v * 3 + 1], p[v * 3 + 2], 1f), 0)
            if (tmp[3] <= 1e-4f) return null
            return floatArrayOf((tmp[0] / tmp[3] * 0.5f + 0.5f) * vw, (1f - (tmp[1] / tmp[3] * 0.5f + 0.5f)) * vh)
        }
        if (!meshAdditive) clearSel()
        when (meshSelMode) {
            MeshSel.VERTEX -> {
                var best = -1
                var bd = 40f * 40f
                for (v in 0 until p.size / 3) {
                    val q = project(v) ?: continue
                    val d = (q[0] - px) * (q[0] - px) + (q[1] - py) * (q[1] - py)
                    if (d < bd) { bd = d; best = v }
                }
                if (best >= 0) toggle(selV, best)
            }
            MeshSel.EDGE -> {
                var best = -1L
                var bd = 30f * 30f
                for (key in m.edges()) {
                    val a = project(EditMesh.edgeA(key)) ?: continue
                    val b = project(EditMesh.edgeB(key)) ?: continue
                    val abx = b[0] - a[0]; val aby = b[1] - a[1]
                    val l2 = abx * abx + aby * aby
                    val t = if (l2 < 1e-6f) 0f else (((px - a[0]) * abx + (py - a[1]) * aby) / l2).coerceIn(0f, 1f)
                    val cx = a[0] + abx * t - px; val cy = a[1] + aby * t - py
                    val d = cx * cx + cy * cy
                    if (d < bd) { bd = d; best = key }
                }
                if (best >= 0L && !selE.remove(best)) selE.add(best)
            }
            MeshSel.FACE -> {
                val (ro, rd) = Cam3D.ray(vp, px / vw * 2f - 1f, 1f - py / vh * 2f)
                val inv = FloatArray(16)
                if (Matrix.invertM(inv, 0, model, 0)) {
                    val lo = FloatArray(4); val ldv = FloatArray(4)
                    Matrix.multiplyMV(lo, 0, inv, 0, floatArrayOf(ro[0], ro[1], ro[2], 1f), 0)
                    Matrix.multiplyMV(ldv, 0, inv, 0, floatArrayOf(rd[0], rd[1], rd[2], 0f), 0)
                    var best = -1
                    var bt = Float.MAX_VALUE
                    val t = geo.tri
                    for (f in 0 until t.size / 3) {
                        val a = t[f * 3] * 3; val b = t[f * 3 + 1] * 3; val c = t[f * 3 + 2] * 3
                        val e1x = p[b] - p[a]; val e1y = p[b + 1] - p[a + 1]; val e1z = p[b + 2] - p[a + 2]
                        val e2x = p[c] - p[a]; val e2y = p[c + 1] - p[a + 1]; val e2z = p[c + 2] - p[a + 2]
                        val hx = ldv[1] * e2z - ldv[2] * e2y; val hy = ldv[2] * e2x - ldv[0] * e2z; val hz = ldv[0] * e2y - ldv[1] * e2x
                        val det = e1x * hx + e1y * hy + e1z * hz
                        if (kotlin.math.abs(det) < 1e-10f) continue
                        val inD = 1f / det
                        val sx = lo[0] - p[a]; val sy = lo[1] - p[a + 1]; val sz = lo[2] - p[a + 2]
                        val u = (sx * hx + sy * hy + sz * hz) * inD
                        if (u < 0f || u > 1f) continue
                        val qx = sy * e1z - sz * e1y; val qy = sz * e1x - sx * e1z; val qz = sx * e1y - sy * e1x
                        val v = (ldv[0] * qx + ldv[1] * qy + ldv[2] * qz) * inD
                        if (v < 0f || u + v > 1f) continue
                        val tt = (e2x * qx + e2y * qy + e2z * qz) * inD
                        if (tt > 1e-5f && tt < bt) { bt = tt; best = f }
                    }
                    if (best >= 0) toggle(selF, best)
                }
            }
        }
        publishView()
    }

    // ----- OBJ import -----

    fun importObj(uri: Uri) {
        val s = scene ?: return
        if (s.objects.size >= maxObjects) { message = "Object limit reached ($maxObjects)"; return }
        viewModelScope.launch {
            try {
                val cr = getApplication<Application>().contentResolver
                val (mesh, name) = withContext(Dispatchers.IO) {
                    val text = cr.openInputStream(uri).use { ins ->
                        requireNotNull(ins) { "Cannot open the file" }
                        ins.bufferedReader().readText()
                    }
                    var nm = "Imported mesh"
                    cr.query(uri, null, null, null, null)?.use { c ->
                        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (i >= 0 && c.moveToFirst()) nm = c.getString(i).substringBeforeLast('.')
                    }
                    Pair(EditMesh.parseObj(text), nm)
                }
                val o = SceneObject(name = name, kind = MeshKind.CUBE, pos = floatArrayOf(s.camera.target[0], 0.5f, s.camera.target[2]))
                o.mesh = mesh
                s.objects.add(o)
                selectedId = o.id
                changed()
                message = "Imported ${mesh.triCount} triangles (OBJ geometry only: materials/UVs ignored)"
            } catch (t: Throwable) {
                error = "OBJ import failed: ${t.message}"
            }
        }
    }

    // ----- smooth skinning -----

    fun autoSkin() {
        val s = scene ?: return
        val o = selected() ?: run { message = "Select an object first (Model tab)"; return }
        val root = selectedBone() ?: run { message = "Select the root bone of the area to skin (e.g. hips for a whole body)"; return }
        if (animateMode) { message = "Switch to Setup before skinning"; return }
        val rig = Rig.compute(s)
        val byId = s.bones.associateBy { it.id }
        val sub = ArrayList<Bone>()
        for (b in s.bones) {
            var cur: Bone? = b
            var guard = 0
            while (cur != null && guard++ < 100) {
                if (cur.id == root.id) { sub.add(b); break }
                cur = cur.parentId?.let { byId[it] }
            }
        }
        if (sub.isEmpty() || sub.size > 127) { message = "Choose a bone with 1–127 bones below it"; return }
        val mesh = o.mesh ?: EditMesh.fromPrimitive(o.kind).also { o.mesh = it }
        var guard = 0
        while (mesh.triCount < 3000 && mesh.triCount * 4 <= EditMesh.MAX_TRIS && guard++ < 3) mesh.subdivide()
        val model = Cam3D.modelMatrix(o)
        val p = mesh.pos
        val world = FloatArray(p.size)
        for (v in 0 until p.size / 3) {
            val x = p[v * 3]; val y = p[v * 3 + 1]; val z = p[v * 3 + 2]
            world[v * 3] = model[0] * x + model[4] * y + model[8] * z + model[12]
            world[v * 3 + 1] = model[1] * x + model[5] * y + model[9] * z + model[13]
            world[v * 3 + 2] = model[2] * x + model[6] * y + model[10] * z + model[14]
        }
        val index = sub.withIndex().associate { it.value.id to it.index }
        val segs = ArrayList<SkinSegment>()
        for ((i, b) in sub.withIndex()) {
            val w = rig.restWorld[b.id] ?: continue
            val kids = sub.filter { it.parentId == b.id }
            if (kids.isEmpty()) segs.add(SkinSegment(i, w[12], w[13], w[14], w[12], w[13], w[14]))
            for (c in kids) {
                val cw = rig.restWorld[c.id] ?: continue
                segs.add(SkinSegment(i, w[12], w[13], w[14], cw[12], cw[13], cw[14]))
            }
        }
        if (index.isEmpty()) return
        mesh.skin = Skinning.autoWeights(world, sub.map { it.id }, segs)
        mesh.version++
        o.boneId = null
        changed()
        message = "Smooth skin created: ${sub.size} bones, ${mesh.triCount} triangles. Switch to Animate to see it bend."
    }

    fun clearSkin() {
        val o = selected() ?: return
        val m = o.mesh ?: return
        if (m.skin == null) { message = "This object has no smooth skin"; return }
        m.skin = null
        m.version++
        changed()
    }
}
