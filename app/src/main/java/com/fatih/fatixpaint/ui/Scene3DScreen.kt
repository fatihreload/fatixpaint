package com.fatih.fatixpaint.ui

import android.opengl.GLSurfaceView
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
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
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fatih.fatixpaint.core.MeshKind
import com.fatih.fatixpaint.core.Scene3D
import com.fatih.fatixpaint.core.SceneObject

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun Scene3DScreen(projectId: String, session: Int, onExit: () -> Unit, embedded: Scene3D? = null, onEmbeddedChanged: (() -> Unit)? = null) {
    val vm: Scene3DViewModel = viewModel(key = "scene-$projectId-$session")
    LaunchedEffect(projectId) {
        if (embedded != null) vm.attachEmbedded(embedded, "3D scene", onEmbeddedChanged ?: {}) else vm.load(projectId)
    }

    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_STOP) vm.saveIfDirty() }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val exit = { vm.saveIfDirty { vm.release(); onExit() } }
    BackHandler { exit() }

    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(vm.message) { vm.message?.let { snackbar.showSnackbar(it); vm.message = null } }

    var addMenu by remember { mutableStateOf(false) }
    val objPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importObj(uri)
    }
    var menu by remember { mutableStateOf(false) }
    var showObjects by remember { mutableStateOf(false) }
    var showInspector by remember { mutableStateOf(false) }
    var showScene by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }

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

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text(vm.projectName, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = { IconButton(onClick = { exit() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    Box {
                        TextButton(onClick = { addMenu = true }) { Text("+ Add") }
                        DropdownMenu(expanded = addMenu, onDismissRequest = { addMenu = false }) {
                            MeshKind.values().forEach { k ->
                                DropdownMenuItem(text = { Text(k.label) }, onClick = { addMenu = false; vm.addObject(k) })
                            }
                            DropdownMenuItem(text = { Text("Import OBJ…") }, onClick = { addMenu = false; objPicker.launch(arrayOf("*/*")) })
                        }
                    }
                    TextButton(onClick = { confirmDelete = true }, enabled = vm.selectedId != null) { Text("Delete") }
                    Box {
                        IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "More") }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text(if (vm.saving) "Saving…" else "Save now") }, onClick = { menu = false; vm.save() })
                            DropdownMenuItem(text = { Text("Duplicate object") }, onClick = { menu = false; vm.duplicateSelected() })
                            DropdownMenuItem(text = { Text("Reset camera") }, onClick = { menu = false; vm.resetCamera() })
                        }
                    }
                }
            )
        }
    ) { pad ->
        Column(Modifier.padding(pad).fillMaxSize()) {
            Box(Modifier.weight(1f).fillMaxWidth()) { GlViewport(vm) }
            Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).padding(8.dp)) {
                if (vm.workspace != Workspace.MESH) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(selected = vm.workspace == Workspace.MODEL, onClick = { vm.changeWorkspace(Workspace.MODEL) }, label = { Text("Model") })
                    FilterChip(selected = vm.workspace == Workspace.RIG, onClick = { vm.changeWorkspace(Workspace.RIG) }, label = { Text("Rig & Animate") })
                }
                if (vm.workspace == Workspace.RIG) {
                    RigPanel(vm)
                } else if (vm.workspace == Workspace.MESH) {
                    MeshPanel(vm)
                } else {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    items(TransformMode.values().filter { it != TransformMode.IK }) { m ->
                        FilterChip(selected = vm.mode == m, onClick = { vm.mode = m }, label = { Text(m.label) })
                    }
                    items(listOf("Persp", "Front", "Right", "Top")) { v ->
                        FilterChip(selected = false, onClick = { vm.viewPreset(v) }, label = { Text(v) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 4.dp)) {
                    OutlinedButton(onClick = { showObjects = true }) { Text("Objects (${vm.scene?.objects?.size ?: 0})") }
                    OutlinedButton(onClick = { showInspector = true }, enabled = vm.selectedId != null) { Text("Object") }
                    OutlinedButton(onClick = { vm.enterMesh() }, enabled = vm.selectedId != null) { Text("Edit mesh") }
                    OutlinedButton(onClick = { showScene = true }) { Text("Scene") }
                }
                }
            }
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false }, title = { Text("Delete object?") },
            text = { Text("“${vm.selected()?.name ?: ""}” will be removed from the scene.") },
            confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteSelected() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
        )
    }
    if (showObjects) ObjectsSheet(vm) { showObjects = false }
    if (showInspector) InspectorSheet(vm) { showInspector = false }
    if (showScene) SceneSheet(vm) { showScene = false }
}

@Composable
private fun GlViewport(vm: Scene3DViewModel) {
    val scene = vm.scene ?: return
    val renderer = remember(scene) { SceneRenderer(scene) }
    var glView by remember { mutableStateOf<GLSurfaceView?>(null) }
    var size by remember { mutableStateOf(IntSize.Zero) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner, glView) {
        val obs = LifecycleEventObserver { _, e ->
            if (e == Lifecycle.Event.ON_RESUME) glView?.onResume()
            if (e == Lifecycle.Event.ON_PAUSE) glView?.onPause()
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }

    Box(Modifier.fillMaxSize().onSizeChanged { size = it }) {
        AndroidView(
            factory = { ctx ->
                GLSurfaceView(ctx).apply {
                    setEGLContextClientVersion(2)
                    setEGLConfigChooser(8, 8, 8, 8, 16, 8)
                    setRenderer(renderer)
                    renderMode = GLSurfaceView.RENDERMODE_WHEN_DIRTY
                    glView = this
                }
            },
            update = { v ->
                renderer.selectedId = vm.selectedId
                renderer.selectedBoneId = vm.selectedBoneId
                renderer.editView = vm.editView
                if (vm.revision >= 0) v.requestRender()
            },
            modifier = Modifier.fillMaxSize()
        )
        Box(
            Modifier.fillMaxSize().pointerInput(scene) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false)
                    var multi = false
                    var moved = 0f
                    val rigWs = vm.workspace == Workspace.RIG
                    val meshWs = vm.workspace == Workspace.MESH
                    val canTransform = if (rigWs) (vm.mode == TransformMode.ROTATE || vm.mode == TransformMode.IK) && vm.selectedBoneId != null
                        else if (meshWs) vm.mode == TransformMode.MOVE && vm.hasMeshSelection()
                        else vm.mode != TransformMode.ORBIT && vm.selectedId != null
                    do {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            multi = true
                            val z = event.calculateZoom()
                            val p = event.calculatePan()
                            if (z != 1f) vm.zoom(z)
                            vm.panCamera(p.x, p.y, size.height.toFloat().coerceAtLeast(1f))
                            event.changes.forEach { it.consume() }
                        } else if (!multi && pressed == 1) {
                            val c = event.changes.first { it.pressed }
                            val d = c.positionChange()
                            moved += kotlin.math.abs(d.x) + kotlin.math.abs(d.y)
                            if (moved > 12f) {
                                if (canTransform) vm.dragTransform(d.x, d.y, size.height.toFloat().coerceAtLeast(1f))
                                else vm.orbit(d.x, d.y)
                            }
                            c.consume()
                        }
                    } while (event.changes.any { it.pressed })
                    vm.endDrag()
                    if (!multi && moved <= 12f) {
                        if (meshWs) vm.pickMesh(down.position.x, down.position.y, size.width.toFloat().coerceAtLeast(1f), size.height.toFloat().coerceAtLeast(1f))
                        else if (rigWs) vm.pickBone(down.position.x, down.position.y, size.width.toFloat().coerceAtLeast(1f), size.height.toFloat().coerceAtLeast(1f)) else vm.pick(down.position.x, down.position.y, size.width.toFloat().coerceAtLeast(1f), size.height.toFloat().coerceAtLeast(1f))
                    }
                }
            }
        )
        val sel = vm.selected()
        Text(
            (if (vm.workspace == Workspace.RIG) "Bone: " + (vm.selectedBone()?.name ?: "none") else if (vm.workspace == Workspace.MESH) "Mesh: " + (sel?.name ?: "") else (sel?.name ?: "No selection")) + "  ·  " + vm.mode.label,
            Modifier.padding(8.dp).background(Color(0x99000000)).padding(horizontal = 6.dp, vertical = 2.dp),
            color = Color.White, style = MaterialTheme.typography.labelMedium
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ObjectsSheet(vm: Scene3DViewModel, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        @Suppress("UNUSED_VARIABLE") val tick = vm.revision
        val objs = vm.scene?.objects?.toList() ?: emptyList()
        var renameTarget by remember { mutableStateOf<SceneObject?>(null) }
        var renameText by remember { mutableStateOf("") }
        Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
            Text("Objects", style = MaterialTheme.typography.titleMedium)
            LazyColumn(Modifier.heightIn(max = 400.dp)) {
                items(objs, key = { it.id }) { o ->
                    val sel = o.id == vm.selectedId
                    Row(
                        Modifier.fillMaxWidth()
                            .background(if (sel) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                            .clickable { vm.selectedId = o.id; vm.changed() },
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Checkbox(o.visible, { vm.toggleVisible(o) })
                        Text("${o.name}  (${o.kind.label})", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = { renameTarget = o; renameText = o.name }) { Text("Rename") }
                    }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { vm.duplicateSelected() }, enabled = vm.selectedId != null) { Text("Duplicate") }
            }
        }
        renameTarget?.let { t ->
            AlertDialog(
                onDismissRequest = { renameTarget = null }, title = { Text("Rename object") },
                text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true) },
                confirmButton = { TextButton(onClick = { vm.rename(t, renameText); renameTarget = null }) { Text("OK") } },
                dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun InspectorSheet(vm: Scene3DViewModel, onDismiss: () -> Unit) {
    val texPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importTexture(uri)
    }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        @Suppress("UNUSED_VARIABLE") val tick = vm.revision
        val o = vm.selected()
        var showColor by remember { mutableStateOf(false) }
        val recents = remember { mutableListOf<Int>() }
        if (o == null) {
            Text("Select an object first.", Modifier.padding(16.dp))
        } else {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                Text(o.name, style = MaterialTheme.typography.titleMedium)
                Text("Position", style = MaterialTheme.typography.labelLarge)
                listOf("X", "Y", "Z").forEachIndexed { i, a ->
                    LabeledSlider(a, o.pos[i], -10f, 10f, { "%.2f".format(it) }) { o.pos[i] = it; vm.changed() }
                }
                Text("Rotation (deg)", style = MaterialTheme.typography.labelLarge)
                listOf("X", "Y", "Z").forEachIndexed { i, a ->
                    LabeledSlider(a, o.rot[i], -180f, 180f, { it.toInt().toString() }) { o.rot[i] = it; vm.changed() }
                }
                Text("Scale", style = MaterialTheme.typography.labelLarge)
                listOf("X", "Y", "Z").forEachIndexed { i, a ->
                    LabeledSlider(a, o.scale[i], 0.05f, 10f, { "%.2f".format(it) }) { o.scale[i] = it; vm.changed() }
                }
                Text("Material", style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(top = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).background(Color(o.material.color), CircleShape).border(2.dp, MaterialTheme.colorScheme.onSurface, CircleShape).clickable { showColor = true })
                    Text("  Base color", Modifier.padding(start = 8.dp))
                }
                LabeledSlider("Rough", o.material.roughness, 0f, 1f, { "${(it * 100).toInt()}%" }) { o.material.roughness = it; vm.changed() }
                LabeledSlider("Metal", o.material.metallic, 0f, 1f, { "${(it * 100).toInt()}%" }) { o.material.metallic = it; vm.changed() }
                LabeledSlider("Emit", o.material.emission, 0f, 1f, { "${(it * 100).toInt()}%" }) { o.material.emission = it; vm.changed() }
                LabeledSlider("Opacity", o.material.alpha, 0.05f, 1f, { "${(it * 100).toInt()}%" }) { o.material.alpha = it; vm.changed() }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { texPicker.launch(arrayOf("image/*")) }) { Text(if (o.material.texture == null) "Add texture…" else "Replace texture…") }
                    if (o.material.texture != null) OutlinedButton(onClick = { vm.removeTexture() }) { Text("Remove texture") }
                }
            }
            if (showColor) {
                ColorDialog(o.material.color, recents, { showColor = false }) { c ->
                    o.material.color = c
                    showColor = false
                    vm.changed()
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SceneSheet(vm: Scene3DViewModel, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        @Suppress("UNUSED_VARIABLE") val tick = vm.revision
        val s = vm.scene
        if (s != null) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                Text("Light", style = MaterialTheme.typography.titleMedium)
                LabeledSlider("Yaw", s.light.yaw, -180f, 180f, { it.toInt().toString() }) { s.light.yaw = it; vm.changed() }
                LabeledSlider("Height", s.light.pitch, -10f, 90f, { it.toInt().toString() }) { s.light.pitch = it; vm.changed() }
                LabeledSlider("Power", s.light.intensity, 0f, 2f, { "%.2f".format(it) }) { s.light.intensity = it; vm.changed() }
                LabeledSlider("Ambient", s.light.ambient, 0f, 1f, { "%.2f".format(it) }) { s.light.ambient = it; vm.changed() }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Ground shadows", Modifier.weight(1f))
                    Switch(s.shadows, { s.shadows = it; vm.changed() })
                }
                if (s.shadows) LabeledSlider("Shadow", s.shadowStrength, 0.05f, 0.9f, { "${(it * 100).toInt()}%" }) { s.shadowStrength = it; vm.changed() }
                Text("Viewport", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Orthographic camera", Modifier.weight(1f))
                    Switch(s.camera.ortho, { s.camera.ortho = it; vm.changed() })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show grid", Modifier.weight(1f))
                    Switch(s.grid, { s.grid = it; vm.changed() })
                }
            }
        }
    }
}
