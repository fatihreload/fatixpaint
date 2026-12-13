package com.fatih.fatixpaint.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.os.SystemClock
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.Shader
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.fatih.fatixpaint.FatiXApp
import com.fatih.fatixpaint.core.AnimInfo
import com.fatih.fatixpaint.core.DeviceProfile
import com.fatih.fatixpaint.core.ExportGuard
import com.fatih.fatixpaint.core.MemoryPressure
import com.fatih.fatixpaint.data.ProjectFormat
import kotlinx.coroutines.flow.first
import com.fatih.fatixpaint.core.ExportOpts
import com.fatih.fatixpaint.core.Frame
import com.fatih.fatixpaint.core.HybridInfo
import com.fatih.fatixpaint.core.HybridMath
import com.fatih.fatixpaint.core.Rig
import com.fatih.fatixpaint.core.Scene3D
import com.fatih.fatixpaint.core.PaintDocument
import com.fatih.fatixpaint.core.PaintLayer
import com.fatih.fatixpaint.core.PixelOps
import com.fatih.fatixpaint.core.Tool
import com.fatih.fatixpaint.data.GifExporter
import com.fatih.fatixpaint.data.Mp4Exporter
import com.fatih.fatixpaint.data.ProjectEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.isActive
import java.io.File
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.roundToInt

private class UndoEntry(val layerId: String, val bitmap: Bitmap)

private class Profile(val scale: Float, val spacing: Float, val composite: Float)

class EditorViewModel(app: Application) : AndroidViewModel(app) {
    private val repo = (app as FatiXApp).repository

    var loaded by mutableStateOf(false); private set
    var error by mutableStateOf<String?>(null)
    var message by mutableStateOf<String?>(null)
    var projectName by mutableStateOf("")
    var doc: PaintDocument? = null; private set
    var revision by mutableIntStateOf(0); private set
    var layersTick by mutableIntStateOf(0); private set
    var activeLayerIndex by mutableIntStateOf(0); private set
    var canUndo by mutableStateOf(false); private set
    var canRedo by mutableStateOf(false); private set
    var fitTick by mutableIntStateOf(0)
    var saving by mutableStateOf(false); private set

    var tool by mutableStateOf(Tool.BRUSH)
    var color by mutableIntStateOf(0xFF8B5CF6.toInt())
    var size by mutableFloatStateOf(24f)
    var opacity by mutableFloatStateOf(1f)
    var hardness by mutableFloatStateOf(0.6f)
    var stabilization by mutableFloatStateOf(0.3f)
    var pressureEnabled by mutableStateOf(true)
    val recentColors = mutableStateListOf<Int>()

    private var entity: ProjectEntity? = null
    private var loadStarted = false
    private var dirty = false
    private var autosaveJob: Job? = null
    private var autosaveMs = 2500L

    private val undoStack = ArrayDeque<UndoEntry>()
    private val redoStack = ArrayDeque<UndoEntry>()
    private var maxUndo = 8

    val maxLayers: Int
        get() {
            val d = doc ?: return 8
            val layerBytes = d.width.toLong() * d.height * 4
            return ((Runtime.getRuntime().maxMemory() * 0.45) / (layerBytes * 3)).toInt().coerceIn(2, 24)
        }

    // ---------- loading / saving ----------

    fun load(projectId: String) {
        if (loadStarted) return
        loadStarted = true
        viewModelScope.launch {
            try {
                val e = repo.get(projectId) ?: throw IOException("Project not found")
                val lp = withContext(Dispatchers.IO) { repo.load(projectId) }
                entity = e
                projectName = e.name
                doc = lp.doc
                maxUndo = (48L * 1024 * 1024 / (lp.doc.width.toLong() * lp.doc.height * 4)).toInt()
                    .coerceIn(3, DeviceProfile.undoSteps(DeviceProfile.detect(getApplication<Application>())))
                autosaveMs = (getApplication<Application>() as FatiXApp).settings.autosaveMs.first()
                activeLayerIndex = lp.doc.activeLayer.coerceIn(0, lp.doc.layers.size - 1)
                lp.anim?.let { a ->
                    animFrames = a.frames
                    isAnim = true
                    fps = a.fps
                    onionEnabled = a.onionEnabled
                    onionPrev = a.onionPrev
                    onionNext = a.onionNext
                    onionOpacity = a.onionOpacity
                    boundFrame = -1
                    bindFrame(a.current)
                }
                lp.scene?.let { sc ->
                    hybridScene = sc
                    hybrid = lp.hybrid ?: HybridInfo()
                    isHybrid = true
                }
                loaded = true
            } catch (t: Throwable) {
                error = "Could not open project: ${t.message}"
            }
        }
    }

    fun save(onDone: () -> Unit = {}) {
        val d = doc
        val e = entity
        if (d == null || e == null) { onDone(); return }
        autosaveJob?.cancel()
        if (isAnim) flushCurrent()
        val touchedIds = d.layers.filter { it.touched }.map { it.id }.toSet()
        val snap = d.snapshot()
        snap.activeLayer = activeLayerIndex
        val animSnap = if (isAnim) buildAnimSnap(snap, touchedIds) else null
        val sceneJson = hybridScene?.toJson()
        val sceneTex = HashMap<String, Bitmap>()
        hybridScene?.let { sc -> sc.usedTextureIds().forEach { id -> sc.textures[id]?.let { sceneTex[id] = it } } }
        val hy = hybrid
        val name = projectName
        viewModelScope.launch {
            saving = true
            try {
                repo.save(e.copy(name = name), snap, animSnap, sceneJson, hy, sceneTex)
                dirty = false
            } catch (t: Throwable) {
                error = "Save failed: ${t.message}"
            } finally {
                snap.recycle()
                saving = false
                onDone()
            }
        }
    }

    private fun markDirty(touch: Boolean = true) {
        if (touch) {
            doc?.layers?.getOrNull(activeLayerIndex)?.touched = true
            framesTick++
        }
        dirty = true
        autosaveJob?.cancel()
        if (autosaveMs <= 0L) return
        autosaveJob = viewModelScope.launch {
            delay(autosaveMs)
            save()
        }
    }

    fun release() {
        autosaveJob?.cancel()
        playJob?.cancel()
        exportJob?.cancel()
        playing = false
        undoStack.forEach { it.bitmap.recycle() }
        redoStack.forEach { it.bitmap.recycle() }
        undoStack.clear(); redoStack.clear()
        loaded = false
        doc = null
    }

    fun exportPng(uri: Uri) {
        val d = doc ?: return
        viewModelScope.launch {
            try {
                withContext(Dispatchers.Default) {
                    val bmp = d.compose(true)
                    try {
                        getApplication<Application>().contentResolver.openOutputStream(uri, "w").use { out ->
                            requireNotNull(out) { "Cannot write to the selected location" }
                            bmp.compress(Bitmap.CompressFormat.PNG, 100, out)
                        }
                    } finally {
                        bmp.recycle()
                    }
                }
                message = "PNG exported"
            } catch (t: Throwable) {
                error = "Export failed: ${t.message}"
            }
        }
    }

    // ---------- brush engine ----------

    private var strokeBitmap: Bitmap? = null
    private var targetCanvas: Canvas? = null
    private var strokeLayer: PaintLayer? = null
    private var undoBase: Bitmap? = null
    private var savedTool: Tool? = null
    var strokeActive = false; private set
    private var lastX = 0f; private var lastY = 0f; private var lastP = 1f
    private var rawX = 0f; private var rawY = 0f; private var rawP = 1f
    private var toNext = 0f
    private val stampPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val compPaint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val layerPaint = Paint()
    private val fillPaint = Paint()
    private val checkerPaint: Paint by lazy {
        val t = Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888)
        val cv = Canvas(t)
        cv.drawColor(0xFFFFFFFF.toInt())
        val p = Paint().apply { this.color = 0xFFD0D0D8.toInt() }
        cv.drawRect(0f, 0f, 16f, 16f, p)
        cv.drawRect(16f, 16f, 32f, 32f, p)
        Paint().apply { shader = BitmapShader(t, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT) }
    }

    private fun profile(t: Tool) = when (t) {
        Tool.PENCIL -> Profile(0.5f, 0.10f, 1f)
        Tool.PEN -> Profile(1f, 0.08f, 1f)
        Tool.BRUSH -> Profile(1f, 0.10f, 1f)
        Tool.AIRBRUSH -> Profile(1.6f, 0.12f, 1f)
        Tool.MARKER -> Profile(1f, 0.08f, 0.7f)
        else -> Profile(1f, 0.10f, 1f)
    }

    private fun step(): Float = max(1f, size * profile(tool).scale * profile(tool).spacing)

    private fun stamp(x: Float, y: Float, p: Float) {
        val c = targetCanvas ?: return
        val prof = profile(tool)
        val pf = if (pressureEnabled) 0.25f + 0.75f * p else 1f
        val r = max(0.5f, size * 0.5f * prof.scale * pf)
        val erase = tool == Tool.ERASER
        val hard = when (tool) {
            Tool.BRUSH, Tool.ERASER -> hardness
            Tool.AIRBRUSH -> 0f
            Tool.PENCIL -> 0.85f
            else -> 1f
        }
        val alpha = when (tool) {
            Tool.ERASER -> opacity
            Tool.AIRBRUSH -> 0.18f
            else -> 1f
        }
        val base = if (erase) Color.BLACK else color
        val col = (base and 0xFFFFFF) or ((alpha * 255f).roundToInt().coerceIn(1, 255) shl 24)
        stampPaint.reset()
        stampPaint.isAntiAlias = true
        if (erase) stampPaint.xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_OUT)
        if (hard >= 0.98f) {
            stampPaint.color = col
        } else {
            stampPaint.shader = RadialGradient(
                x, y, r, intArrayOf(col, col, col and 0xFFFFFF),
                floatArrayOf(0f, hard.coerceIn(0.01f, 0.97f), 1f), Shader.TileMode.CLAMP
            )
        }
        c.drawCircle(x, y, r, stampPaint)
    }

    private fun segment(x0: Float, y0: Float, p0: Float, x1: Float, y1: Float, p1: Float) {
        val dx = x1 - x0
        val dy = y1 - y0
        val dist = hypot(dx, dy)
        if (dist < 0.01f) return
        val st = step()
        var pos = toNext
        while (pos <= dist) {
            val f = pos / dist
            stamp(x0 + dx * f, y0 + dy * f, p0 + (p1 - p0) * f)
            pos += st
        }
        toNext = pos - dist
    }

    fun beginStroke(x: Float, y: Float, p: Float, eraser: Boolean = false): Boolean {
        val d = doc ?: return false
        if (playing || exporting || baking) return false
        val layer = d.layers.getOrNull(activeLayerIndex) ?: return false
        if (layer.locked || !layer.visible) {
            message = "Active layer is locked or hidden"
            return false
        }
        if (eraser && tool != Tool.ERASER) {
            savedTool = tool
            tool = Tool.ERASER
        }
        undoBase = layer.bitmap.copy(Bitmap.Config.ARGB_8888, false)
        strokeLayer = layer
        if (tool == Tool.ERASER) {
            targetCanvas = Canvas(layer.bitmap)
        } else {
            val sb = strokeBitmap?.takeIf { it.width == d.width && it.height == d.height }
                ?: Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888).also { strokeBitmap = it }
            sb.eraseColor(0)
            targetCanvas = Canvas(sb)
        }
        strokeActive = true
        lastX = x; lastY = y; lastP = p
        rawX = x; rawY = y; rawP = p
        stamp(x, y, p)
        toNext = step()
        revision++
        return true
    }

    fun strokeTo(x: Float, y: Float, p: Float) {
        if (!strokeActive) return
        val k = 1f - stabilization.coerceIn(0f, 0.92f)
        val nx = lastX + (x - lastX) * k
        val ny = lastY + (y - lastY) * k
        val np = lastP + (p - lastP) * k
        segment(lastX, lastY, lastP, nx, ny, np)
        lastX = nx; lastY = ny; lastP = np
        rawX = x; rawY = y; rawP = p
        revision++
    }

    private fun overlayAlpha(): Float = opacity * profile(tool).composite

    fun endStroke() {
        if (!strokeActive) return
        segment(lastX, lastY, lastP, rawX, rawY, rawP)
        val layer = strokeLayer
        val base = undoBase
        if (layer != null && base != null) {
            if (tool != Tool.ERASER) {
                strokeBitmap?.let {
                    compPaint.alpha = (overlayAlpha() * 255f).roundToInt().coerceIn(0, 255)
                    Canvas(layer.bitmap).drawBitmap(it, 0f, 0f, compPaint)
                }
            }
            pushUndo(layer.id, base)
        }
        clearStrokeState()
        markDirty()
        revision++
    }

    fun cancelStroke() {
        if (!strokeActive) return
        val layer = strokeLayer
        val base = undoBase
        if (layer != null && base != null) {
            if (tool == Tool.ERASER) restore(layer.bitmap, base)
            base.recycle()
        }
        clearStrokeState()
        revision++
    }

    private fun clearStrokeState() {
        savedTool?.let { tool = it }
        savedTool = null
        strokeActive = false
        strokeLayer = null
        undoBase = null
        targetCanvas = null
    }

    private fun restore(dst: Bitmap, src: Bitmap) {
        val c = Canvas(dst)
        c.drawColor(0, PorterDuff.Mode.CLEAR)
        c.drawBitmap(src, 0f, 0f, null)
    }

    // ---------- undo / redo ----------

    private fun refreshUndoFlags() {
        canUndo = undoStack.isNotEmpty()
        canRedo = redoStack.isNotEmpty()
    }

    private fun pushUndo(layerId: String, bmp: Bitmap) {
        undoStack.addLast(UndoEntry(layerId, bmp))
        while (undoStack.size > maxUndo) undoStack.removeFirst().bitmap.recycle()
        redoStack.forEach { it.bitmap.recycle() }
        redoStack.clear()
        refreshUndoFlags()
    }

    fun undo() = swap(undoStack, redoStack)
    fun redo() = swap(redoStack, undoStack)

    private fun swap(from: ArrayDeque<UndoEntry>, to: ArrayDeque<UndoEntry>) {
        if (strokeActive) return
        while (true) {
            val e = from.removeLastOrNull() ?: break
            val layer = doc?.layers?.firstOrNull { it.id == e.layerId }
            if (layer == null) { e.bitmap.recycle(); continue }
            val cur = layer.bitmap.copy(Bitmap.Config.ARGB_8888, false)
            restore(layer.bitmap, e.bitmap)
            e.bitmap.recycle()
            to.addLast(UndoEntry(layer.id, cur))
            break
        }
        refreshUndoFlags()
        revision++
        markDirty()
    }

    // ---------- fill / picker ----------

    fun tapTool(x: Float, y: Float) {
        val d = doc ?: return
        if (playing || exporting || baking) return
        when (tool) {
            Tool.FILL -> {
                val layer = d.layers.getOrNull(activeLayerIndex) ?: return
                if (layer.locked || !layer.visible) { message = "Active layer is locked or hidden"; return }
                val w = d.width; val h = d.height
                val px = IntArray(w * h)
                layer.bitmap.getPixels(px, 0, w, 0, 0, w, h)
                val fill = (color and 0xFFFFFF) or ((opacity * 255f).roundToInt().coerceIn(1, 255) shl 24)
                val base = layer.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                if (PixelOps.floodFill(px, w, h, x.toInt(), y.toInt(), fill, 32)) {
                    layer.bitmap.setPixels(px, 0, w, 0, 0, w, h)
                    pushUndo(layer.id, base)
                    markDirty()
                    revision++
                } else base.recycle()
            }
            Tool.PICKER -> {
                val ix = x.toInt(); val iy = y.toInt()
                if (ix !in 0 until d.width || iy !in 0 until d.height) return
                val bmp = d.compose(true)
                val c = bmp.getPixel(ix, iy)
                bmp.recycle()
                if ((c ushr 24) != 0) commitColor(c or 0xFF000000.toInt())
            }
            else -> {}
        }
    }

    fun commitColor(c: Int) {
        color = c
        recentColors.remove(c)
        recentColors.add(0, c)
        while (recentColors.size > 12) recentColors.removeAt(recentColors.size - 1)
    }

    // ---------- layers ----------

    private fun layersChanged() {
        layersTick++
        revision++
        markDirty()
    }

    fun setActive(i: Int) { activeLayerIndex = i; layersTick++ }

    fun addLayer() {
        val d = doc ?: return
        if (busy()) return
        if (d.layers.size >= maxLayers) { message = "Layer limit reached for this canvas size ($maxLayers)"; return }
        val l = PaintLayer(name = "Layer ${d.layers.size + 1}", bitmap = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888), touched = !isAnim)
        d.layers.add(activeLayerIndex + 1, l)
        activeLayerIndex += 1
        layersChanged()
    }

    fun deleteLayer(i: Int) {
        val d = doc ?: return
        if (busy()) return
        if (d.layers.size <= 1) { message = "A project needs at least one layer"; return }
        val removed = d.layers.removeAt(i)
        animFrames.forEach { it.cels.remove(removed.id) }
        activeLayerIndex = activeLayerIndex.coerceIn(0, d.layers.size - 1).let { if (i <= it && it > 0) it - 1 else it }
        layersChanged()
    }

    fun duplicateLayer(i: Int) {
        val d = doc ?: return
        if (isAnim) { message = "Not available in animation projects yet"; return }
        if (d.layers.size >= maxLayers) { message = "Layer limit reached for this canvas size ($maxLayers)"; return }
        val c = d.layers[i].deepCopy(newId = true).also { it.name = "${it.name} copy" }
        d.layers.add(i + 1, c)
        activeLayerIndex = i + 1
        layersChanged()
    }

    fun moveLayer(i: Int, delta: Int) {
        val d = doc ?: return
        if (busy()) return
        val j = i + delta
        if (j !in d.layers.indices) return
        val l = d.layers.removeAt(i)
        d.layers.add(j, l)
        activeLayerIndex = j
        layersChanged()
    }

    fun mergeDown(i: Int) {
        val d = doc ?: return
        if (isAnim) { message = "Not available in animation projects yet"; return }
        if (i <= 0) { message = "No layer below to merge into"; return }
        val up = d.layers[i]
        val low = d.layers[i - 1]
        if (low.locked) { message = "The layer below is locked"; return }
        if (!up.visible) { message = "Show the layer before merging"; return }
        val base = low.bitmap.copy(Bitmap.Config.ARGB_8888, false)
        compPaint.alpha = (up.opacity * 255f).roundToInt().coerceIn(0, 255)
        Canvas(low.bitmap).drawBitmap(up.bitmap, 0f, 0f, compPaint)
        pushUndo(low.id, base)
        d.layers.removeAt(i)
        activeLayerIndex = i - 1
        layersChanged()
    }

    fun renameLayer(i: Int, name: String) { doc?.layers?.getOrNull(i)?.name = name.ifBlank { "Layer" }; layersChanged() }
    fun toggleVisible(i: Int) { doc?.layers?.getOrNull(i)?.let { it.visible = !it.visible }; layersChanged() }
    fun toggleLock(i: Int) { doc?.layers?.getOrNull(i)?.let { it.locked = !it.locked }; layersChanged() }
    fun setLayerOpacity(i: Int, v: Float) { doc?.layers?.getOrNull(i)?.opacity = v.coerceIn(0f, 1f); layersChanged() }

    // ---------- rendering ----------

    private val onionPaint = Paint()

    private fun drawOnion(c: Canvas, f: Frame, color: Int, alpha: Float) {
        val d = doc ?: return
        val r = ((color shr 16) and 0xFF).toFloat()
        val g = ((color shr 8) and 0xFF).toFloat()
        val b = (color and 0xFF).toFloat()
        val cm = ColorMatrix(floatArrayOf(
            0f, 0f, 0f, 0f, r,
            0f, 0f, 0f, 0f, g,
            0f, 0f, 0f, 0f, b,
            0f, 0f, 0f, alpha, 0f
        ))
        onionPaint.colorFilter = ColorMatrixColorFilter(cm)
        onionPaint.isFilterBitmap = true
        d.layers.forEach { l ->
            if (!l.visible) return@forEach
            val cel = f.cels[l.id] ?: return@forEach
            c.drawBitmap(cel, 0f, 0f, onionPaint)
        }
    }

    fun renderTo(c: Canvas, viewScale: Float) {
        val d = doc ?: return
        val w = d.width.toFloat()
        val h = d.height.toFloat()
        if ((d.background ushr 24) == 0) {
            c.drawRect(0f, 0f, w, h, checkerPaint)
        } else {
            fillPaint.color = d.background
            c.drawRect(0f, 0f, w, h, fillPaint)
        }
        if (isAnim && onionEnabled && !playing) {
            for (k in onionPrev downTo 1) {
                animFrames.getOrNull(boundFrame - k)?.let { drawOnion(c, it, 0xFFFF5A5A.toInt(), onionOpacity * (1f - (k - 1) * 0.25f)) }
            }
            for (k in 1..onionNext) {
                animFrames.getOrNull(boundFrame + k)?.let { drawOnion(c, it, 0xFF4ADE80.toInt(), onionOpacity * (1f - (k - 1) * 0.25f)) }
            }
        }
        layerPaint.isFilterBitmap = viewScale < 2f
        d.layers.forEach { l ->
            if (!l.visible) return@forEach
            val bmp: Bitmap? = if (isAnim && playing) animFrames.getOrNull(currentFrame)?.cels?.get(l.id) else l.bitmap
            if (bmp == null) return@forEach
            layerPaint.alpha = (l.opacity * 255f).roundToInt().coerceIn(0, 255)
            c.drawBitmap(bmp, 0f, 0f, layerPaint)
            if (strokeActive && l === strokeLayer && tool != Tool.ERASER) {
                strokeBitmap?.let {
                    layerPaint.alpha = (l.opacity * overlayAlpha() * 255f).roundToInt().coerceIn(0, 255)
                    c.drawBitmap(it, 0f, 0f, layerPaint)
                }
            }
        }
    }

    // ---------- 2D animation ----------

    var isAnim by mutableStateOf(false); private set
    var animFrames: MutableList<Frame> = mutableListOf(); private set
    var currentFrame by mutableIntStateOf(0); private set
    private var boundFrame = -1
    var fps by mutableIntStateOf(12)
    var loop by mutableStateOf(true)
    var playing by mutableStateOf(false); private set
    var framesTick by mutableIntStateOf(0); private set
    var onionEnabled by mutableStateOf(true)
    var onionPrev by mutableIntStateOf(1)
    var onionNext by mutableIntStateOf(1)
    var onionOpacity by mutableFloatStateOf(0.35f)
    var exporting by mutableStateOf(false); private set
    var exportProgress by mutableFloatStateOf(0f); private set
    private var playJob: Job? = null
    private var exportJob: Job? = null

    private fun busy(): Boolean {
        if (playing || exporting || baking) { message = "Stop playback/export/baking first"; return true }
        return false
    }

    private fun flushCurrent() {
        val d = doc ?: return
        val f = animFrames.getOrNull(boundFrame) ?: return
        d.layers.forEach { l -> if (l.touched) f.cels[l.id] = l.bitmap }
    }

    private fun clearUndo() {
        undoStack.forEach { it.bitmap.recycle() }
        redoStack.forEach { it.bitmap.recycle() }
        undoStack.clear()
        redoStack.clear()
        refreshUndoFlags()
    }

    private fun bindFrame(i: Int) {
        val d = doc ?: return
        flushCurrent()
        val idx = i.coerceIn(0, animFrames.size - 1)
        val f = animFrames[idx]
        d.layers.forEach { l ->
            val cel = f.cels[l.id]
            if (cel != null) {
                ProjectFormat.invalidate(cel)
                l.bitmap = cel
                l.touched = true
            } else {
                l.bitmap = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888)
                l.touched = false
            }
        }
        boundFrame = idx
        currentFrame = idx
        clearUndo()
        revision++
        framesTick++
    }

    private fun memoryOk(): Boolean {
        val d = doc ?: return false
        val used = animFrames.sumOf { f -> f.cels.values.sumOf { it.allocationByteCount.toLong() } }
        val perFrame = d.width.toLong() * d.height * 4 * d.layers.size
        if (used + perFrame > Runtime.getRuntime().maxMemory() * 0.5) {
            message = "Memory limit reached: use fewer frames/tracks or a smaller canvas"
            return false
        }
        return true
    }

    private fun buildAnimSnap(snap: PaintDocument, touchedIds: Set<String>): AnimInfo {
        val frames = animFrames.mapIndexed { i, f ->
            if (i == boundFrame) {
                val m = HashMap<String, Bitmap>()
                snap.layers.forEach { sl -> if (sl.id in touchedIds) m[sl.id] = sl.bitmap }
                Frame(f.id, f.hold, m)
            } else Frame(f.id, f.hold, f.cels)
        }.toMutableList()
        return AnimInfo(fps, frames, boundFrame.coerceAtLeast(0), onionEnabled, onionPrev, onionNext, onionOpacity)
    }

    fun frameHasContent(i: Int): Boolean {
        val f = animFrames.getOrNull(i) ?: return false
        return f.cels.isNotEmpty() || (i == boundFrame && doc?.layers?.any { it.touched } == true)
    }

    fun selectFrame(i: Int) {
        if (exporting || baking) return
        if (playing) stopPlay()
        if (i == boundFrame) { currentFrame = i; return }
        bindFrame(i)
    }

    fun addFrame() {
        if (busy() || !memoryOk()) return
        flushCurrent()
        val at = boundFrame + 1
        animFrames.add(at, Frame())
        boundFrame = -1
        bindFrame(at)
        markDirty(false)
    }

    fun duplicateFrame() {
        if (busy() || !memoryOk()) return
        flushCurrent()
        val src = animFrames[boundFrame]
        val nf = Frame(hold = src.hold)
        src.cels.forEach { (k, v) -> nf.cels[k] = v.copy(Bitmap.Config.ARGB_8888, true) }
        val at = boundFrame + 1
        animFrames.add(at, nf)
        boundFrame = -1
        bindFrame(at)
        markDirty(false)
    }

    fun deleteFrame() {
        if (busy()) return
        if (animFrames.size <= 1) { message = "An animation needs at least one frame"; return }
        flushCurrent()
        val i = boundFrame
        animFrames.removeAt(i)
        boundFrame = -1
        bindFrame(minOf(i, animFrames.size - 1))
        markDirty(false)
    }

    fun moveFrame(delta: Int) {
        if (busy()) return
        val i = boundFrame
        val j = i + delta
        if (j !in animFrames.indices) return
        flushCurrent()
        val f = animFrames.removeAt(i)
        animFrames.add(j, f)
        boundFrame = -1
        bindFrame(j)
        markDirty(false)
    }

    fun changeHold(delta: Int) {
        if (busy()) return
        animFrames.getOrNull(boundFrame)?.let { it.hold = (it.hold + delta).coerceIn(1, 24) }
        framesTick++
        markDirty(false)
    }

    fun setFramerate(v: Int) { fps = v; markDirty(false) }
    fun onionChanged() { revision++; markDirty(false) }

    fun togglePlay() { if (playing) stopPlay() else startPlay() }

    private fun startPlay() {
        if (!isAnim || exporting || baking || strokeActive) return
        flushCurrent()
        playing = true
        playJob = viewModelScope.launch {
            var i = currentFrame
            var next = SystemClock.elapsedRealtime()
            while (true) {
                currentFrame = i
                revision++
                next += animFrames[i].hold * 1000L / fps
                val wait = next - SystemClock.elapsedRealtime()
                if (wait > 0) delay(wait)
                i++
                if (i >= animFrames.size) {
                    if (loop) i = 0 else break
                }
            }
            stopPlay()
        }
    }

    fun stopPlay() {
        if (!playing) return
        playJob?.cancel()
        playing = false
        bindFrame(currentFrame)
    }

    private fun renderFrame(d: PaintDocument, f: Frame, w: Int, h: Int, forceOpaque: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = if ((d.background ushr 24) == 0) (if (forceOpaque) Color.WHITE else 0) else d.background
        if ((bg ushr 24) != 0) c.drawColor(bg)
        c.scale(w / d.width.toFloat(), h / d.height.toFloat())
        val p = Paint(Paint.FILTER_BITMAP_FLAG)
        d.layers.forEach { l ->
            if (!l.visible) return@forEach
            val cel = f.cels[l.id] ?: return@forEach
            p.alpha = (l.opacity * 255f).roundToInt().coerceIn(0, 255)
            c.drawBitmap(cel, 0f, 0f, p)
        }
        return bmp
    }

    fun cancelExport() { exportJob?.cancel() }

    fun exportAnimation(uri: Uri, o: ExportOpts) {
        val d = doc ?: return
        if (!isAnim || playing || exporting || baking) return
        flushCurrent()
        val frames = animFrames.toList()
        val fpsNow = fps
        exportJob = viewModelScope.launch {
            exporting = true
            exportProgress = 0f
            val app = getApplication<Application>()
            val tmp = File(app.cacheDir, "export_tmp.${o.format}")
            ExportGuard.begin(app)
            try {
                withContext(Dispatchers.Default) {
                    val th0 = if (o.height == 0) d.height else o.height
                    var tw = (d.width.toFloat() * th0 / d.height).roundToInt()
                    var th = th0
                    tw = (tw / 2) * 2
                    th = (th / 2) * 2
                    if (tw < 2) tw = 2
                    if (th < 2) th = 2
                    val mp4 = o.format == "mp4"
                    val render = { i: Int -> renderFrame(d, frames[i], tw, th, mp4) }
                    if (o.format == "zip") {
                        java.util.zip.ZipOutputStream(java.io.BufferedOutputStream(tmp.outputStream())).use { z ->
                            val total = frames.sumOf { it.hold }.coerceAtLeast(1)
                            var n = 0
                            for (f in frames) {
                                val bmp = renderFrame(d, f, tw, th, false)
                                try {
                                    repeat(f.hold) {
                                        if (!isActive) throw CancellationException("cancelled")
                                        n++
                                        z.putNextEntry(java.util.zip.ZipEntry("frame_%04d.png".format(n)))
                                        bmp.compress(Bitmap.CompressFormat.PNG, 100, z)
                                        z.closeEntry()
                                        exportProgress = n.toFloat() / total
                                    }
                                } finally {
                                    bmp.recycle()
                                }
                            }
                        }
                    } else if (!mp4) {
                        val delays = IntArray(frames.size) { (frames[it].hold * 100f / fpsNow).roundToInt() }
                        GifExporter.export(tmp, tw, th, (d.background ushr 24) == 0, delays, render, { exportProgress = it }, { !isActive })
                    } else {
                        val seq = ArrayList<Int>()
                        frames.forEachIndexed { i, f -> repeat(f.hold) { seq.add(i) } }
                        val bpp = when (o.quality) { 0 -> 0.05f; 2 -> 0.2f; else -> 0.1f }
                        val bitrate = (tw.toFloat() * th * fpsNow * bpp).toInt().coerceIn(500_000, 40_000_000)
                        Mp4Exporter.export(tmp, tw, th, fpsNow, bitrate, seq.toIntArray(), render, { exportProgress = it }, { !isActive })
                    }
                }
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(uri, "w").use { out ->
                        requireNotNull(out) { "Cannot write to the selected location" }
                        tmp.inputStream().use { it.copyTo(out) }
                    }
                }
                message = "Animation exported"
            } catch (e: CancellationException) {
                message = "Export cancelled"
            } catch (t: Throwable) {
                error = "Export failed: ${t.message}"
            } finally {
                exporting = false
                ExportGuard.end(app)
                tmp.delete()
            }
        }
    }

    // ================= Phase 5: hybrid 2D + 3D =================

    var isHybrid by mutableStateOf(false); private set
    var hybridScene: Scene3D? = null; private set
    var hybrid: HybridInfo? = null; private set
    var baking by mutableStateOf(false); private set
    var bakeProgress by mutableFloatStateOf(0f); private set
    private var bakeJob: Job? = null

    /** Called when the embedded 3D scene was edited. */
    fun sceneEdited() { markDirty(false) }

    fun cancelBake() { bakeJob?.cancel() }

    /**
     * Renders the embedded 3D scene (its clip + camera) once per 2D frame into a dedicated "3D render"
     * track, so it plays, exports and can be drawn over like any other 2D track.
     */
    fun bakeScene(turntable: Boolean, matchLength: Boolean) {
        val d = doc ?: return
        val sc = hybridScene ?: return
        val hy = hybrid ?: return
        if (busy() || strokeActive) return
        flushCurrent()
        hy.turntable = turntable
        hy.matchLength = matchLength
        val clip = Rig.activeClip(sc)
        val pf = fps
        if (matchLength && clip != null) {
            val needed = HybridMath.framesNeeded(clip.length, clip.fps, pf)
            while (animFrames.size < needed) animFrames.add(Frame())
        }
        val n = animFrames.size
        val bytes = d.width.toLong() * d.height * 4 * n
        if (bytes > Runtime.getRuntime().maxMemory() * 0.45) {
            message = "Too many frames for this canvas size to bake (try a smaller canvas)"
            return
        }
        var track = d.layers.firstOrNull { it.id == hy.bakeTrackId }
        if (track == null) {
            track = PaintLayer(name = "3D render", bitmap = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888), touched = false)
            d.layers.add(0, track)
            activeLayerIndex += 1
            hy.bakeTrackId = track.id
            layersTick++
        }
        val trackId = track.id
        val copy = Scene3D.fromJson(sc.toJson(), sc.textures)
        copy.useClip = clip != null
        val copyClip = Rig.activeClip(copy)
        val baseYaw = copy.camera.yaw
        val w = d.width
        val h = d.height
        bakeJob = viewModelScope.launch {
            baking = true
            bakeProgress = 0f
            try {
                val bitmaps = withContext(Dispatchers.Default) {
                    OffscreenGl.render(copy, w, h, n, { i ->
                        if (copyClip != null) copy.frame = HybridMath.clipFrame(i, pf, copyClip.fps, copyClip.length, copyClip.loop)
                        if (turntable) copy.camera.yaw = baseYaw + 360f * i / n
                    }, { bakeProgress = it }, { !isActive })
                }
                for (i in 0 until n) animFrames[i].cels[trackId] = bitmaps[i]
                val cur = currentFrame.coerceIn(0, animFrames.size - 1)
                boundFrame = -1
                bindFrame(cur)
                layersTick++
                revision++
                markDirty(false)
                message = "3D scene baked into $n frames (track “3D render”)"
            } catch (e: CancellationException) {
                message = "Baking cancelled"
            } catch (t: Throwable) {
                error = "3D render failed: ${t.message}"
            } finally {
                baking = false
            }
        }
    }

    /** Imports images as consecutive frames on the active track, starting at the current frame. */
    fun importImageSequence(uris: List<Uri>) {
        val d = doc ?: return
        if (!isAnim || busy()) return
        val layer = d.layers.getOrNull(activeLayerIndex) ?: return
        if (layer.locked) { message = "Active track is locked"; return }
        val sorted = uris.sortedBy { it.lastPathSegment ?: it.toString() }
        flushCurrent()
        val start = boundFrame.coerceAtLeast(0)
        if (start + sorted.size > 240) { message = "A project can have at most 240 frames"; return }
        val bytes = d.width.toLong() * d.height * 4 * sorted.size
        if (bytes > Runtime.getRuntime().maxMemory() * 0.4) { message = "Too many images for this canvas size"; return }
        val cr = getApplication<Application>().contentResolver
        viewModelScope.launch {
            try {
                val bmps = withContext(Dispatchers.IO) {
                    sorted.map { uri ->
                        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        cr.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
                        var sample = 1
                        while (bounds.outWidth / (sample * 2) >= d.width && bounds.outHeight / (sample * 2) >= d.height) sample *= 2
                        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                        val src = cr.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, opts) }
                            ?: throw java.io.IOException("Cannot read an image")
                        val out = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888)
                        val sc = minOf(d.width.toFloat() / src.width, d.height.toFloat() / src.height)
                        val dw = src.width * sc
                        val dh = src.height * sc
                        val c = Canvas(out)
                        c.drawBitmap(src, null, android.graphics.RectF((d.width - dw) / 2f, (d.height - dh) / 2f, (d.width + dw) / 2f, (d.height + dh) / 2f), Paint(Paint.FILTER_BITMAP_FLAG))
                        src.recycle()
                        out
                    }
                }
                bmps.forEachIndexed { k, b ->
                    val fi = start + k
                    while (animFrames.size <= fi) animFrames.add(Frame())
                    animFrames[fi].cels[layer.id] = b
                }
                boundFrame = -1
                bindFrame(start)
                markDirty(false)
                message = "Imported ${bmps.size} images as frames"
            } catch (t: Throwable) {
                error = "Import failed: ${t.message}"
            }
        }
    }

    // ================= Phase 6: polish =================

    /** Saves only if something changed since the last successful save (avoids rewriting big projects for nothing). */
    fun saveIfDirty(onDone: () -> Unit = {}) {
        if (dirty) save(onDone) else onDone()
    }

    private val memListener: (Int) -> Unit = { level ->
        if (level in 10..15 || level >= 60) {
            viewModelScope.launch {
                if (!strokeActive && (undoStack.isNotEmpty() || redoStack.isNotEmpty())) {
                    clearUndo()
                    message = "Low memory: undo history cleared to keep the app stable"
                }
            }
        }
    }

    init {
        MemoryPressure.add(memListener)
    }

    override fun onCleared() {
        MemoryPressure.remove(memListener)
        super.onCleared()
    }
}
