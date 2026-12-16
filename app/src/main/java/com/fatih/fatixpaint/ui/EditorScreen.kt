package com.fatih.fatixpaint.ui

import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.draw.clip
import android.graphics.Color as AColor
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fatih.fatixpaint.core.ExportOpts
import com.fatih.fatixpaint.core.BlendMode
import com.fatih.fatixpaint.core.PaintLayer
import com.fatih.fatixpaint.core.PixelOps
import com.fatih.fatixpaint.core.Tool
import kotlin.math.min

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditorScreen(projectId: String, session: Int, onExit: () -> Unit) {
    val vm: EditorViewModel = viewModel(key = "editor-$projectId-$session")
    LaunchedEffect(projectId) { vm.load(projectId) }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) vm.saveIfDirty() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    val exit = { if (!vm.exporting && !vm.baking) vm.saveIfDirty { vm.stopPlay(); vm.release(); onExit() } }
    BackHandler { exit() }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) { vm.message?.let { snackbar.showSnackbar(it); vm.message = null } }

    var menu by remember { mutableStateOf(false) }
    var showLayers by remember { mutableStateOf(false) }
    var showColor by remember { mutableStateOf(false) }
    var showBrush by remember { mutableStateOf(false) }
    var activeToolGroup by remember { mutableStateOf("Draw") }
    var showToolPanel by remember { mutableStateOf(false) }
    var showCanvasGuides by remember { mutableStateOf(false) }
    var showExport by remember { mutableStateOf(false) }
    var showHybrid by remember { mutableStateOf(false) }
    var show3D by remember { mutableStateOf(false) }
    var embSession by remember { mutableStateOf(0) }
    var pendingOpts by remember { mutableStateOf<ExportOpts?>(null) }
    val mp4Launcher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("video/mp4")) { uri ->
        val o = pendingOpts
        if (uri != null && o != null) vm.exportAnimation(uri, o)
    }
    val zipLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        val o = pendingOpts
        if (uri != null && o != null) vm.exportAnimation(uri, o)
    }
    val seqLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importImageSequence(uris)
    }
    val audioPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) vm.importAudios(uris)
    }
    val frameImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importFrameImage(uri)
    }
    val backgroundImagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importBackgroundImage(uri)
    }
    val gifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/gif")) { uri ->
        val o = pendingOpts
        if (uri != null && o != null) vm.exportAnimation(uri, o)
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) vm.exportPng(uri)
    }

    vm.error?.let { e ->
        AlertDialog(
            onDismissRequest = { vm.error = null }, title = { Text("Problem") }, text = { Text(e) },
            confirmButton = { TextButton(onClick = { vm.error = null; if (!vm.loaded) { vm.release(); onExit() } }) { Text("OK") } }
        )
    }

    if (!vm.loaded) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
        return
    }

    if (show3D) {
        Scene3DScreen(
            projectId = "embedded", session = embSession, onExit = { show3D = false; vm.sceneEdited() },
            embedded = vm.hybridScene, onEmbeddedChanged = { vm.sceneEdited() }
        )
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(vm.projectName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleMedium, color = FxInk, modifier = Modifier.padding(horizontal = 6.dp).comic(FxHotPink).padding(horizontal = 12.dp, vertical = 8.dp)) },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = FxYellow),
                navigationIcon = { IconButton(onClick = { exit() }, modifier = Modifier.padding(start = 8.dp).size(40.dp).comic(Color.White)) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    TextButton(modifier = Modifier.padding(end = 6.dp).comic(Color.White), onClick = { vm.undo() }, enabled = vm.canUndo) { Text("Undo") }
                    TextButton(modifier = Modifier.padding(end = 6.dp).comic(Color.White), onClick = { vm.redo() }, enabled = vm.canRedo) { Text("Redo") }
                    TextButton(onClick = { showCanvasGuides = !showCanvasGuides }) { Text(if (showCanvasGuides) "Guides · On" else "Guides") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(if (vm.saving) "Saving…" else "Save now") }, onClick = { menu = false; vm.save() })
                            DropdownMenuItem(text = { Text("Fit canvas to screen") }, onClick = { menu = false; vm.fitTick++ })
                            DropdownMenuItem(text = { Text("Export PNG") }, onClick = { menu = false; exportLauncher.launch("${vm.projectName}.png") })
                            DropdownMenuItem(text = { Text(if (vm.doc?.backgroundBitmap != null) "Replace background image…" else "Add background image…") }, onClick = { menu = false; backgroundImagePicker.launch(arrayOf("image/*")) })
                            if (vm.doc?.backgroundBitmap != null) DropdownMenuItem(text = { Text("Remove background image") }, onClick = { menu = false; vm.removeBackgroundImage() })
                            if (vm.isHybrid) DropdownMenuItem(text = { Text("3D scene / bake…") }, onClick = { menu = false; vm.stopPlay(); showHybrid = true })
                            if (vm.isAnim) DropdownMenuItem(text = { Text("Import image sequence…") }, onClick = { menu = false; vm.stopPlay(); seqLauncher.launch(arrayOf("image/*")) })
                            if (vm.isAnim) DropdownMenuItem(text = { Text("Export animation (MP4/GIF/PNG, with audio)") }, onClick = { menu = false; vm.stopPlay(); showExport = true })
                        }
                    }
                }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            // The canvas keeps its allocated size. Tool controls are shown as an overlay sheet.
            Box(Modifier.weight(1f).fillMaxWidth().padding(10.dp).comic(Color.White).padding(4.dp).clip(RoundedCornerShape(10.dp))) { PaintCanvas(vm, showCanvasGuides) }
            if (vm.isAnim) AnimTimeline(
                vm,
                onPickAudios = { audioPicker.launch(arrayOf("audio/*")) },
                onPickFrameImage = { frameImagePicker.launch(arrayOf("image/*")) },
                onPickImageSequence = { vm.stopPlay(); seqLauncher.launch(arrayOf("image/*")) },
                onPickBackground = { backgroundImagePicker.launch(arrayOf("image/*")) },
                onRemoveBackground = { vm.removeBackgroundImage() }
            )
            // Compact group navigation is always anchored at the bottom; details open above it.
            val groups = listOf("Draw", "Shapes", "Select", "Fill & Text", "Color", "Layers")
            Row(
                Modifier.fillMaxWidth().padding(start = 10.dp, end = 10.dp, top = 6.dp, bottom = 10.dp).comic(Color.White, 20.dp).padding(horizontal = 8.dp, vertical = 6.dp)
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                groups.forEach { group ->
                    FilterChip(
                        selected = activeToolGroup == group,
                        onClick = { activeToolGroup = group; showToolPanel = true },
                        label = { Text(group, maxLines = 1) }
                    )
                }
            }
        }
    }

    if (showToolPanel) {
        ModalBottomSheet(onDismissRequest = { showToolPanel = false }) {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 520.dp).verticalScroll(rememberScrollState())
                    .padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 56.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(activeToolGroup, style = MaterialTheme.typography.titleLarge)
                when (activeToolGroup) {
                    "Draw" -> {
                        ToolGroupRow(vm, listOf(Tool.PENCIL, Tool.PEN, Tool.BRUSH, Tool.AIRBRUSH, Tool.MARKER, Tool.ERASER))
                        ToolOptions(vm, showSelection = false)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(36.dp).background(Color(vm.color), CircleShape).border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape).clickable { showColor = true })
                            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                LabeledSlider("Size", vm.size, 1f, 200f, { it.toInt().toString() }) { vm.size = it }
                                LabeledSlider("Opacity", vm.opacity, 0.05f, 1f, { "${(it * 100).toInt()}%" }) { vm.opacity = it }
                            }
                        }
                    }
                    "Shapes" -> {
                        ToolGroupRow(vm, listOf(Tool.LINE, Tool.RECT, Tool.ELLIPSE))
                        ToolOptions(vm, showSelection = false)
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(36.dp).background(Color(vm.color), CircleShape).border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape).clickable { showColor = true })
                            Column(Modifier.weight(1f).padding(start = 8.dp)) {
                                LabeledSlider("Size", vm.size, 1f, 200f, { it.toInt().toString() }) { vm.size = it }
                                LabeledSlider("Opacity", vm.opacity, 0.05f, 1f, { "${(it * 100).toInt()}%" }) { vm.opacity = it }
                            }
                        }
                    }
                    "Select" -> {
                        ToolGroupRow(vm, listOf(Tool.SEL_RECT, Tool.SEL_ELLIPSE, Tool.LASSO))
                        ToolOptions(vm, showSelection = true)
                    }
                    "Fill & Text" -> {
                        ToolGroupRow(vm, listOf(Tool.FILL, Tool.PICKER, Tool.TEXT))
                        Text("Tap the canvas to use the selected tool.", style = MaterialTheme.typography.bodySmall)
                    }
                    "Color" -> {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Box(Modifier.size(42.dp).background(Color(vm.color), CircleShape).border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape).clickable { showColor = true })
                            OutlinedButton(onClick = { showColor = true }) { Text("Choose colour") }
                            Text("Opacity ${(vm.opacity * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
                        }
                        LabeledSlider("Opacity", vm.opacity, 0.05f, 1f, { "${(it * 100).toInt()}%" }) { vm.opacity = it }
                    }
                    "Layers" -> {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(onClick = { showToolPanel = false; showLayers = true }) { Text("Layers · ${vm.doc?.layers?.size ?: 0}") }
                            OutlinedButton(onClick = { showToolPanel = false; showBrush = true }) { Text("Brush settings") }
                        }
                    }
                }
            }
        }
    }

    if (showColor) {
        ColorDialog(vm.color, vm.recentColors, { showColor = false }) { vm.commitColor(it); showColor = false }
    }
    if (showBrush) {
        AlertDialog(
            onDismissRequest = { showBrush = false }, title = { Text("Brush settings") },
            text = {
                Column {
                    LabeledSlider("Hardness", vm.hardness, 0f, 1f, { "${(it * 100).toInt()}%" }) { vm.hardness = it }
                    LabeledSlider("Stabilize", vm.stabilization, 0f, 0.92f, { "${(it / 0.92f * 100).toInt()}%" }) { vm.stabilization = it }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Stylus pressure", Modifier.weight(1f))
                        Switch(vm.pressureEnabled, { vm.pressureEnabled = it })
                    }
                    Text("Hardness applies to Brush and Eraser.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { showBrush = false }) { Text("Done") } }
        )
    }
    if (vm.textRequest != null) TextDialog(vm)
    if (showLayers) LayersSheet(vm) { showLayers = false }
    if (showExport) {
        ExportDialog(onDismiss = { showExport = false }) { o ->
            showExport = false
            pendingOpts = o
            val base = vm.projectName.ifBlank { "animation" }
            when (o.format) {
                "gif" -> gifLauncher.launch("$base.gif")
                "zip" -> zipLauncher.launch("$base.zip")
                else -> mp4Launcher.launch("$base.mp4")
            }
        }
    }
    if (vm.exporting) ExportProgressDialog(vm)
    if (vm.baking) BakeProgressDialog(vm)
    if (showHybrid) {
        HybridDialog(vm, onEdit3D = { showHybrid = false; embSession++; show3D = true }) { showHybrid = false }
    }
}

@Composable
private fun ToolGroupRow(vm: EditorViewModel, tools: List<Tool>) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        items(tools) { tool ->
            FilterChip(selected = vm.tool == tool, onClick = { vm.tool = tool }, label = { Text(tool.label) })
        }
    }
}

@Composable
internal fun LabeledSlider(label: String, value: Float, min: Float, max: Float, fmt: (Float) -> String, onChange: (Float) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.height(36.dp)) {
        Text(label, Modifier.width(64.dp), style = MaterialTheme.typography.labelMedium)
        Slider(value, onChange, Modifier.weight(1f), valueRange = min..max)
        Text(fmt(value), Modifier.width(44.dp), textAlign = TextAlign.End, style = MaterialTheme.typography.labelMedium)
    }
}

@Composable
private fun PaintCanvas(vm: EditorViewModel, showGuides: Boolean) {
    val doc = vm.doc ?: return
    var scale by remember { mutableFloatStateOf(1f) }
    var offset by remember { mutableStateOf(Offset.Zero) }
    var viewSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(viewSize, vm.fitTick) {
        if (viewSize.width > 0 && viewSize.height > 0) {
            val s = min(viewSize.width / doc.width.toFloat(), viewSize.height / doc.height.toFloat()) * 0.95f
            scale = s
            offset = Offset((viewSize.width - doc.width * s) / 2f, (viewSize.height - doc.height * s) / 2f)
        }
    }

    fun pressure(c: PointerInputChange): Float =
        if (c.type == PointerType.Stylus) c.pressure.coerceIn(0.05f, 1f) else 1f

    Canvas(
        Modifier.fillMaxSize().clipToBounds()
            .onSizeChanged { viewSize = it }
            .pointerInput(doc) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    val tool = vm.tool
                    fun toDoc(p: Offset) = Offset((p.x - offset.x) / scale, (p.y - offset.y) / scale)
                    val p0 = toDoc(down.position)
                    if (vm.floatingActive) {
                        do {
                            val fe = awaitPointerEvent()
                            val fp = fe.changes.count { it.pressed }
                            if (fp >= 2) {
                                val z = fe.calculateZoom()
                                val rot = fe.calculateRotation()
                                val pan = fe.calculatePan()
                                val cen = toDoc(fe.calculateCentroid())
                                vm.floatGesture(z, rot, pan.x / scale, pan.y / scale, cen.x, cen.y)
                                fe.changes.forEach { it.consume() }
                            } else if (fp == 1) {
                                val fc = fe.changes.first { it.pressed }
                                val dlt = fc.positionChange()
                                vm.floatGesture(1f, 0f, dlt.x / scale, dlt.y / scale, 0f, 0f)
                                fc.consume()
                            }
                        } while (fe.changes.any { it.pressed })
                        return@awaitEachGesture
                    }
                    var multi = false
                    var drawing = false
                    val selTool = tool.isSelect
                    if (selTool) vm.selBegin(p0.x, p0.y)
                    if (tool.paints) {
                        // stylus eraser end or barrel button = temporary eraser
                        val erase = down.type == PointerType.Eraser
                        drawing = vm.beginStroke(p0.x, p0.y, pressure(down), erase)
                    }
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            if (drawing) { vm.cancelStroke(); drawing = false }
                            multi = true
                            val zoom = event.calculateZoom()
                            val pan = event.calculatePan()
                            val cen = event.calculateCentroid()
                            val ns = (scale * zoom).coerceIn(0.05f, 64f)
                            val f = ns / scale
                            offset = (offset - cen) * f + cen + pan
                            scale = ns
                            event.changes.forEach { it.consume() }
                        } else if (!multi && pressed == 1 && drawing) {
                            val c = event.changes.first { it.pressed }
                            val p = toDoc(c.position)
                            vm.strokeTo(p.x, p.y, pressure(c))
                            c.consume()
                        } else if (!multi && pressed == 1 && selTool) {
                            val c = event.changes.first { it.pressed }
                            val p = toDoc(c.position)
                            vm.selMove(p.x, p.y)
                            c.consume()
                        }
                    } while (event.changes.any { it.pressed })
                    if (drawing) vm.endStroke()
                    else if (selTool) { if (multi) vm.deselect() else vm.selEnd() }
                    else if (!multi && !tool.paints) vm.tapTool(p0.x, p0.y)
                }
            }
    ) {
        @Suppress("UNUSED_VARIABLE") val rev = vm.revision
        drawIntoCanvas { c ->
            val nc = c.nativeCanvas
            nc.save()
            nc.translate(offset.x, offset.y)
            nc.scale(scale, scale)
            vm.renderTo(nc, scale)
            if (showGuides) {
                val guidePaint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.argb(190, 48, 210, 205)
                    style = android.graphics.Paint.Style.STROKE
                    strokeWidth = 1.2f / scale.coerceAtLeast(0.1f)
                }
                val w = doc.width.toFloat()
                val h = doc.height.toFloat()
                // Rule-of-thirds plus center crosshair; editor overlay only, never exported.
                nc.drawLine(w / 3f, 0f, w / 3f, h, guidePaint)
                nc.drawLine(w * 2f / 3f, 0f, w * 2f / 3f, h, guidePaint)
                nc.drawLine(0f, h / 3f, w, h / 3f, guidePaint)
                nc.drawLine(0f, h * 2f / 3f, w, h * 2f / 3f, guidePaint)
                guidePaint.color = android.graphics.Color.argb(210, 255, 184, 77)
                guidePaint.strokeWidth = 1.8f / scale.coerceAtLeast(0.1f)
                nc.drawLine(w / 2f, 0f, w / 2f, h, guidePaint)
                nc.drawLine(0f, h / 2f, w, h / 2f, guidePaint)
                guidePaint.color = android.graphics.Color.argb(180, 48, 210, 205)
                nc.drawRect(0f, 0f, w, h, guidePaint)
            }
            nc.restore()
        }
    }
}

@Composable
internal fun ColorDialog(initial: Int, recents: List<Int>, onDismiss: () -> Unit, onConfirm: (Int) -> Unit) {
    val init = remember { FloatArray(3).also { AColor.colorToHSV(initial, it) } }
    var h by remember { mutableFloatStateOf(init[0]) }
    var s by remember { mutableFloatStateOf(init[1]) }
    var v by remember { mutableFloatStateOf(init[2]) }
    var hex by remember { mutableStateOf(PixelOps.toHex(initial)) }
    val current = AColor.HSVToColor(floatArrayOf(h, s, v))

    fun sync(nh: Float = h, ns: Float = s, nv: Float = v) {
        h = nh; s = ns; v = nv
        hex = PixelOps.toHex(AColor.HSVToColor(floatArrayOf(nh, ns, nv)))
    }

    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Color") },
        text = {
            Column {
                Box(Modifier.fillMaxWidth().height(44.dp).background(Color(current), RoundedCornerShape(8.dp)))
                LabeledSlider("Hue", h, 0f, 360f, { it.toInt().toString() }) { sync(nh = it) }
                LabeledSlider("Sat", s, 0f, 1f, { "${(it * 100).toInt()}%" }) { sync(ns = it) }
                LabeledSlider("Value", v, 0f, 1f, { "${(it * 100).toInt()}%" }) { sync(nv = it) }
                OutlinedTextField(
                    hex, { t ->
                        hex = t.take(7)
                        PixelOps.parseHex(t)?.let { c ->
                            val tmp = FloatArray(3); AColor.colorToHSV(c, tmp)
                            h = tmp[0]; s = tmp[1]; v = tmp[2]
                        }
                    }, label = { Text("HEX") }, singleLine = true
                )
                if (recents.isNotEmpty()) {
                    Text("Recent", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 8.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        recents.forEach { c ->
                            Box(Modifier.size(32.dp).background(Color(c), CircleShape).border(1.dp, Color.Gray, CircleShape).clickable {
                                val tmp = FloatArray(3); AColor.colorToHSV(c, tmp)
                                h = tmp[0]; s = tmp[1]; v = tmp[2]; hex = PixelOps.toHex(c)
                            })
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(current) }) { Text("Use") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun LayersSheet(vm: EditorViewModel, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        val tick = vm.layersTick
        val d = vm.doc
        val layers = remember(tick) { d?.layers?.toList() ?: emptyList() }
        var renameIdx by remember { mutableStateOf(-1) }
        var renameText by remember { mutableStateOf("") }
        var deleteIdx by remember { mutableStateOf(-1) }

        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 56.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Layers (${layers.size}/${vm.maxLayers})", style = MaterialTheme.typography.titleMedium)
                Button(onClick = { vm.addLayer() }) { Text("+ Layer") }
            }
            LazyColumn(Modifier.heightIn(max = 440.dp)) {
                val indexed = layers.mapIndexed { i, l -> i to l }.asReversed()
                items(indexed, key = { it.second.id }) { (i, l) ->
                    LayerRow(l, i, vm.activeLayerIndex == i, vm,
                        onRename = { renameIdx = i; renameText = l.name },
                        onDelete = { deleteIdx = i })
                }
            }
        }
        if (renameIdx >= 0) {
            AlertDialog(
                onDismissRequest = { renameIdx = -1 }, title = { Text("Rename layer") },
                text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true) },
                confirmButton = { TextButton(onClick = { vm.renameLayer(renameIdx, renameText); renameIdx = -1 }) { Text("OK") } },
                dismissButton = { TextButton(onClick = { renameIdx = -1 }) { Text("Cancel") } }
            )
        }
        if (deleteIdx >= 0) {
            AlertDialog(
                onDismissRequest = { deleteIdx = -1 }, title = { Text("Delete layer?") },
                text = { Text("This layer and its drawing will be removed. This cannot be undone.") },
                confirmButton = { TextButton(onClick = { vm.deleteLayer(deleteIdx); deleteIdx = -1 }) { Text("Delete") } },
                dismissButton = { TextButton(onClick = { deleteIdx = -1 }) { Text("Cancel") } }
            )
        }
    }
}

@Composable
private fun LayerRow(l: PaintLayer, i: Int, selected: Boolean, vm: EditorViewModel, onRename: () -> Unit, onDelete: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().padding(vertical = 3.dp)
            .background(if (selected) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent, RoundedCornerShape(10.dp))
            .padding(6.dp)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(l.visible, { vm.toggleVisible(i) })
            Text(
                (if (l.locked) "🔒 " else "") + l.name + (if (l.mask != null) " ▣" else "") + (if (l.clip) " ↳" else ""), Modifier.weight(1f).clickable { vm.setActive(i) },
                maxLines = 1, overflow = TextOverflow.Ellipsis
            )
            Text("${(l.opacity * 100).toInt()}%", style = MaterialTheme.typography.labelMedium)
        }
        if (selected) {
            Slider(l.opacity, { vm.setLayerOpacity(i, it) })
            var blendMenu by remember { mutableStateOf(false) }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                Box {
                    TextButton(onClick = { blendMenu = true }) { Text("Blend: ${l.blend.label}") }
                    DropdownMenu(expanded = blendMenu, onDismissRequest = { blendMenu = false }) {
                        BlendMode.values().forEach { b ->
                            DropdownMenuItem(text = { Text(b.label) }, onClick = { blendMenu = false; vm.setBlend(i, b) })
                        }
                    }
                }
                TextButton(onClick = { vm.toggleClip(i) }) { Text(if (l.clip) "Unclip" else "Clip to below") }
                TextButton(onClick = { vm.toggleAlphaLock(i) }) { Text(if (l.alphaLock) "Alpha lock: on" else "Alpha lock") }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                if (l.mask == null) {
                    TextButton(onClick = { vm.addMask(i) }) { Text("Add mask") }
                } else {
                    TextButton(onClick = { vm.toggleMaskEdit() }) { Text(if (vm.maskEdit && selected) "Edit layer" else "Edit mask") }
                    TextButton(onClick = { vm.invertMask(i) }) { Text("Invert mask") }
                    TextButton(onClick = { vm.applyMask(i) }) { Text("Apply mask") }
                    TextButton(onClick = { vm.deleteMask(i) }) { Text("Delete mask") }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState())) {
                TextButton(onClick = { vm.moveLayer(i, 1) }) { Text("Up") }
                TextButton(onClick = { vm.moveLayer(i, -1) }) { Text("Down") }
                TextButton(onClick = { vm.duplicateLayer(i) }) { Text("Duplicate") }
                TextButton(onClick = { vm.mergeDown(i) }) { Text("Merge down") }
                TextButton(onClick = { vm.toggleLock(i) }) { Text(if (l.locked) "Unlock" else "Lock") }
                TextButton(onClick = onRename) { Text("Rename") }
                TextButton(onClick = onDelete) { Text("Delete") }
            }
        }
    }
}
