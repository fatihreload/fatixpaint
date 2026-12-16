package com.fatih.fatixpaint.ui

import androidx.compose.foundation.background
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.runtime.produceState
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.fatih.fatixpaint.core.ExportOpts
import com.fatih.fatixpaint.core.FPS_PRESETS
import com.fatih.fatixpaint.core.Sfx
import com.fatih.fatixpaint.data.Mp4Support

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AnimTimeline(vm: EditorViewModel, onPickAudios: () -> Unit, onPickFrameImage: () -> Unit, onPickImageSequence: () -> Unit, onPickBackground: () -> Unit, onRemoveBackground: () -> Unit) {
    @Suppress("UNUSED_VARIABLE") val tick = vm.framesTick
    @Suppress("UNUSED_VARIABLE") val revision = vm.revision
    val hasBackgroundImage = vm.doc?.backgroundBitmap != null
    val frames = vm.animFrames
    var showOnion by remember { mutableStateOf(false) }
    var fpsMenu by remember { mutableStateOf(false) }
    var cellW by remember { mutableIntStateOf(68) }
    var showAudioTracks by remember { mutableStateOf(false) }
    var expandedAudioId by remember { mutableStateOf<String?>(null) }
    val listState = rememberLazyListState()
    LaunchedEffect(vm.currentFrame) {
        if (vm.currentFrame in frames.indices) listState.animateScrollToItem(vm.currentFrame)
    }
    val epoch = vm.thumbEpoch
    Column(
        Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(20.dp))
            .padding(horizontal = 10.dp, vertical = 8.dp)
    ) {
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { vm.togglePlay() }, shape = RoundedCornerShape(16.dp)) { Text(if (vm.playing) "Ⅱ Pause" else "▶ Play") }
            FilterChip(selected = vm.loop, onClick = { vm.loop = !vm.loop }, label = { Text("Loop") })
            Box {
                OutlinedButton(onClick = { fpsMenu = true }, shape = RoundedCornerShape(16.dp)) { Text("${vm.fps} FPS") }
                DropdownMenu(expanded = fpsMenu, onDismissRequest = { fpsMenu = false }) {
                    FPS_PRESETS.forEach { f ->
                        DropdownMenuItem(text = { Text("$f FPS") }, onClick = { fpsMenu = false; vm.setFramerate(f) })
                    }
                }
            }
            OutlinedButton(onClick = { showOnion = true }, shape = RoundedCornerShape(16.dp)) { Text(if (vm.onionEnabled) "Onion skin · On" else "Onion skin · Off") }
            TextButton(onClick = { cellW = (cellW - 8).coerceAtLeast(48) }) { Text("Zoom −") }
            TextButton(onClick = { cellW = (cellW + 8).coerceAtMost(144) }) { Text("Zoom +") }
        }
        LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            itemsIndexed(frames) { i, f ->
                val sel = i == vm.currentFrame
                val ver = vm.frameVersion(f.id)
                val thumb by produceState<ImageBitmap?>(null, f.id, ver, epoch) {
                    value = withContext(Dispatchers.Default) { vm.renderThumb(i)?.asImageBitmap() }
                }
                Box(
                    Modifier.width(cellW.dp).height((cellW * 0.62f + 4f).dp)
                        .background(MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
                        .border(if (sel) 3.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else Color.Gray, RoundedCornerShape(6.dp))
                        .clickable { vm.selectFrame(i) }
                ) {
                    thumb?.let { Image(it, null, Modifier.fillMaxSize().padding(2.dp), contentScale = ContentScale.Fit) }
                    Text(
                        "${i + 1}" + (if (f.hold > 1) " ×${f.hold}" else "") + (if (vm.frameHasContent(i)) "" else " ○"),
                        Modifier.align(Alignment.BottomStart).background(Color(0xAA000000)).padding(horizontal = 3.dp),
                        color = Color.White, style = MaterialTheme.typography.labelSmall
                    )
                }
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState())) {
            TextButton(onClick = { vm.addFrame() }) { Text("+ Frame") }
            TextButton(onClick = { vm.duplicateFrame() }) { Text("Duplicate") }
            TextButton(onClick = { vm.deleteFrame() }) { Text("Delete") }
            TextButton(onClick = { vm.moveFrame(-1) }) { Text("◀ Move") }
            TextButton(onClick = { vm.moveFrame(1) }) { Text("Move ▶") }
            TextButton(onClick = { vm.changeHold(-1) }) { Text("Hold −") }
            TextButton(onClick = { vm.changeHold(1) }) { Text("Hold +") }
        }
        val tracks = vm.audioTracks.toList()
        // Fixed two-column action grid: six actions stay visible without horizontal scrolling.
        Column(
            Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            // Keep related actions paired in the same row: audio/audio, image/image, background/remove.
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickAudios, modifier = Modifier.weight(1f)) {
                    Text("♫ Import audio", maxLines = 1)
                }
                OutlinedButton(onClick = { showAudioTracks = true }, modifier = Modifier.weight(1f)) {
                    Text("♫ Audio track (${tracks.size})", maxLines = 1)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickFrameImage, modifier = Modifier.weight(1f)) {
                    Text("Image → Frame", maxLines = 1)
                }
                OutlinedButton(onClick = onPickImageSequence, modifier = Modifier.weight(1f)) {
                    Text("Import many images", maxLines = 1)
                }
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = onPickBackground, modifier = Modifier.weight(1f)) {
                    Text(if (hasBackgroundImage) "Replace background" else "Background", maxLines = 1)
                }
                OutlinedButton(
                    onClick = onRemoveBackground,
                    enabled = hasBackgroundImage,
                    modifier = Modifier.weight(1f)
                ) {
                    Text("Remove background", maxLines = 1)
                }
            }
        }
        // Audio controls float above the editor; they never consume canvas/timeline height.
        if (showAudioTracks) {
            ModalBottomSheet(onDismissRequest = { showAudioTracks = false }) {
                // Keep the audio manager deliberately compact: adding tracks must not
                // turn the sheet into a full-screen panel or hide the canvas preview.
                Column(
                    Modifier.fillMaxWidth()
                        .heightIn(max = 280.dp)
                        .verticalScroll(rememberScrollState())
                        .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 48.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Audio tracks (${tracks.size})", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = onPickAudios) { Text("＋ Add") }
                    }
                    Text("Sound effects · added at frame ${vm.currentFrame + 1}", style = MaterialTheme.typography.labelSmall)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Sfx.values().forEach { sfx ->
                            OutlinedButton(onClick = { vm.addSfx(sfx) }) { Text(sfx.label) }
                        }
                    }
                    if (tracks.isEmpty()) {
                        Text("No audio imported yet.", Modifier.padding(vertical = 8.dp), style = MaterialTheme.typography.bodySmall)
                    }
                    tracks.forEachIndexed { index, track ->
                        Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    expandedAudioId = if (expandedAudioId == track.id) null else track.id
                                }.padding(vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(if (expandedAudioId == track.id) "▾" else "▸", Modifier.padding(end = 7.dp), color = MaterialTheme.colorScheme.primary)
                                Column(Modifier.weight(1f)) {
                                    Text("♪ ${index + 1}. ${track.name}", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                                    Text("Vol ${(track.volume * 100).toInt()}% · Frame ${track.startFrame + 1}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                TextButton(onClick = { vm.duplicateAudio(track.id) }) { Text("Duplicate") }
                                TextButton(onClick = { vm.removeAudio(track.id); if (expandedAudioId == track.id) expandedAudioId = null }) { Text("Remove") }
                            }
                            if (expandedAudioId == track.id) {
                                Column(Modifier.padding(start = 18.dp, end = 4.dp, bottom = 6.dp)) {
                                    LabeledSlider("Volume", track.volume, 0f, 1f, { "${(it * 100).toInt()}%" }) { vm.setAudioVolume(track.id, it) }
                                    LabeledSlider("Start", track.startFrame.toFloat(), 0f, maxOf(1, frames.size - 1).toFloat(), { "f ${it.toInt() + 1}" }) { vm.setAudioStart(track.id, it.toInt()) }
                                }
                            }
                        }
                    }
                    OutlinedButton(onClick = onPickAudios, modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 8.dp)) { Text("＋ Import more audio") }
                }
            }
        }
    }
    if (showOnion) OnionDialog(vm) { showOnion = false }
}

@Composable
private fun OnionDialog(vm: EditorViewModel, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Onion skin") },
        text = {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Show onion skin", Modifier.weight(1f))
                    Switch(vm.onionEnabled, { vm.onionEnabled = it; vm.onionChanged() })
                }
                Text("Previous frames (red): ${vm.onionPrev}", style = MaterialTheme.typography.labelLarge)
                Slider(vm.onionPrev.toFloat(), { vm.onionPrev = it.toInt(); vm.onionChanged() }, valueRange = 0f..3f, steps = 2)
                Text("Next frames (green): ${vm.onionNext}", style = MaterialTheme.typography.labelLarge)
                Slider(vm.onionNext.toFloat(), { vm.onionNext = it.toInt(); vm.onionChanged() }, valueRange = 0f..3f, steps = 2)
                Text("Opacity: ${(vm.onionOpacity * 100).toInt()}%", style = MaterialTheme.typography.labelLarge)
                Slider(vm.onionOpacity, { vm.onionOpacity = it; vm.onionChanged() }, valueRange = 0.05f..0.9f)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } }
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ExportDialog(onDismiss: () -> Unit, onConfirm: (ExportOpts) -> Unit) {
    var format by remember { mutableStateOf("mp4") }
    var height by remember { mutableIntStateOf(720) }
    var quality by remember { mutableIntStateOf(1) }
    val supported = remember { Mp4Support.supportedHeights() }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Export animation") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Format", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(format == "mp4", { format = "mp4" }, label = { Text("MP4") })
                    FilterChip(format == "gif", { format = "gif" }, label = { Text("GIF") })
                    FilterChip(format == "zip", { format = "zip" }, label = { Text("PNG sequence (.zip)") })
                }
                Text("Height", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    (listOf(0 to "Canvas size") + supported.filter { format == "mp4" || it <= 1080 }.map { it to (if (it == 2160) "4K (2160p)" else "${it}p") }).forEach { (v, l) ->
                        FilterChip(height == v, { height = v }, label = { Text(l) })
                    }
                }
                if (format == "mp4") {
                    Text("Quality", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Low", "Medium", "High").forEachIndexed { i, l -> FilterChip(quality == i, { quality = i }, label = { Text(l) }) }
                    }
                } else if (format == "gif") {
                    Text("GIF timing is rounded to 1/100 s, so 60 FPS plays at about 50 FPS. Use 480p for small files.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(ExportOpts(format, if (format == "mp4") height else height.coerceAtMost(1080), quality)) }) { Text("Choose file…") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
fun ExportProgressDialog(vm: EditorViewModel) {
    AlertDialog(
        onDismissRequest = {}, title = { Text("Rendering animation") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(progress = { vm.exportProgress }, modifier = Modifier.fillMaxWidth())
                Text("${(vm.exportProgress * 100).toInt()}%")
            }
        },
        confirmButton = { TextButton(onClick = { vm.cancelExport() }) { Text("Cancel") } }
    )
}

@Composable
fun HybridDialog(vm: EditorViewModel, onEdit3D: () -> Unit, onDismiss: () -> Unit) {
    var turntable by remember { mutableStateOf(vm.hybrid?.turntable ?: false) }
    var match by remember { mutableStateOf(vm.hybrid?.matchLength ?: true) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("3D scene in this animation") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Edit the embedded 3D scene (objects, light, camera, rig and clips), then bake it: one 3D image is rendered per 2D frame " +
                        "into the track “3D render”. Draw characters and effects on tracks above it; move the track in Layers to change depth.",
                    style = MaterialTheme.typography.bodySmall
                )
                OutlinedButton(onClick = onEdit3D) { Text("Edit 3D scene…") }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Extend frames to the 3D clip length", Modifier.weight(1f))
                    Switch(match, { match = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Camera turntable (orbit 360° over the timeline)", Modifier.weight(1f))
                    Switch(turntable, { turntable = it })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Live 3D preview in the canvas (half resolution)", Modifier.weight(1f))
                    Switch(vm.livePreview, { vm.toggleLive(it) })
                }
                @Suppress("UNUSED_VARIABLE") val kt = vm.keyTick
                val keyFrames = vm.cameraKeyFrames()
                Text(
                    "Camera keys at frames: " + (if (keyFrames.isEmpty()) "none" else keyFrames.joinToString { (it + 1).toString() }) +
                        ". Set the 3D camera in “Edit 3D scene”, go to a frame, then set a key. Keys override the turntable.",
                    style = MaterialTheme.typography.bodySmall
                )
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedButton(onClick = { vm.setCameraKey() }) { Text("Key frame ${vm.currentFrame + 1}") }
                    TextButton(onClick = { vm.deleteCameraKey() }) { Text("Delete key") }
                    TextButton(onClick = { vm.clearCameraKeys() }) { Text("Clear") }
                }
                Text("Baking replaces the contents of the “3D render” track. The 3D clip plays at real time against the project FPS.", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { onDismiss(); vm.bakeScene(turntable, match) }) { Text("Bake 3D → frames") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@Composable
fun BakeProgressDialog(vm: EditorViewModel) {
    AlertDialog(
        onDismissRequest = {}, title = { Text("Rendering 3D scene") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                LinearProgressIndicator(progress = { vm.bakeProgress }, modifier = Modifier.fillMaxWidth())
                Text("${(vm.bakeProgress * 100).toInt()}%")
            }
        },
        confirmButton = { TextButton(onClick = { vm.cancelBake() }) { Text("Cancel") } }
    )
}
