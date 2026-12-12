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
import com.fatih.fatixpaint.FatiXApp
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

enum class TransformMode(val label: String) { ORBIT("Orbit"), MOVE("Move"), ROTATE("Rotate"), SCALE("Scale") }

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
                loaded = true
            } catch (t: Throwable) {
                error = "Could not open project: ${t.message}"
            }
        }
    }

    fun selected(): SceneObject? = scene?.objects?.firstOrNull { it.id == selectedId }

    private fun markDirty() {
        autosaveJob?.cancel()
        autosaveJob = viewModelScope.launch {
            delay(2000)
            save()
        }
    }

    fun changed() {
        revision++
        markDirty()
    }

    fun save(onDone: () -> Unit = {}) {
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
        var best: SceneObject? = null
        var bt = Float.MAX_VALUE
        for (o in s.objects) {
            if (!o.visible) continue
            val t = Cam3D.hit(o, ro, rd) ?: continue
            if (t < bt) { bt = t; best = o }
        }
        selectedId = best?.id
        revision++
    }
}
