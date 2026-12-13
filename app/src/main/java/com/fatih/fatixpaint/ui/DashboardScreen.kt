package com.fatih.fatixpaint.ui

import android.graphics.BitmapFactory
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.platform.LocalContext
import com.fatih.fatixpaint.core.DeviceProfile
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import com.fatih.fatixpaint.R
import com.fatih.fatixpaint.data.ProjectEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private class SizePreset(val label: String, val w: Int, val h: Int)

private val presets = listOf(
    SizePreset("Square 1080", 1080, 1080),
    SizePreset("Portrait 1080×1350", 1080, 1350),
    SizePreset("Story 1080×1920", 1080, 1920),
    SizePreset("Landscape 1920×1080", 1920, 1080),
    SizePreset("Large 2048×2048", 2048, 2048)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(onOpen: (String) -> Unit, vm: DashboardViewModel = viewModel()) {
    val projects by vm.projects.collectAsState()
    val dark by vm.settings.darkMode.collectAsState(initial = true)
    var showNew by remember { mutableStateOf(false) }
    var showNewAnim by remember { mutableStateOf(false) }
    var showNew3D by remember { mutableStateOf(false) }
    var showNewHybrid by remember { mutableStateOf(false) }
    var new3DName by remember { mutableStateOf("3D Scene") }
    var showSettings by remember { mutableStateOf(false) }
    var showHelp by remember { mutableStateOf(false) }
    val autosave by vm.autosaveMs.collectAsState(initial = 2500L)
    val used by produceState(0L, showSettings) { value = vm.storageUsed() }
    val ctx = LocalContext.current
    var renameTarget by remember { mutableStateOf<ProjectEntity?>(null) }
    var deleteTarget by remember { mutableStateOf<ProjectEntity?>(null) }
    var exportTarget by remember { mutableStateOf<ProjectEntity?>(null) }
    val snackbar = remember { SnackbarHostState() }

    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.import(uri)
    }
    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        val t = exportTarget
        if (uri != null && t != null) vm.export(t, uri)
    }

    val backupLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.backup(uri)
    }
    val restoreLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restore(uri)
    }
    val crashLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        if (uri != null) vm.saveCrash(uri)
    }

    LaunchedEffect(vm.message) {
        vm.message?.let { snackbar.showSnackbar(it); vm.message = null }
    }

    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, containerColor = MaterialTheme.colorScheme.background) { pad ->
        LazyVerticalGrid(
            columns = GridCells.Adaptive(170.dp),
            modifier = Modifier.fillMaxSize().padding(pad),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Image(
                        painterResource(R.drawable.fatix_logo), "Fati-X Paint logo",
                        Modifier.size(56.dp).clip(RoundedCornerShape(14.dp))
                    )
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text("Fati-X Paint", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.onBackground)
                        Text("by Fatih", style = MaterialTheme.typography.bodySmall, color = FxCyan)
                    }
                    IconButton(onClick = { showHelp = true }) { Icon(Icons.Default.Info, "Help") }
                    IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "Settings") }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(onClick = { showNew = true }, Modifier.fillMaxWidth()) { Text("New Drawing") }
                    OutlinedButton(onClick = { importLauncher.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth()) { Text("Import .fatixpaint project") }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Card(
                            Modifier.weight(1f).clickable { showNewAnim = true },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.3f))
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text("New 2D Animation", style = MaterialTheme.typography.labelLarge)
                                Text("Frame by frame", style = MaterialTheme.typography.labelSmall, color = FxCyan)
                            }
                        }
                        Card(
                            Modifier.weight(1f).clickable { showNew3D = true },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondary.copy(alpha = 0.3f))
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text("New 3D Project", style = MaterialTheme.typography.labelLarge)
                                Text("Model & light", style = MaterialTheme.typography.labelSmall, color = FxCyan)
                            }
                        }
                        Card(
                            Modifier.weight(1f).clickable { showNewHybrid = true },
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiary.copy(alpha = 0.3f))
                        ) {
                            Column(Modifier.padding(10.dp)) {
                                Text("New Hybrid 2D+3D", style = MaterialTheme.typography.labelLarge)
                                Text("Draw over 3D", style = MaterialTheme.typography.labelSmall, color = FxCyan)
                            }
                        }
                        listOf<Pair<String, String>>().forEach { (n, p) ->
                            Card(
                                Modifier.weight(1f),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f))
                            ) {
                                Column(Modifier.padding(10.dp)) {
                                    Text(n, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f))
                                    Text("Coming in $p", style = MaterialTheme.typography.labelSmall, color = FxBlue)
                                }
                            }
                        }
                    }
                }
            }
            item(span = { GridItemSpan(maxLineSpan) }) {
                Text("Recent Projects", style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.onBackground)
            }
            if (projects.isEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Text("No projects yet. Tap “New Drawing” to start.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            items(projects, key = { it.id }) { p ->
                ProjectCard(
                    p, vm,
                    onOpen = { onOpen(p.id) },
                    onRename = { renameTarget = p },
                    onDuplicate = { vm.duplicate(p) },
                    onExport = { exportTarget = p; exportLauncher.launch("${p.name}.fatixpaint") },
                    onDelete = { deleteTarget = p }
                )
            }
        }
    }

    if (showNew) {
        NewProjectDialog(onDismiss = { showNew = false }) { name, w, h, transparent, _ ->
            showNew = false
            vm.create(name, w, h, transparent, "Drawing", 12, onOpen)
        }
    }
    if (showNew3D) {
        AlertDialog(
            onDismissRequest = { showNew3D = false }, title = { Text("New 3D Project") },
            text = { OutlinedTextField(new3DName, { new3DName = it }, label = { Text("Name") }, singleLine = true) },
            confirmButton = { TextButton(onClick = { showNew3D = false; vm.create3D(new3DName.trim().ifBlank { "3D Scene" }, onOpen) }) { Text("Create") } },
            dismissButton = { TextButton(onClick = { showNew3D = false }) { Text("Cancel") } }
        )
    }
    if (showNewHybrid) {
        NewProjectDialog(isAnim = true, title = "New Hybrid 2D + 3D", onDismiss = { showNewHybrid = false }) { name, w, h, transparent, fps ->
            showNewHybrid = false
            vm.create(name, w, h, transparent, "Hybrid", fps, onOpen)
        }
    }
    if (showNewAnim) {
        NewProjectDialog(isAnim = true, onDismiss = { showNewAnim = false }) { name, w, h, transparent, fps ->
            showNewAnim = false
            vm.create(name, w, h, transparent, "Animation", fps, onOpen)
        }
    }
    renameTarget?.let { t ->
        var text by remember(t.id) { mutableStateOf(t.name) }
        AlertDialog(
            onDismissRequest = { renameTarget = null }, title = { Text("Rename project") },
            text = { OutlinedTextField(text, { text = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { vm.rename(t, text.trim().ifBlank { t.name }); renameTarget = null }) { Text("Rename") } },
            dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
        )
    }
    deleteTarget?.let { t ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null }, title = { Text("Delete project?") },
            text = { Text("“${t.name}” will be permanently deleted from this device. Export it first if you want a backup.") },
            confirmButton = { TextButton(onClick = { vm.delete(t); deleteTarget = null }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleteTarget = null }) { Text("Cancel") } }
        )
    }
    if (showSettings) {
        val tier = DeviceProfile.detect(ctx)
        AlertDialog(
            onDismissRequest = { showSettings = false }, title = { Text("Settings") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Dark mode", Modifier.weight(1f))
                        Switch(dark, { vm.setDark(it) })
                    }
                    Text("Autosave after last edit", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(2000L to "2 s", 5000L to "5 s", 15000L to "15 s", 0L to "Off").forEach { (ms, label) ->
                            FilterChip(autosave == ms, { vm.setAutosave(ms) }, label = { Text(label) })
                        }
                    }
                    Text("Projects are always saved when you leave the editor or the app goes to the background.", style = MaterialTheme.typography.bodySmall)
                    Text("Device: ${tier.label} (${DeviceProfile.memoryClass(ctx)} MB app memory). Max canvas: ${DeviceProfile.maxDrawingPixels(tier) / 1000} k px drawing, ${DeviceProfile.maxAnimPixels(tier) / 1000} k px animation.", style = MaterialTheme.typography.bodySmall)
                    Text("Storage used by projects: ${"%.1f".format(used / 1048576.0)} MB", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { showSettings = false; backupLauncher.launch("FatiXPaint-backup.zip") }, Modifier.fillMaxWidth()) { Text("Backup all projects…") }
                    OutlinedButton(onClick = { showSettings = false; restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream")) }, Modifier.fillMaxWidth()) { Text("Restore from backup…") }
                    Text("Fati-X Paint 1.1.0 by Fatih.", style = MaterialTheme.typography.bodySmall)
                }
            },
            confirmButton = { TextButton(onClick = { showSettings = false }) { Text("Close") } }
        )
    }
    if (showHelp) {
        AlertDialog(
            onDismissRequest = { showHelp = false }, title = { Text("Help & tips") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(
                        "Drawing" to "One finger draws, two fingers pan and zoom. A stylus uses pressure; its eraser end or barrel button erases. Layers: tap a layer to select it, use the slider for opacity.",
                        "2D animation" to "Add frames in the timeline, draw, and turn on onion skin (red = previous, green = next). Hold keeps a frame on screen longer. Export MP4, GIF or a PNG sequence from the ⋮ menu.",
                        "3D" to "One finger orbits, two fingers pan and zoom. Tap an object to select it, then use Move/Rotate/Scale. Material, light and camera are in the Object and Scene panels.",
                        "Rig & Animate" to "Add the humanoid (Bones panel) or build bones yourself, bind objects to bones in Setup, then switch to Animate and key poses on the timeline. Drag with IK to pose limbs.",
                        "Hybrid" to "Create a Hybrid project, edit its 3D scene from the ⋮ menu, then Bake 3D → frames. Draw on tracks above the “3D render” track.",
                        "Safety" to "Everything autosaves. Use Settings → Backup to keep a copy of all projects, and Export on a project card to share one file."
                    ).forEach { (t, d) ->
                        Text(t, style = MaterialTheme.typography.titleSmall)
                        Text(d, style = MaterialTheme.typography.bodySmall)
                    }
                }
            },
            confirmButton = { TextButton(onClick = { showHelp = false }) { Text("Close") } }
        )
    }
    vm.crashReport?.let { _ ->
        AlertDialog(
            onDismissRequest = { vm.dismissCrash() }, title = { Text("The app closed unexpectedly") },
            text = { Text("Fati-X Paint stopped last time. Your projects are autosaved. You can save a crash report to send to the developer.") },
            confirmButton = { TextButton(onClick = { crashLauncher.launch("FatiXPaint-crash.txt") }) { Text("Save report…") } },
            dismissButton = { TextButton(onClick = { vm.dismissCrash() }) { Text("Dismiss") } }
        )
    }
}

@Composable
private fun ProjectCard(
    p: ProjectEntity, vm: DashboardViewModel,
    onOpen: () -> Unit, onRename: () -> Unit, onDuplicate: () -> Unit, onExport: () -> Unit, onDelete: () -> Unit
) {
    var menu by remember { mutableStateOf(false) }
    val thumb by produceState<ImageBitmap?>(null, p.id, p.modifiedAt) {
        value = withContext(Dispatchers.IO) {
            val f = vm.thumbFile(p.id)
            if (f.exists()) BitmapFactory.decodeFile(f.path)?.asImageBitmap() else null
        }
    }
    val fmt = remember { SimpleDateFormat("d MMM yyyy, HH:mm", Locale.getDefault()) }
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onOpen),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1.3f).background(Color(0xFF2A2640)), contentAlignment = Alignment.Center) {
            thumb?.let { Image(it, p.name, Modifier.fillMaxSize(), contentScale = ContentScale.Fit) }
            if (thumb == null && p.type == "3D") Text("3D", style = MaterialTheme.typography.headlineMedium, color = FxCyan)
        }
        Row(Modifier.padding(start = 12.dp, top = 6.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.name, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall)
                Text(if (p.type == "3D") "3D scene" else "${p.type} · ${p.width}×${p.height}", style = MaterialTheme.typography.bodySmall)
                Text(fmt.format(Date(p.modifiedAt)), style = MaterialTheme.typography.bodySmall)
                Text(p.status, style = MaterialTheme.typography.labelSmall, color = FxCyan)
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Default.MoreVert, "Project menu") }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text("Rename") }, onClick = { menu = false; onRename() })
                    DropdownMenuItem(text = { Text("Duplicate") }, onClick = { menu = false; onDuplicate() })
                    DropdownMenuItem(text = { Text("Export .fatixpaint") }, onClick = { menu = false; onExport() })
                    DropdownMenuItem(text = { Text("Delete") }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

private val animPresets = listOf(
    SizePreset("Landscape 960×540", 960, 540),
    SizePreset("HD 1280×720", 1280, 720),
    SizePreset("Portrait 540×960", 540, 960),
    SizePreset("Square 720×720", 720, 720)
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewProjectDialog(isAnim: Boolean = false, title: String? = null, onDismiss: () -> Unit, onCreate: (String, Int, Int, Boolean, Int) -> Unit) {
    val tier = DeviceProfile.detect(LocalContext.current)
    val maxPixels = if (isAnim) DeviceProfile.maxAnimPixels(tier) else DeviceProfile.maxDrawingPixels(tier)
    val ps = (if (isAnim) animPresets else presets).filter { it.w.toLong() * it.h <= maxPixels }
    var name by remember { mutableStateOf(if (isAnim) "Animation" else "Untitled") }
    var sel by remember { mutableStateOf(0) } // index into ps; ps.size = custom
    var cw by remember { mutableStateOf("960") }
    var ch by remember { mutableStateOf("540") }
    var transparent by remember { mutableStateOf(false) }
    var fps by remember { mutableStateOf(12) }
    val custom = sel == ps.size
    val w = if (custom) cw.toIntOrNull() ?: 0 else ps[sel].w
    val h = if (custom) ch.toIntOrNull() ?: 0 else ps[sel].h
    val valid = w in 64..4096 && h in 64..4096 && w.toLong() * h <= maxPixels

    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title ?: if (isAnim) "New 2D Animation" else "New Drawing") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Name") }, singleLine = true)
                Text("Canvas size (device limit ${maxPixels / 1000} k pixels)", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ps.forEachIndexed { i, p -> FilterChip(sel == i, { sel = i }, label = { Text(p.label) }) }
                    FilterChip(custom, { sel = ps.size }, label = { Text("Custom") })
                }
                if (custom) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(cw, { cw = it.filter(Char::isDigit).take(4) }, Modifier.width(110.dp), label = { Text("Width") }, singleLine = true)
                        OutlinedTextField(ch, { ch = it.filter(Char::isDigit).take(4) }, Modifier.width(110.dp), label = { Text("Height") }, singleLine = true)
                    }
                    if (!valid) Text("Use 64–4096 px per side, max $maxPixels pixels in total.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (isAnim) {
                    Text("Frame rate", style = MaterialTheme.typography.labelLarge)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        com.fatih.fatixpaint.core.FPS_PRESETS.forEach { f -> FilterChip(fps == f, { fps = f }, label = { Text("$f FPS") }) }
                    }
                }
                Text("Background", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(!transparent, { transparent = false }, label = { Text("White") })
                    FilterChip(transparent, { transparent = true }, label = { Text("Transparent") })
                }
            }
        },
        confirmButton = { TextButton(enabled = valid, onClick = { onCreate(name.trim().ifBlank { "Untitled" }, w, h, transparent, fps) }) { Text("Create") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
