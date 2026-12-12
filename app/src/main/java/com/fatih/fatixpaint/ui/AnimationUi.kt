package com.fatih.fatixpaint.ui

import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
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

@Composable
fun AnimTimeline(vm: EditorViewModel) {
    @Suppress("UNUSED_VARIABLE") val tick = vm.framesTick
    val frames = vm.animFrames
    var showOnion by remember { mutableStateOf(false) }
    var fpsMenu by remember { mutableStateOf(false) }
    var cellW by remember { mutableIntStateOf(56) }
    val listState = rememberLazyListState()
    LaunchedEffect(vm.currentFrame) {
        if (vm.currentFrame in frames.indices) listState.animateScrollToItem(vm.currentFrame)
    }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceVariant).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { vm.togglePlay() }) { Text(if (vm.playing) "Pause" else "Play") }
            FilterChip(selected = vm.loop, onClick = { vm.loop = !vm.loop }, label = { Text("Loop") })
            Box {
                OutlinedButton(onClick = { fpsMenu = true }) { Text("${vm.fps} FPS") }
                DropdownMenu(expanded = fpsMenu, onDismissRequest = { fpsMenu = false }) {
                    FPS_PRESETS.forEach { f ->
                        DropdownMenuItem(text = { Text("$f FPS") }, onClick = { fpsMenu = false; vm.setFramerate(f) })
                    }
                }
            }
            OutlinedButton(onClick = { showOnion = true }) { Text(if (vm.onionEnabled) "Onion: on" else "Onion: off") }
            TextButton(onClick = { cellW = (cellW - 12).coerceAtLeast(32) }) { Text("Zoom −") }
            TextButton(onClick = { cellW = (cellW + 12).coerceAtMost(104) }) { Text("Zoom +") }
        }
        LazyRow(state = listState, horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(vertical = 4.dp)) {
            itemsIndexed(frames) { i, f ->
                val sel = i == vm.currentFrame
                Column(
                    Modifier.width(cellW.dp).height(48.dp)
                        .background(if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.35f) else MaterialTheme.colorScheme.surface, RoundedCornerShape(6.dp))
                        .border(if (sel) 2.dp else 1.dp, if (sel) MaterialTheme.colorScheme.primary else Color.Gray, RoundedCornerShape(6.dp))
                        .clickable { vm.selectFrame(i) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    Text("${i + 1}", style = MaterialTheme.typography.labelLarge)
                    Text(
                        (if (vm.frameHasContent(i)) "●" else "○") + (if (f.hold > 1) " ×${f.hold}" else ""),
                        style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center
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
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text("Export animation") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Format", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FilterChip(format == "mp4", { format = "mp4" }, label = { Text("MP4") })
                    FilterChip(format == "gif", { format = "gif" }, label = { Text("GIF") })
                }
                Text("Height", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(0 to "Canvas size", 480 to "480p", 720 to "720p", 1080 to "1080p").forEach { (v, l) ->
                        FilterChip(height == v, { height = v }, label = { Text(l) })
                    }
                }
                if (format == "mp4") {
                    Text("Quality", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf("Low", "Medium", "High").forEachIndexed { i, l -> FilterChip(quality == i, { quality = i }, label = { Text(l) }) }
                    }
                } else {
                    Text("GIF timing is rounded to 1/100 s, so 60 FPS plays at about 50 FPS. Use 480p for small files.", style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(ExportOpts(format, height, quality)) }) { Text("Choose file…") } },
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
