package com.fatih.fatixpaint.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
fun MeshPanel(vm: Scene3DViewModel) {
    @Suppress("UNUSED_VARIABLE") val tick = vm.revision
    val m = vm.editedMesh() ?: return
    Column {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(MeshSel.values().toList()) { s ->
                FilterChip(selected = vm.meshSelMode == s, onClick = { vm.changeMeshSelMode(s) }, label = { Text(s.name.lowercase().replaceFirstChar { it.uppercase() }) })
            }
            item { FilterChip(selected = vm.meshAdditive, onClick = { vm.meshAdditive = !vm.meshAdditive }, label = { Text("Multi-select") }) }
            items(listOf(TransformMode.ORBIT, TransformMode.MOVE)) { t ->
                FilterChip(selected = vm.mode == t, onClick = { vm.mode = t }, label = { Text(if (t == TransformMode.MOVE) "Move selection" else "Orbit") })
            }
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { vm.selectAllMesh() }) { Text("Select all") }
            OutlinedButton(onClick = { vm.clearMeshSelection() }) { Text("None") }
            OutlinedButton(onClick = { vm.meshUndoStep() }, enabled = vm.canMeshUndo) { Text("Undo") }
            OutlinedButton(onClick = { vm.meshExtrude() }) { Text("Extrude") }
            OutlinedButton(onClick = { vm.meshDeleteFaces() }) { Text("Delete faces") }
            OutlinedButton(onClick = { vm.meshSubdivide() }) { Text("Subdivide") }
            OutlinedButton(onClick = { vm.meshScale(0.9f) }) { Text("Scale −") }
            OutlinedButton(onClick = { vm.meshScale(1.1f) }) { Text("Scale +") }
            FilterChip(selected = m.smooth, onClick = { vm.toggleSmooth() }, label = { Text("Smooth shading") })
            OutlinedButton(onClick = { vm.exitMesh() }) { Text("Done") }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Extrude ${"%.2f".format(vm.extrudeAmount)}", Modifier.padding(end = 8.dp), style = MaterialTheme.typography.labelMedium)
            androidx.compose.material3.Slider(vm.extrudeAmount, { vm.extrudeAmount = it }, Modifier.weight(1f), valueRange = -1f..1f)
        }
        Text(
            "${vm.selectionCount()} ${vm.meshSelMode.name.lowercase()}(s) selected · ${m.vertexCount} vertices · ${m.triCount} triangles" +
                (if (m.skin != null) " · skinned" else ""),
            style = MaterialTheme.typography.bodySmall
        )
    }
}
