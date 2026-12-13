package com.fatih.fatixpaint.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fatih.fatixpaint.core.Bone
import com.fatih.fatixpaint.core.FPS_PRESETS

@Composable
fun RigPanel(vm: Scene3DViewModel) {
    @Suppress("UNUSED_VARIABLE") val tick = vm.revision
    @Suppress("UNUSED_VARIABLE") val ft = vm.frameTick
    val s = vm.scene ?: return
    val clip = vm.activeClip()
    var showBones by remember { mutableStateOf(false) }
    var showPose by remember { mutableStateOf(false) }
    var showClips by remember { mutableStateOf(false) }

    Column {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf(TransformMode.ORBIT, TransformMode.ROTATE, TransformMode.IK)) { m ->
                FilterChip(selected = vm.mode == m, onClick = { vm.mode = m }, label = { Text(if (m == TransformMode.ROTATE) "Rotate bone" else m.label) })
            }
            item { FilterChip(selected = !vm.animateMode, onClick = { vm.setAnimate(false) }, label = { Text("Setup") }) }
            item { FilterChip(selected = vm.animateMode, onClick = { vm.setAnimate(true) }, label = { Text("Animate") }) }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showBones = true }) { Text("Bones (${s.bones.size})") }
            OutlinedButton(onClick = { showPose = true }, enabled = vm.selectedBoneId != null) { Text("Pose") }
            OutlinedButton(onClick = { showClips = true }) { Text("Clips (${s.clips.size})") }
            FilterChip(selected = s.rigVisible, onClick = { vm.showBones(!s.rigVisible) }, label = { Text("Show bones") })
        }
        if (vm.animateMode && clip != null) Timeline(vm, clip)
        else if (vm.animateMode) Text("No clip yet: open Clips and create one.", style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
    }
    if (showBones) BonesSheet(vm) { showBones = false }
    if (showPose) PoseSheet(vm) { showPose = false }
    if (showClips) ClipsSheet(vm) { showClips = false }
}

@Composable
private fun Timeline(vm: Scene3DViewModel, clip: com.fatih.fatixpaint.core.Clip) {
    @Suppress("UNUSED_VARIABLE") val ft = vm.frameTick
    val cur = vm.currentFrameInt()
    val state = rememberLazyListState()
    LaunchedEffect(cur, vm.playing) {
        if (!vm.playing && cur in 0 until clip.length) state.animateScrollToItem(cur)
    }
    Column(Modifier.padding(top = 4.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedButton(onClick = { vm.togglePlay() }) { Text(if (vm.playing) "Pause" else "Play") }
            Text("${clip.name}  ${cur + 1}/${clip.length}  ${clip.fps}fps", style = MaterialTheme.typography.labelMedium)
            OutlinedButton(onClick = { vm.keyBone() }, enabled = vm.selectedBoneId != null) { Text("Key") }
            OutlinedButton(onClick = { vm.keyAll() }) { Text("Key all") }
            TextButton(onClick = { vm.deleteKey() }, enabled = vm.selectedBoneId != null) { Text("Del key") }
            TextButton(onClick = { vm.clearBoneKeys() }, enabled = vm.selectedBoneId != null) { Text("Clear bone") }
        }
        LazyRow(state = state, horizontalArrangement = Arrangement.spacedBy(3.dp), modifier = Modifier.padding(top = 4.dp)) {
            items(clip.length) { f ->
                val sel = f == cur
                Column(
                    Modifier.width(30.dp).height(40.dp)
                        .background(if (sel) MaterialTheme.colorScheme.primary.copy(alpha = 0.4f) else MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(5.dp))
                        .border(1.dp, if (sel) MaterialTheme.colorScheme.primary else Color.Gray, RoundedCornerShape(5.dp))
                        .clickable { vm.setFrame(f) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center
                ) {
                    Text("${f + 1}", style = MaterialTheme.typography.labelSmall, textAlign = TextAlign.Center)
                    Text(if (vm.hasKey(vm.selectedBoneId, f)) "◆" else "·", style = MaterialTheme.typography.labelSmall, color = Color(0xFFFFD84A))
                }
            }
        }
    }
}

private fun depth(vm: Scene3DViewModel, b: Bone): Int {
    val s = vm.scene ?: return 0
    var d = 0
    var cur = b
    while (d < 50) {
        val p = s.bones.firstOrNull { it.id == cur.parentId } ?: break
        cur = p
        d++
    }
    return d
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BonesSheet(vm: Scene3DViewModel, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        @Suppress("UNUSED_VARIABLE") val tick = vm.revision
        val s = vm.scene
        var renameTarget by remember { mutableStateOf<Bone?>(null) }
        var renameText by remember { mutableStateOf("") }
        var confirmDelete by remember { mutableStateOf(false) }
        if (s != null) {
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp)) {
                Text("Skeleton", style = MaterialTheme.typography.titleMedium)
                Text("Tap a bone to select it. Bind: select an object on the Model tab, then a bone here, while in Setup.", style = MaterialTheme.typography.bodySmall)
                val bones = s.bones.toList()
                LazyColumn(Modifier.heightIn(max = 300.dp)) {
                    items(bones, key = { it.id }) { b ->
                        val sel = b.id == vm.selectedBoneId
                        val bound = s.objects.count { it.boneId == b.id }
                        Row(
                            Modifier.fillMaxWidth().background(if (sel) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                                .clickable { vm.selectBone(b.id) }.padding(start = (depth(vm, b) * 14).dp, top = 6.dp, bottom = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(b.name + if (bound > 0) "  ($bound obj)" else "", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            TextButton(onClick = { renameTarget = b; renameText = b.name }) { Text("Rename") }
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.addBone() }) { Text(if (vm.selectedBoneId == null) "+ Root bone" else "+ Child bone") }
                    OutlinedButton(onClick = { confirmDelete = true }, enabled = vm.selectedBoneId != null) { Text("Delete bone") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.bindSelectedObject() }) { Text("Bind object → bone") }
                    OutlinedButton(onClick = { vm.unbindSelectedObject() }) { Text("Unbind object") }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.autoSkin() }) { Text("Auto-skin (smooth)") }
                    OutlinedButton(onClick = { vm.clearSkin() }) { Text("Clear skin") }
                }
                Text("Auto-skin: select an object (Model tab) and the root bone of the area (e.g. hips); the mesh is subdivided and blended between the bone and its children.", style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = { vm.addCharacter() }, modifier = Modifier.padding(top = 4.dp)) { Text("Add humanoid character (rig + 11 clips)") }
            }
        }
        renameTarget?.let { t ->
            AlertDialog(
                onDismissRequest = { renameTarget = null }, title = { Text("Rename bone") },
                text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true) },
                confirmButton = { TextButton(onClick = { vm.renameBone(t, renameText); renameTarget = null }) { Text("OK") } },
                dismissButton = { TextButton(onClick = { renameTarget = null }) { Text("Cancel") } }
            )
        }
        if (confirmDelete) {
            AlertDialog(
                onDismissRequest = { confirmDelete = false }, title = { Text("Delete bone?") },
                text = { Text("The bone, its child bones and their keyframes are removed. Bound objects stay but are unbound.") },
                confirmButton = { TextButton(onClick = { confirmDelete = false; vm.deleteBone() }) { Text("Delete") } },
                dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("Cancel") } }
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun PoseSheet(vm: Scene3DViewModel, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        @Suppress("UNUSED_VARIABLE") val tick = vm.revision
        @Suppress("UNUSED_VARIABLE") val ft = vm.frameTick
        val b = vm.selectedBone()
        if (b == null) {
            Text("Select a bone first.", Modifier.padding(16.dp))
        } else {
            val k = vm.poseOf(b)
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                Text(b.name, style = MaterialTheme.typography.titleMedium)
                Text(
                    if (vm.animateMode) "Animate: edits are keyed at frame ${vm.currentFrameInt() + 1}." else "Setup: edits change the rest pose (do this before binding objects).",
                    style = MaterialTheme.typography.bodySmall
                )
                Text("Position (relative to parent)", style = MaterialTheme.typography.labelLarge)
                listOf("X", "Y", "Z").forEachIndexed { i, a ->
                    LabeledSlider(a, k.pos[i], -2f, 2f, { "%.2f".format(it) }) { vm.editBone(b, 0, i, it) }
                }
                Text("Rotation (deg)", style = MaterialTheme.typography.labelLarge)
                listOf("X", "Y", "Z").forEachIndexed { i, a ->
                    LabeledSlider(a, k.rot[i].coerceIn(-180f, 180f), -180f, 180f, { it.toInt().toString() }) { vm.editBone(b, 1, i, it) }
                }
                Text("Scale", style = MaterialTheme.typography.labelLarge)
                listOf("X", "Y", "Z").forEachIndexed { i, a ->
                    LabeledSlider(a, k.scl[i].coerceIn(0.01f, 6f), 0.01f, 6f, { "%.2f".format(it) }) { vm.editBone(b, 2, i, it) }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ClipsSheet(vm: Scene3DViewModel, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        @Suppress("UNUSED_VARIABLE") val tick = vm.revision
        @Suppress("UNUSED_VARIABLE") val ft = vm.frameTick
        val s = vm.scene
        var renameText by remember { mutableStateOf("") }
        var renaming by remember { mutableStateOf(false) }
        if (s != null) {
            val clip = vm.activeClip()
            Column(Modifier.padding(horizontal = 16.dp).padding(bottom = 24.dp).heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
                Text("Animation clips", style = MaterialTheme.typography.titleMedium)
                if (s.clips.isEmpty()) Text("No clips yet. Create one, or add the humanoid character (Bones) to get 11 ready clips.", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    s.clips.toList().forEach { c ->
                        FilterChip(selected = c.id == s.activeClipId, onClick = { vm.selectClip(c.id) }, label = { Text(c.name) })
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { vm.newClip() }) { Text("+ New clip") }
                    OutlinedButton(onClick = { vm.duplicateClip() }, enabled = clip != null) { Text("Duplicate") }
                    OutlinedButton(onClick = { renameText = clip?.name ?: ""; renaming = true }, enabled = clip != null) { Text("Rename") }
                    OutlinedButton(onClick = { vm.deleteClip() }, enabled = clip != null) { Text("Delete") }
                }
                if (clip != null) {
                    LabeledSlider("Length", clip.length.toFloat(), 2f, 240f, { "${it.toInt()} f" }) { vm.setClipLength(it.toInt()) }
                    Text("Frame rate", style = MaterialTheme.typography.labelLarge)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FPS_PRESETS.forEach { f -> FilterChip(selected = clip.fps == f, onClick = { vm.setClipFps(f) }, label = { Text("$f") }) }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Loop", Modifier.weight(1f))
                        androidx.compose.material3.Switch(clip.loop, { vm.toggleLoop() })
                    }
                    Text("Use Animate mode to preview and edit the selected clip.", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        if (renaming) {
            AlertDialog(
                onDismissRequest = { renaming = false }, title = { Text("Rename clip") },
                text = { OutlinedTextField(renameText, { renameText = it }, singleLine = true) },
                confirmButton = { TextButton(onClick = { vm.renameClip(renameText); renaming = false }) { Text("OK") } },
                dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } }
            )
        }
    }
}
