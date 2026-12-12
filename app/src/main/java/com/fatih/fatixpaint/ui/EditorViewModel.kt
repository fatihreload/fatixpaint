package com.fatih.fatixpaint.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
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
import com.fatih.fatixpaint.core.PaintDocument
import com.fatih.fatixpaint.core.PaintLayer
import com.fatih.fatixpaint.core.PixelOps
import com.fatih.fatixpaint.core.Tool
import com.fatih.fatixpaint.data.ProjectEntity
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
                maxUndo = (48L * 1024 * 1024 / (lp.doc.width.toLong() * lp.doc.height * 4)).toInt().coerceIn(3, 12)
                activeLayerIndex = lp.doc.activeLayer.coerceIn(0, lp.doc.layers.size - 1)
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
        val snap = d.snapshot()
        snap.activeLayer = activeLayerIndex
        val name = projectName
        viewModelScope.launch {
            saving = true
            try {
                repo.save(e.copy(name = name), snap)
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

    private fun markDirty() {
        dirty = true
        autosaveJob?.cancel()
        autosaveJob = viewModelScope.launch {
            delay(2500)
            save()
        }
    }

    fun release() {
        autosaveJob?.cancel()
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

    fun beginStroke(x: Float, y: Float, p: Float): Boolean {
        val d = doc ?: return false
        val layer = d.layers.getOrNull(activeLayerIndex) ?: return false
        if (layer.locked || !layer.visible) {
            message = "Active layer is locked or hidden"
            return false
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
        if (d.layers.size >= maxLayers) { message = "Layer limit reached for this canvas size ($maxLayers)"; return }
        val l = PaintLayer(name = "Layer ${d.layers.size + 1}", bitmap = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888))
        d.layers.add(activeLayerIndex + 1, l)
        activeLayerIndex += 1
        layersChanged()
    }

    fun deleteLayer(i: Int) {
        val d = doc ?: return
        if (d.layers.size <= 1) { message = "A project needs at least one layer"; return }
        d.layers.removeAt(i).bitmap.let { /* GC frees; undo entries for it are skipped */ }
        activeLayerIndex = activeLayerIndex.coerceIn(0, d.layers.size - 1).let { if (i <= it && it > 0) it - 1 else it }
        layersChanged()
    }

    fun duplicateLayer(i: Int) {
        val d = doc ?: return
        if (d.layers.size >= maxLayers) { message = "Layer limit reached for this canvas size ($maxLayers)"; return }
        val c = d.layers[i].deepCopy(newId = true).also { it.name = "${it.name} copy" }
        d.layers.add(i + 1, c)
        activeLayerIndex = i + 1
        layersChanged()
    }

    fun moveLayer(i: Int, delta: Int) {
        val d = doc ?: return
        val j = i + delta
        if (j !in d.layers.indices) return
        val l = d.layers.removeAt(i)
        d.layers.add(j, l)
        activeLayerIndex = j
        layersChanged()
    }

    fun mergeDown(i: Int) {
        val d = doc ?: return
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
        layerPaint.isFilterBitmap = viewScale < 2f
        d.layers.forEach { l ->
            if (!l.visible) return@forEach
            layerPaint.alpha = (l.opacity * 255f).roundToInt().coerceIn(0, 255)
            c.drawBitmap(l.bitmap, 0f, 0f, layerPaint)
            if (strokeActive && l === strokeLayer && tool != Tool.ERASER) {
                strokeBitmap?.let {
                    layerPaint.alpha = (l.opacity * overlayAlpha() * 255f).roundToInt().coerceIn(0, 255)
                    c.drawBitmap(it, 0f, 0f, layerPaint)
                }
            }
        }
    }
}
