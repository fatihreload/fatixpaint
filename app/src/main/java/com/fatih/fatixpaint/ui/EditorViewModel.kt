package com.fatih.fatixpaint.ui

import android.app.Application
import android.graphics.Bitmap
import android.graphics.DashPathEffect
import android.graphics.Matrix
import android.graphics.Path
import android.graphics.RectF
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
import com.fatih.fatixpaint.core.BlendMode
import com.fatih.fatixpaint.core.LayerRender
import com.fatih.fatixpaint.core.AudioClip
import com.fatih.fatixpaint.core.Clip
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.provider.OpenableColumns
import androidx.compose.runtime.mutableStateMapOf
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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

private class UndoEntry(val layerId: String, val bitmap: Bitmap, val isMask: Boolean = false)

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
    var shapeCorrectionEnabled by mutableStateOf(false)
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
                    audio = a.audio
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
            if (isAnim) bumpFrame()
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
        releasePlayer()
        liveJob?.cancel()
        renderScratch?.recycle()
        renderScratch = null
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
        stampOne(x, y, p)
        if (symmetry == 0) return
        val w = doc?.width?.toFloat() ?: return
        val h = doc?.height?.toFloat() ?: return
        if (symmetry and 1 != 0) stampOne(w - x, y, p)
        if (symmetry and 2 != 0) stampOne(x, h - y, p)
        if (symmetry == 3) stampOne(w - x, h - y, p)
    }

    private fun stampOne(x: Float, y: Float, p: Float) {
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
        val a0 = when (tool) {
            Tool.ERASER -> opacity
            Tool.AIRBRUSH -> 0.18f
            else -> 1f
        }
        val alpha = if (strokeDirect && tool != Tool.ERASER) a0 * opacity else a0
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

    private var strokeDirect = false
    private var strokeMask = false
    private var strokeTarget: Bitmap? = null
    private var shapeSx = 0f
    private var shapeSy = 0f
    private val strokePoints = ArrayList<Pair<Float, Float>>()

    fun beginStroke(x: Float, y: Float, p: Float, eraser: Boolean = false): Boolean {
        val d = doc ?: return false
        if (playing || exporting || baking) return false
        if (floating != null) { message = "Apply or cancel the transform first"; return false }
        val layer = d.layers.getOrNull(activeLayerIndex) ?: return false
        if (layer.locked || !layer.visible) {
            message = "Active layer is locked or hidden"
            return false
        }
        val maskMode = maskEdit && layer.mask != null
        val effTool = if (eraser && tool != Tool.ERASER) Tool.ERASER else tool
        if (maskMode && effTool.isShape) { message = "Shapes are not available while editing a mask"; return false }
        if (!maskMode && layer.alphaLock && effTool == Tool.ERASER) { message = "Alpha lock is on: the eraser is disabled on this layer"; return false }
        if (eraser && tool != Tool.ERASER) {
            savedTool = tool
            tool = Tool.ERASER
        }
        val target = if (maskMode) layer.mask!! else layer.bitmap
        undoBase = target.copy(target.config ?: Bitmap.Config.ARGB_8888, false)
        strokeLayer = layer
        strokeTarget = target
        strokeMask = maskMode
        strokeDirect = maskMode || tool == Tool.ERASER
        val cv: Canvas
        if (strokeDirect) {
            cv = Canvas(target)
        } else {
            val sb = strokeBitmap?.takeIf { it.width == d.width && it.height == d.height }
                ?: Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888).also { strokeBitmap = it }
            sb.eraseColor(0)
            cv = Canvas(sb)
        }
        selection?.let { cv.clipPath(it) }
        targetCanvas = cv
        strokeActive = true
        lastX = x; lastY = y; lastP = p
        rawX = x; rawY = y; rawP = p
        strokePoints.clear()
        strokePoints.add(x to y)
        if (tool.isShape) {
            shapeSx = x; shapeSy = y
            revision++
            return true
        }
        stamp(x, y, p)
        toNext = step()
        revision++
        return true
    }

    fun strokeTo(x: Float, y: Float, p: Float) {
        if (!strokeActive) return
        if (tool.isShape) { shapeTo(x, y); return }
        val k = 1f - stabilization.coerceIn(0f, 0.92f)
        val nx = lastX + (x - lastX) * k
        val ny = lastY + (y - lastY) * k
        val np = lastP + (p - lastP) * k
        segment(lastX, lastY, lastP, nx, ny, np)
        lastX = nx; lastY = ny; lastP = np
        rawX = x; rawY = y; rawP = p
        strokePoints.add(x to y)
        revision++
    }

    private val fillPaint2 = Paint(Paint.ANTI_ALIAS_FLAG)

    private fun strokeLine(x0: Float, y0: Float, x1: Float, y1: Float) {
        toNext = 0f
        segment(x0, y0, 1f, x1, y1, 1f)
        stamp(x1, y1, 1f)
    }

    private fun fillShape(x0: Float, y0: Float, x1: Float, y1: Float, oval: Boolean) {
        val c = targetCanvas ?: return
        val w = doc?.width?.toFloat() ?: return
        val h = doc?.height?.toFloat() ?: return
        fillPaint2.reset()
        fillPaint2.isAntiAlias = true
        fillPaint2.color = color or 0xFF000000.toInt()
        val l = minOf(x0, x1); val t = minOf(y0, y1); val r = maxOf(x0, x1); val b = maxOf(y0, y1)
        fun one(L: Float, T: Float, R: Float, B: Float) {
            if (oval) c.drawOval(RectF(L, T, R, B), fillPaint2) else c.drawRect(L, T, R, B, fillPaint2)
        }
        one(l, t, r, b)
        if (symmetry and 1 != 0) one(w - r, t, w - l, b)
        if (symmetry and 2 != 0) one(l, h - b, r, h - t)
        if (symmetry == 3) one(w - r, h - b, w - l, h - t)
    }

    private fun shapeTo(x: Float, y: Float) {
        val sb = strokeBitmap ?: return
        sb.eraseColor(0)
        rawX = x; rawY = y
        val sx = shapeSx
        val sy = shapeSy
        when (tool) {
            Tool.LINE -> strokeLine(sx, sy, x, y)
            Tool.RECT -> if (shapeFill) fillShape(sx, sy, x, y, false) else {
                strokeLine(sx, sy, x, sy); strokeLine(x, sy, x, y); strokeLine(x, y, sx, y); strokeLine(sx, y, sx, sy)
            }
            Tool.ELLIPSE -> if (shapeFill) fillShape(sx, sy, x, y, true) else {
                val cx = (sx + x) / 2f; val cy = (sy + y) / 2f
                val rx = kotlin.math.abs(x - sx) / 2f; val ry = kotlin.math.abs(y - sy) / 2f
                val n = 96
                var px = cx + rx
                var py = cy
                for (k in 1..n) {
                    val ang = (2.0 * Math.PI * k / n).toFloat()
                    val qx = cx + rx * kotlin.math.cos(ang)
                    val qy = cy + ry * kotlin.math.sin(ang)
                    strokeLine(px, py, qx, qy)
                    px = qx; py = qy
                }
            }
            else -> {}
        }
        revision++
    }

    /** Replace a hand-drawn stroke with a clean geometric primitive when confidence is high. */
    private fun correctStrokeOverlay() {
        val sb = strokeBitmap ?: return
        val pts = strokePoints
        if (pts.size < 5 || tool.isShape || tool == Tool.ERASER || tool == Tool.AIRBRUSH) return
        val minX = pts.minOf { it.first }; val maxX = pts.maxOf { it.first }
        val minY = pts.minOf { it.second }; val maxY = pts.maxOf { it.second }
        val w = maxX - minX; val h = maxY - minY
        val diag = hypot(w, h).coerceAtLeast(1f)
        if (diag < size * 1.5f) return
        val first = pts.first(); val last = pts.last()
        val closeDist = hypot(last.first - first.first, last.second - first.second)
        val closed = closeDist < diag * 0.22f && pts.size >= 12
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = this@EditorViewModel.color
            style = Paint.Style.STROKE
            strokeWidth = size.coerceAtLeast(1f)
            strokeCap = Paint.Cap.ROUND
            strokeJoin = Paint.Join.ROUND
        }
        val path = Path()
        if (!closed) {
            // A line is accepted only when almost every sample stays close to its endpoint axis.
            val dx = last.first - first.first; val dy = last.second - first.second
            val len = hypot(dx, dy).coerceAtLeast(1f)
            val maxDeviation = pts.maxOf { abs(dx * (first.second - it.second) - (first.first - it.first) * dy) / len }
            if (maxDeviation <= (diag * 0.075f).coerceAtLeast(size * 0.8f)) {
                path.moveTo(first.first, first.second); path.lineTo(last.first, last.second)
            } else return
        } else {
            // Detect angular corners BEFORE testing roundness. A hand-drawn square can
            // have a low radial deviation and was previously misclassified as a circle.
            val corners = ArrayList<Pair<Float, Float>>()
            val stride = (pts.size / 100).coerceAtLeast(1)
            for (i in pts.indices step stride) {
                val prev = pts[(i - 2 + pts.size) % pts.size]
                val cur = pts[i]
                val next = pts[(i + 2) % pts.size]
                val ax = prev.first - cur.first; val ay = prev.second - cur.second
                val bx = next.first - cur.first; val by = next.second - cur.second
                val denom = (hypot(ax, ay) * hypot(bx, by)).coerceAtLeast(1f)
                val cosine = ((ax * bx + ay * by) / denom).coerceIn(-1f, 1f)
                val angle = Math.toDegrees(kotlin.math.acos(cosine).toDouble())
                if (angle < 118.0 && (corners.isEmpty() || hypot(cur.first - corners.last().first, cur.second - corners.last().second) > diag * 0.10f)) {
                    corners.add(cur)
                }
            }
            // Merge a corner detected on both sides of the loop boundary.
            if (corners.size > 1 && hypot(corners.first().first - corners.last().first, corners.first().second - corners.last().second) < diag * 0.18f) {
                corners.removeAt(corners.lastIndex)
            }
            var polygonAccepted = false
            if (corners.size in 3..4) {
                val angles = corners.indices.map { i ->
                    val a = corners[(i - 1 + corners.size) % corners.size]
                    val b = corners[i]
                    val c = corners[(i + 1) % corners.size]
                    val ux = a.first - b.first; val uy = a.second - b.second
                    val vx = c.first - b.first; val vy = c.second - b.second
                    val d = (hypot(ux, uy) * hypot(vx, vy)).coerceAtLeast(1f)
                    Math.toDegrees(kotlin.math.acos(((ux * vx + uy * vy) / d).coerceIn(-1f, 1f)).toDouble())
                }
                val sides = corners.indices.map { i ->
                    val a = corners[i]; val b = corners[(i + 1) % corners.size]
                    hypot(b.first - a.first, b.second - a.second)
                }
                val validAngles = if (corners.size == 4) angles.all { it in 48.0..132.0 } else angles.all { it in 25.0..150.0 }
                val validSides = sides.all { it > diag * 0.12f }
                if (validAngles && validSides) {
                    path.moveTo(corners[0].first, corners[0].second)
                    corners.drop(1).forEach { path.lineTo(it.first, it.second) }
                    path.close()
                    polygonAccepted = true
                }
            }
            if (!polygonAccepted) {
                // A few isolated direction changes can come from hand jitter on a
                // circle/oval. Treat only a plausible 3- or 4-corner gesture as a
                // polygon candidate; otherwise continue with round-shape detection.
                if (corners.size in 3..4) return
                val cx = (minX + maxX) / 2f; val cy = (minY + maxY) / 2f
                val rx = w / 2f; val ry = h / 2f
                if (rx < size || ry < size) return
                val radii = pts.map { hypot(it.first - cx, it.second - cy) }
                val mean = radii.average().toFloat().coerceAtLeast(1f)
                val deviation = kotlin.math.sqrt(radii.map { (it - mean) * (it - mean) }.average()).toFloat() / mean
                if (deviation < 0.20f && w / h.coerceAtLeast(1f) in 0.72f..1.38f) {
                    val diameter = (w + h) / 4f
                    path.addOval(RectF(cx - diameter, cy - diameter, cx + diameter, cy + diameter), Path.Direction.CW)
                } else if (deviation < 0.24f) {
                    path.addOval(RectF(minX, minY, maxX, maxY), Path.Direction.CW)
                } else return
            }
        }
        sb.eraseColor(0)
        Canvas(sb).drawPath(path, paint)
    }

    private fun overlayAlpha(): Float = opacity * profile(tool).composite

    fun endStroke() {
        if (!strokeActive) return
        if (!tool.isShape) segment(lastX, lastY, lastP, rawX, rawY, rawP)
        if (shapeCorrectionEnabled && !strokeDirect && !strokeMask) correctStrokeOverlay()
        val layer = strokeLayer
        val base = undoBase
        if (layer != null && base != null) {
            if (!strokeDirect) {
                strokeBitmap?.let {
                    compPaint.alpha = (overlayAlpha() * 255f).roundToInt().coerceIn(0, 255)
                    compPaint.xfermode = if (layer.alphaLock) PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP) else null
                    Canvas(layer.bitmap).drawBitmap(it, 0f, 0f, compPaint)
                    compPaint.xfermode = null
                }
            }
            pushUndo(layer.id, base, strokeMask)
        }
        clearStrokeState()
        markDirty()
        revision++
    }

    fun cancelStroke() {
        if (!strokeActive) return
        val base = undoBase
        if (base != null) {
            if (strokeDirect) strokeTarget?.let { restore(it, base) }
            base.recycle()
        }
        clearStrokeState()
        revision++
    }

    private fun clearStrokeState() {
        savedTool?.let { tool = it }
        savedTool = null
        strokeActive = false
        strokeDirect = false
        strokeMask = false
        strokeTarget = null
        strokeLayer = null
        undoBase = null
        targetCanvas = null
        strokePoints.clear()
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

    private fun pushUndo(layerId: String, bmp: Bitmap, isMask: Boolean = false) {
        undoStack.addLast(UndoEntry(layerId, bmp, isMask))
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
            val target = if (e.isMask) layer?.mask else layer?.bitmap
            if (layer == null || target == null) { e.bitmap.recycle(); continue }
            val cur = target.copy(target.config ?: Bitmap.Config.ARGB_8888, false)
            restore(target, e.bitmap)
            e.bitmap.recycle()
            to.addLast(UndoEntry(layer.id, cur, e.isMask))
            break
        }
        refreshUndoFlags()
        revision++
        markDirty()
    }

    // ---------- fill / picker ----------

    fun tapTool(x: Float, y: Float) {
        val d = doc ?: return
        if (playing || exporting || baking || floating != null) return
        when (tool) {
            Tool.TEXT -> {
                val l = d.layers.getOrNull(activeLayerIndex)
                if (l == null || l.locked || !l.visible) { message = "Active layer is locked or hidden"; return }
                if (maskEdit) { message = "Finish editing the mask first"; return }
                textRequest = floatArrayOf(x, y)
            }
            Tool.FILL -> {
                val layer = d.layers.getOrNull(activeLayerIndex) ?: return
                if (layer.locked || !layer.visible) { message = "Active layer is locked or hidden"; return }
                if (maskEdit) { message = "Fill is not available while editing a mask"; return }
                if (layer.alphaLock) { message = "Alpha lock is on: fill is disabled on this layer"; return }
                val w = d.width; val h = d.height
                val px = IntArray(w * h)
                layer.bitmap.getPixels(px, 0, w, 0, 0, w, h)
                val fill = (color and 0xFFFFFF) or ((opacity * 255f).roundToInt().coerceIn(1, 255) shl 24)
                val base = layer.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                if (PixelOps.floodFill(px, w, h, x.toInt(), y.toInt(), fill, 32)) {
                    val sel = selection
                    if (sel == null) {
                        layer.bitmap.setPixels(px, 0, w, 0, 0, w, h)
                    } else {
                        val tmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        tmp.setPixels(px, 0, w, 0, 0, w, h)
                        val lc = Canvas(layer.bitmap)
                        lc.save()
                        lc.clipPath(sel)
                        lc.drawColor(0, PorterDuff.Mode.CLEAR)
                        lc.drawBitmap(tmp, 0f, 0f, null)
                        lc.restore()
                        tmp.recycle()
                    }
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
        thumbEpoch++
        layersTick++
        revision++
        markDirty()
    }

    fun setActive(i: Int) { activeLayerIndex = i; maskEdit = false; layersTick++ }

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
        val tmp = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888)
        val tc = Canvas(tmp)
        tc.drawBitmap(up.bitmap, 0f, 0f, null)
        up.mask?.let { m -> tc.drawBitmap(m, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) }) }
        compPaint.alpha = (up.opacity * 255f).roundToInt().coerceIn(0, 255)
        compPaint.xfermode = LayerRender.xfer(up.blend)
        Canvas(low.bitmap).drawBitmap(tmp, 0f, 0f, compPaint)
        compPaint.xfermode = null
        tmp.recycle()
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
        if ((d.background ushr 24) == 0) c.drawRect(0f, 0f, w, h, checkerPaint)
        else { fillPaint.color = d.background; c.drawRect(0f, 0f, w, h, fillPaint) }
        d.backgroundBitmap?.takeUnless { it.isRecycled }?.let { c.drawBitmap(it, null, RectF(0f, 0f, w, h), Paint(Paint.FILTER_BITMAP_FLAG)) }
        if (livePreview && !playing) {
            liveBitmap?.let { lb ->
                if (!lb.isRecycled) {
                    layerPaint.alpha = 255
                    layerPaint.isFilterBitmap = true
                    c.drawBitmap(lb, null, android.graphics.RectF(0f, 0f, w, h), layerPaint)
                }
            }
        }
        if (isAnim && onionEnabled && !playing) {
            for (k in onionPrev downTo 1) {
                animFrames.getOrNull(boundFrame - k)?.let { drawOnion(c, it, 0xFFFF5A5A.toInt(), onionOpacity * (1f - (k - 1) * 0.25f)) }
            }
            for (k in 1..onionNext) {
                animFrames.getOrNull(boundFrame + k)?.let { drawOnion(c, it, 0xFF4ADE80.toInt(), onionOpacity * (1f - (k - 1) * 0.25f)) }
            }
        }
        val scratch = renderScratch ?: LayerRender.Scratch(d.width, d.height).also { renderScratch = it }
        LayerRender.draw(c, d.layers, { l -> if (isAnim && playing) animFrames.getOrNull(currentFrame)?.cels?.get(l.id) else l.bitmap }, scratch, viewScale < 2f) { l ->
            if (strokeActive && l === strokeLayer && !strokeDirect) {
                strokeBitmap?.let {
                    layerPaint.alpha = (l.opacity * overlayAlpha() * 255f).roundToInt().coerceIn(0, 255)
                    layerPaint.xfermode = LayerRender.xfer(l.blend)
                    c.drawBitmap(it, 0f, 0f, layerPaint)
                    layerPaint.xfermode = null
                }
            }
            val fl = floating
            if (fl != null && l === floatLayer) {
                layerPaint.alpha = (l.opacity * 255f).roundToInt().coerceIn(0, 255)
                layerPaint.xfermode = LayerRender.xfer(l.blend)
                layerPaint.isFilterBitmap = true
                c.drawBitmap(fl, floatMatrix, layerPaint)
                layerPaint.xfermode = null
            }
        }
        drawOverlays(c, viewScale, d)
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
        if (floating != null) { message = "Apply or cancel the transform first"; return true }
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
        if (livePreview) refreshLive()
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
        return AnimInfo(fps, frames, boundFrame.coerceAtLeast(0), onionEnabled, onionPrev, onionNext, onionOpacity, audio)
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
            prepareAudio()
            var i = currentFrame
            var next = SystemClock.elapsedRealtime()
            while (true) {
                currentFrame = i
                syncAudio(i)
                revision++
                next += animFrames[i].hold * 1000L / fps
                val wait = next - SystemClock.elapsedRealtime()
                if (wait > 0) delay(wait)
                i++
                if (i >= animFrames.size) {
                    if (loop) { i = 0; restartAudio() } else break
                }
            }
            stopPlay()
        }
    }

    fun stopPlay() {
        if (!playing) return
        playJob?.cancel()
        releasePlayer()
        playing = false
        bindFrame(currentFrame)
    }

    private fun renderFrame(d: PaintDocument, f: Frame, w: Int, h: Int, forceOpaque: Boolean): Bitmap {
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bg = if ((d.background ushr 24) == 0) (if (forceOpaque && d.backgroundBitmap == null) Color.WHITE else 0) else d.background
        if ((bg ushr 24) != 0) c.drawColor(bg)
        c.scale(w / d.width.toFloat(), h / d.height.toFloat())
        d.backgroundBitmap?.takeUnless { it.isRecycled }?.let { c.drawBitmap(it, null, RectF(0f, 0f, d.width.toFloat(), d.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG)) }
        val scratch = LayerRender.Scratch(d.width, d.height)
        LayerRender.draw(c, d.layers, { l -> f.cels[l.id] }, scratch, true)
        scratch.recycle()
        return bmp
    }

    fun cancelExport() { exportJob?.cancel() }

    fun exportAnimation(uri: Uri, o: ExportOpts) {
        val d = doc ?: return
        if (!isAnim || playing || exporting || baking) return
        flushCurrent()
        val frames = animFrames.toList()
        val fpsNow = fps
        val audioF = if (audio != null) audioFile() else null
        val audioStartUs = (audio?.startFrame ?: 0).toLong() * 1_000_000L / fpsNow
        var audioWritten = false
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
                        GifExporter.export(tmp, tw, th, (d.background ushr 24) == 0 && d.backgroundBitmap == null, delays, render, { exportProgress = it }, { !isActive })
                    } else {
                        val seq = ArrayList<Int>()
                        frames.forEachIndexed { i, f -> repeat(f.hold) { seq.add(i) } }
                        val bpp = when (o.quality) { 0 -> 0.05f; 2 -> 0.2f; else -> 0.1f }
                        val bitrate = (tw.toFloat() * th * fpsNow * bpp).toInt().coerceIn(500_000, 40_000_000)
                        audioWritten = Mp4Exporter.export(tmp, tw, th, fpsNow, bitrate, seq.toIntArray(), render, { exportProgress = it }, { !isActive }, audioF, audioStartUs)
                    }
                }
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(uri, "w").use { out ->
                        requireNotNull(out) { "Cannot write to the selected location" }
                        tmp.inputStream().use { it.copyTo(out) }
                    }
                }
                message = if (audioF != null && o.format == "mp4" && !audioWritten) "Animation exported (audio skipped: only AAC/M4A audio can be added to MP4)" else "Animation exported"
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
    fun sceneEdited() { markDirty(false); refreshLive() }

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
                        poseScene(copy, copyClip, i, n, pf, turntable, baseYaw, hy)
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

    /** Imports a picture as the project-wide background, fitted inside the canvas. */
    fun importBackgroundImage(uri: Uri) {
        val d = doc ?: return
        if (busy()) return
        val cr = getApplication<Application>().contentResolver
        viewModelScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    cr.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Invalid image")
                    var sample = 1
                    while (bounds.outWidth / (sample * 2) >= d.width && bounds.outHeight / (sample * 2) >= d.height) sample *= 2
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    val src = cr.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, opts) } ?: throw IOException("Cannot read image")
                    val out = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888)
                    val scale = minOf(d.width.toFloat() / src.width, d.height.toFloat() / src.height)
                    val dw = src.width * scale; val dh = src.height * scale
                    Canvas(out).drawBitmap(src, null, RectF((d.width-dw)/2f, (d.height-dh)/2f, (d.width+dw)/2f, (d.height+dh)/2f), Paint(Paint.FILTER_BITMAP_FLAG))
                    src.recycle()
                    out
                }
                d.backgroundBitmap?.let { if (!it.isRecycled) it.recycle() }
                d.backgroundBitmap = bitmap
                revision++; thumbEpoch++; markDirty(false)
                message = "Background image added"
            } catch (t: Throwable) { error = "Background import failed: ${t.message}" }
        }
    }

    fun removeBackgroundImage() {
        val d = doc ?: return
        d.backgroundBitmap?.let { if (!it.isRecycled) it.recycle() }
        d.backgroundBitmap = null
        revision++; thumbEpoch++; markDirty(false)
        message = "Background image removed"
    }

    /** Imports one image as a movable floating object on the current animation frame. */
    fun importFrameImage(uri: Uri) {
        val d = doc ?: return
        if (!isAnim || busy()) return
        if (floatingActive) floatCancel()
        val currentLayer = d.layers.getOrNull(activeLayerIndex) ?: return
        if (currentLayer.locked) { message = "Active track is locked"; return }
        if (d.layers.size >= maxLayers) { message = "Layer limit reached; unlock space for an imported image"; return }
        flushCurrent()
        val cr = getApplication<Application>().contentResolver
        viewModelScope.launch {
            try {
                val image = withContext(Dispatchers.IO) {
                    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                    cr.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, bounds) }
                    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) throw IOException("Invalid image")
                    var sample = 1
                    val maxSide = maxOf(d.width, d.height)
                    while (maxOf(bounds.outWidth / (sample * 2), bounds.outHeight / (sample * 2)) > maxSide * 2) sample *= 2
                    val opts = BitmapFactory.Options().apply { inSampleSize = sample }
                    val src = cr.openInputStream(uri).use { BitmapFactory.decodeStream(it, null, opts) }
                        ?: throw IOException("Cannot read image")
                    val maxW = (d.width * 0.68f).coerceAtLeast(1f)
                    val maxH = (d.height * 0.68f).coerceAtLeast(1f)
                    val scale = minOf(1f, maxW / src.width, maxH / src.height)
                    if (scale >= 0.999f) src else {
                        val resized = Bitmap.createScaledBitmap(
                            src,
                            (src.width * scale).roundToInt().coerceAtLeast(1),
                            (src.height * scale).roundToInt().coerceAtLeast(1),
                            true
                        )
                        if (resized !== src) src.recycle()
                        resized
                    }
                }
                if (floatingActive) floatCancel()
                // Keep imported artwork isolated so it can still be repositioned or resized
                // after the initial Apply action using Select → Transform active layer.
                val importedLayer = PaintLayer(
                    name = "Imported image",
                    bitmap = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ARGB_8888),
                    touched = true
                )
                d.layers.add(activeLayerIndex + 1, importedLayer)
                activeLayerIndex += 1
                layersTick++
                floatBase = importedLayer.bitmap.copy(Bitmap.Config.ARGB_8888, false)
                floating = image
                floatLayer = importedLayer
                floatMatrix.reset()
                floatMatrix.postTranslate(
                    (d.width - image.width) / 2f,
                    (d.height - image.height) / 2f
                )
                importedLayer.touched = true
                floatingActive = true
                revision++
                message = "Drag or pinch to position · Apply to finish. You can transform it later as a separate layer."
            } catch (t: Throwable) {
                error = "Image import failed: ${t.message}"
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
        releasePlayer()
        liveJob?.cancel()
        super.onCleared()
    }

    // ================= Phase 8: thumbnails, audio, camera keys, live 3D preview =================

    val frameVer = mutableStateMapOf<String, Int>()
    var thumbEpoch by mutableIntStateOf(0); private set
    var audio by mutableStateOf<AudioClip?>(null); private set
    var keyTick by mutableIntStateOf(0); private set
    var livePreview by mutableStateOf(false); private set
    private var liveBitmap: Bitmap? = null
    private var liveJob: Job? = null
    private var player: MediaPlayer? = null
    private var audioStarted = false

    fun frameVersion(id: String): Int = frameVer[id] ?: 0

    private fun bumpFrame() {
        animFrames.getOrNull(boundFrame)?.let { frameVer[it.id] = (frameVer[it.id] ?: 0) + 1 }
    }

    /** Small preview of one frame for the timeline (called off the main thread). */
    fun renderThumb(i: Int, w: Int = 112): Bitmap? {
        val d = doc ?: return null
        val f = animFrames.getOrNull(i) ?: return null
        val h = maxOf(1, (w * d.height / d.width.toFloat()).toInt())
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        c.drawColor(if ((d.background ushr 24) == 0) 0xFFE8E8EE.toInt() else d.background)
        c.scale(w / d.width.toFloat(), h / d.height.toFloat())
        d.backgroundBitmap?.takeUnless { it.isRecycled }?.let { c.drawBitmap(it, null, RectF(0f, 0f, d.width.toFloat(), d.height.toFloat()), Paint(Paint.FILTER_BITMAP_FLAG)) }
        val bound = i == boundFrame
        val scratch = LayerRender.Scratch(d.width, d.height)
        try {
            LayerRender.draw(c, d.layers.toList(), { l ->
                val cel: Bitmap? = if (bound) (if (l.touched) l.bitmap else null) else f.cels[l.id]
                if (cel == null || cel.isRecycled) null else cel
            }, scratch, true)
        } catch (_: Exception) {
        }
        scratch.recycle()
        return bmp
    }

    // ----- audio -----

    private fun audioFile(): File? {
        val a = audio ?: return null
        val f = File(getApplication<Application>().cacheDir, "audio_cache.${a.ext}")
        if (!f.exists() || f.length() != a.bytes.size.toLong()) f.writeBytes(a.bytes)
        return f
    }

    fun importAudio(uri: Uri) {
        if (!isAnim || busy()) return
        val cr = getApplication<Application>().contentResolver
        val cache = getApplication<Application>().cacheDir
        viewModelScope.launch {
            try {
                val (bytes, name) = withContext(Dispatchers.IO) {
                    val b = cr.openInputStream(uri).use { ins ->
                        requireNotNull(ins) { "Cannot open the file" }
                        ins.readBytes()
                    }
                    if (b.size > 25 * 1024 * 1024) throw java.io.IOException("Audio file is larger than 25 MB")
                    var nm = "audio"
                    cr.query(uri, null, null, null, null)?.use { c ->
                        val i = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        if (i >= 0 && c.moveToFirst()) nm = c.getString(i)
                    }
                    Pair(b, nm)
                }
                val ext = name.substringAfterLast('.', "").lowercase().ifEmpty { "m4a" }.take(5)
                val ok = withContext(Dispatchers.IO) {
                    val f = File(cache, "audio_check.$ext")
                    f.writeBytes(bytes)
                    try {
                        val r = MediaMetadataRetriever()
                        r.setDataSource(f.path)
                        val dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                        r.release()
                        dur != null
                    } catch (_: Throwable) {
                        false
                    } finally {
                        f.delete()
                    }
                }
                if (!ok) throw java.io.IOException("This audio format is not supported on this device")
                audio = AudioClip(name, ext, bytes)
                framesTick++
                markDirty(false)
                message = "Audio added: $name (any playable format previews; MP4 export includes AAC/M4A only)"
            } catch (t: Throwable) {
                error = "Audio import failed: ${t.message}"
            }
        }
    }

    fun removeAudio() { stopPlay(); audio = null; framesTick++; markDirty(false) }
    fun setAudioVolume(v: Float) { audio?.volume = v.coerceIn(0f, 1f); player?.setVolume(v, v); framesTick++; markDirty(false) }
    fun setAudioStart(f: Int) { audio?.startFrame = f.coerceAtLeast(0); framesTick++; markDirty(false) }

    private fun prepareAudio() {
        releasePlayer()
        val a = audio ?: return
        val f = audioFile() ?: return
        try {
            val mp = MediaPlayer()
            mp.setDataSource(f.path)
            mp.prepare()
            mp.setVolume(a.volume, a.volume)
            player = mp
            audioStarted = false
        } catch (t: Throwable) {
            message = "Audio preview failed: ${t.message}"
            releasePlayer()
        }
    }

    private fun syncAudio(frameIdx: Int) {
        val a = audio ?: return
        val mp = player ?: return
        if (audioStarted) return
        val tlMs = animFrames.take(frameIdx).sumOf { it.hold }.toLong() * 1000L / fps
        val startMs = a.startFrame.toLong() * 1000L / fps
        if (tlMs >= startMs) {
            try {
                mp.seekTo((tlMs - startMs).toInt())
                mp.start()
                audioStarted = true
            } catch (_: Throwable) {
            }
        }
    }

    private fun restartAudio() {
        try { player?.pause() } catch (_: Throwable) {}
        audioStarted = false
    }

    private fun releasePlayer() {
        try { player?.release() } catch (_: Throwable) {}
        player = null
        audioStarted = false
    }

    // ----- camera keys (hybrid) -----

    fun cameraKeyFrames(): List<Int> = hybrid?.cameraKeys?.keys?.toList() ?: emptyList()

    fun setCameraKey() {
        val sc = hybridScene ?: return
        val hy = hybrid ?: return
        val c = sc.camera
        hy.cameraKeys[currentFrame] = floatArrayOf(c.yaw, c.pitch, c.dist, c.target[0], c.target[1], c.target[2])
        keyTick++
        markDirty(false)
        message = "Camera key set at frame ${currentFrame + 1}"
        refreshLive()
    }

    fun deleteCameraKey() {
        hybrid?.cameraKeys?.remove(currentFrame)
        keyTick++
        markDirty(false)
        refreshLive()
    }

    fun clearCameraKeys() {
        hybrid?.cameraKeys?.clear()
        keyTick++
        markDirty(false)
        refreshLive()
    }

    private fun poseScene(copy: Scene3D, clip: Clip?, i: Int, n: Int, pf: Int, turntable: Boolean, baseYaw: Float, hy: HybridInfo) {
        if (clip != null) copy.frame = HybridMath.clipFrame(i, pf, clip.fps, clip.length, clip.loop)
        val ck = HybridMath.camAt(hy.cameraKeys, i)
        if (ck != null) {
            copy.camera.yaw = ck[0]; copy.camera.pitch = ck[1]; copy.camera.dist = ck[2]
            copy.camera.target[0] = ck[3]; copy.camera.target[1] = ck[4]; copy.camera.target[2] = ck[5]
        } else if (turntable) {
            copy.camera.yaw = baseYaw + 360f * i / maxOf(1, n)
        }
    }

    // ----- live 3D preview (half resolution, re-rendered when the frame or scene changes) -----

    fun toggleLive(on: Boolean) {
        livePreview = on
        if (on) {
            refreshLive()
        } else {
            liveJob?.cancel()
            liveBitmap = null
            revision++
        }
    }

    fun refreshLive() {
        if (!livePreview || baking || exporting || playing) return
        val d = doc ?: return
        val sc = hybridScene ?: return
        val hy = hybrid ?: return
        liveJob?.cancel()
        val frame = currentFrame
        val n = animFrames.size
        val pf = fps
        val turntable = hy.turntable
        val copy = Scene3D.fromJson(sc.toJson(), sc.textures)
        val clip = Rig.activeClip(copy)
        copy.useClip = clip != null
        val baseYaw = copy.camera.yaw
        val w = maxOf(2, d.width / 2)
        val h = maxOf(2, d.height / 2)
        liveJob = viewModelScope.launch {
            try {
                delay(150)
                val list = withContext(Dispatchers.Default) {
                    OffscreenGl.render(copy, w, h, 1, { _ -> poseScene(copy, clip, frame, n, pf, turntable, baseYaw, hy) }, { }, { !isActive })
                }
                val old = liveBitmap
                liveBitmap = list.firstOrNull()
                old?.recycle()
                revision++
            } catch (e: CancellationException) {
            } catch (t: Throwable) {
                livePreview = false
                message = "Live 3D preview failed: ${t.message}"
            }
        }
    }

    // ================= Phase 9: drawing tools =================

    var symmetry by mutableIntStateOf(0); private set
    var shapeFill by mutableStateOf(false)
    var maskEdit by mutableStateOf(false); private set
    var textRequest by mutableStateOf<FloatArray?>(null)
    var floatingActive by mutableStateOf(false); private set
    var hasSelection by mutableStateOf(false); private set
    private var selection: Path? = null
    private var lassoPath: Path? = null
    private var selStartX = 0f
    private var selStartY = 0f
    private var floating: Bitmap? = null
    private var floatBase: Bitmap? = null
    private var floatLayer: PaintLayer? = null
    private val floatMatrix = Matrix()
    private var renderScratch: LayerRender.Scratch? = null
    private val antsBlack = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF000000.toInt() }
    private val antsWhite = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt() }
    private val guidePaint = Paint().apply { color = 0xAA22D3EE.toInt() }

    fun changeSymmetry(v: Int) { symmetry = v; revision++ }

    private fun drawOverlays(c: Canvas, scale: Float, d: PaintDocument) {
        val s = 1f / max(scale, 0.01f)
        selection?.let { p ->
            antsBlack.strokeWidth = 2f * s
            antsWhite.strokeWidth = 2f * s
            antsWhite.pathEffect = DashPathEffect(floatArrayOf(8f * s, 8f * s), 0f)
            c.drawPath(p, antsBlack)
            c.drawPath(p, antsWhite)
        }
        if (symmetry != 0) {
            guidePaint.strokeWidth = 1.5f * s
            val w = d.width.toFloat()
            val h = d.height.toFloat()
            if (symmetry and 1 != 0) c.drawLine(w / 2f, 0f, w / 2f, h, guidePaint)
            if (symmetry and 2 != 0) c.drawLine(0f, h / 2f, w, h / 2f, guidePaint)
        }
    }

    // ----- layer properties -----

    fun setBlend(i: Int, b: BlendMode) { doc?.layers?.getOrNull(i)?.blend = b; layersChanged() }

    fun toggleClip(i: Int) {
        val l = doc?.layers?.getOrNull(i) ?: return
        if (i == 0) { message = "The bottom layer has nothing to clip to"; return }
        l.clip = !l.clip
        layersChanged()
    }

    fun toggleAlphaLock(i: Int) { doc?.layers?.getOrNull(i)?.let { it.alphaLock = !it.alphaLock }; layersChanged() }

    fun addMask(i: Int) {
        val d = doc ?: return
        val l = d.layers.getOrNull(i) ?: return
        if (isAnim) { message = "Layer masks are available in drawing projects (not in animations)"; return }
        if (l.mask != null) return
        val m = Bitmap.createBitmap(d.width, d.height, Bitmap.Config.ALPHA_8)
        m.eraseColor(Color.BLACK)
        l.mask = m
        layersChanged()
    }

    fun toggleMaskEdit() {
        val l = doc?.layers?.getOrNull(activeLayerIndex)
        if (l?.mask == null) { message = "Add a mask to the active layer first"; return }
        maskEdit = !maskEdit
        layersTick++
        revision++
    }

    fun invertMask(i: Int) {
        val l = doc?.layers?.getOrNull(i) ?: return
        val m = l.mask ?: return
        pushUndo(l.id, m.copy(Bitmap.Config.ALPHA_8, false), true)
        val buf = java.nio.ByteBuffer.allocate(m.byteCount)
        m.copyPixelsToBuffer(buf)
        val arr = buf.array()
        for (k in arr.indices) arr[k] = (255 - (arr[k].toInt() and 0xFF)).toByte()
        buf.rewind()
        m.copyPixelsFromBuffer(buf)
        layersChanged()
    }

    fun deleteMask(i: Int) {
        val l = doc?.layers?.getOrNull(i) ?: return
        l.mask = null
        if (i == activeLayerIndex) maskEdit = false
        layersChanged()
    }

    fun applyMask(i: Int) {
        val l = doc?.layers?.getOrNull(i) ?: return
        val m = l.mask ?: return
        if (l.locked) { message = "Layer is locked"; return }
        pushUndo(l.id, l.bitmap.copy(Bitmap.Config.ARGB_8888, false))
        Canvas(l.bitmap).drawBitmap(m, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
        l.mask = null
        if (i == activeLayerIndex) maskEdit = false
        layersChanged()
    }

    // ----- selection -----

    fun selBegin(x: Float, y: Float) {
        selStartX = x
        selStartY = y
        selection = null
        hasSelection = false
        lassoPath = if (tool == Tool.LASSO) Path().apply { moveTo(x, y) } else null
        revision++
    }

    fun selMove(x: Float, y: Float) {
        val p = Path()
        when (tool) {
            Tool.SEL_RECT -> p.addRect(minOf(selStartX, x), minOf(selStartY, y), maxOf(selStartX, x), maxOf(selStartY, y), Path.Direction.CW)
            Tool.SEL_ELLIPSE -> p.addOval(RectF(minOf(selStartX, x), minOf(selStartY, y), maxOf(selStartX, x), maxOf(selStartY, y)), Path.Direction.CW)
            Tool.LASSO -> {
                val lp = lassoPath ?: return
                lp.lineTo(x, y)
                p.addPath(lp)
                p.close()
            }
            else -> return
        }
        selection = p
        revision++
    }

    fun selEnd() {
        val p = selection
        if (p == null) { hasSelection = false; return }
        val b = RectF()
        p.computeBounds(b, true)
        if (b.width() < 3f && b.height() < 3f) {
            selection = null
            hasSelection = false
        } else {
            hasSelection = true
        }
        lassoPath = null
        revision++
    }

    fun deselect() { selection = null; hasSelection = false; revision++ }

    fun invertSelection() {
        val s = selection ?: run { message = "Make a selection first"; return }
        s.toggleInverseFillType()
        revision++
    }

    private fun editableLayer(): PaintLayer? {
        val d = doc ?: return null
        if (busy() || strokeActive) return null
        val l = d.layers.getOrNull(activeLayerIndex) ?: return null
        if (l.locked || !l.visible) { message = "Active layer is locked or hidden"; return null }
        if (maskEdit) { message = "Finish editing the mask first"; return null }
        return l
    }

    fun clearSelectionContent() {
        val l = editableLayer() ?: return
        if (l.alphaLock) { message = "Alpha lock is on"; return }
        pushUndo(l.id, l.bitmap.copy(Bitmap.Config.ARGB_8888, false))
        val c = Canvas(l.bitmap)
        selection?.let { c.clipPath(it) }
        c.drawColor(0, PorterDuff.Mode.CLEAR)
        markDirty()
        revision++
    }

    fun fillSelection() {
        val l = editableLayer() ?: return
        pushUndo(l.id, l.bitmap.copy(Bitmap.Config.ARGB_8888, false))
        val c = Canvas(l.bitmap)
        selection?.let { c.clipPath(it) }
        val col = (color and 0xFFFFFF) or ((opacity * 255f).roundToInt().coerceIn(1, 255) shl 24)
        c.drawColor(col, if (l.alphaLock) PorterDuff.Mode.SRC_ATOP else PorterDuff.Mode.SRC_OVER)
        markDirty()
        revision++
    }

    // ----- floating transform of selection (or of the whole layer) -----

    fun liftSelection(copy: Boolean) {
        val d = doc ?: return
        val l = editableLayer() ?: return
        if (l.alphaLock) { message = "Turn alpha lock off to transform"; return }
        val sel = selection
        val r = RectF(0f, 0f, d.width.toFloat(), d.height.toFloat())
        if (sel != null && !sel.isInverseFillType) {
            val b = RectF()
            sel.computeBounds(b, true)
            if (!b.intersect(r)) { message = "The selection is outside the canvas"; return }
            r.set(b)
        }
        val left = kotlin.math.floor(r.left).toInt()
        val top = kotlin.math.floor(r.top).toInt()
        val bw = kotlin.math.ceil(r.right).toInt() - left
        val bh = kotlin.math.ceil(r.bottom).toInt() - top
        if (bw <= 0 || bh <= 0) return
        val fl = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
        val c = Canvas(fl)
        c.translate(-left.toFloat(), -top.toFloat())
        if (sel != null) c.clipPath(sel)
        c.drawBitmap(l.bitmap, 0f, 0f, null)
        floatBase = l.bitmap.copy(Bitmap.Config.ARGB_8888, false)
        if (!copy) {
            val lc = Canvas(l.bitmap)
            if (sel != null) lc.clipPath(sel)
            lc.drawColor(0, PorterDuff.Mode.CLEAR)
        }
        floating = fl
        floatLayer = l
        floatMatrix.reset()
        floatMatrix.postTranslate(left.toFloat(), top.toFloat())
        l.touched = true
        floatingActive = true
        revision++
    }

    fun floatGesture(zoom: Float, rotDeg: Float, dx: Float, dy: Float, cx: Float, cy: Float) {
        if (floating == null) return
        if (zoom != 1f) floatMatrix.postScale(zoom, zoom, cx, cy)
        if (rotDeg != 0f) floatMatrix.postRotate(rotDeg, cx, cy)
        floatMatrix.postTranslate(dx, dy)
        revision++
    }

    fun floatFlip(horizontal: Boolean) {
        val fl = floating ?: return
        val r = RectF(0f, 0f, fl.width.toFloat(), fl.height.toFloat())
        floatMatrix.mapRect(r)
        if (horizontal) floatMatrix.postScale(-1f, 1f, r.centerX(), r.centerY()) else floatMatrix.postScale(1f, -1f, r.centerX(), r.centerY())
        revision++
    }

    private fun endFloating() {
        floating = null
        floatBase = null
        floatLayer = null
        floatingActive = false
    }

    fun floatApply() {
        val fl = floating ?: return
        val l = floatLayer ?: return
        val base = floatBase ?: return
        Canvas(l.bitmap).drawBitmap(fl, floatMatrix, Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG))
        pushUndo(l.id, base)
        val wasImportedArtwork = l.name == "Imported image"
        endFloating()
        fl.recycle()
        selection = null
        hasSelection = false
        markDirty()
        revision++
        if (wasImportedArtwork) message = "Applied on its own layer. To move or resize later: choose a Select tool → Transform active layer."
    }

    fun floatCancel() {
        val fl = floating ?: return
        val l = floatLayer
        val base = floatBase
        if (l != null && base != null) {
            restore(l.bitmap, base)
            base.recycle()
        }
        endFloating()
        fl.recycle()
        revision++
    }

    // ----- text tool -----

    fun cancelText() { textRequest = null }

    fun commitText(text: String) {
        val req = textRequest ?: return
        textRequest = null
        if (text.isBlank()) return
        val l = editableLayer() ?: return
        pushUndo(l.id, l.bitmap.copy(Bitmap.Config.ARGB_8888, false))
        val c = Canvas(l.bitmap)
        selection?.let { c.clipPath(it) }
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = color
        p.alpha = (opacity * 255f).roundToInt().coerceIn(1, 255)
        p.textSize = max(8f, size * 2f)
        if (l.alphaLock) p.xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC_ATOP)
        var y = req[1]
        for (line in text.split("\n")) {
            c.drawText(line, req[0], y, p)
            y += p.textSize * 1.2f
        }
        markDirty()
        revision++
    }
}
