package com.fatih.fatixpaint.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Switch
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fatih.fatixpaint.core.Tool

@Composable
fun ToolOptions(vm: EditorViewModel) {
    Column {
        Row(
            Modifier.horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Text("Symmetry", style = MaterialTheme.typography.labelMedium)
            listOf(0 to "Off", 1 to "↔", 2 to "↕", 3 to "✛").forEach { (v, l) ->
                FilterChip(selected = vm.symmetry == v, onClick = { vm.changeSymmetry(v) }, label = { Text(l) })
            }
            if (vm.tool == Tool.RECT || vm.tool == Tool.ELLIPSE) {
                FilterChip(selected = vm.shapeFill, onClick = { vm.shapeFill = !vm.shapeFill }, label = { Text("Filled") })
            }
            if (vm.maskEdit) Text("Editing mask: brush reveals, eraser hides", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.tertiary)
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("Rapikan garis otomatis", style = MaterialTheme.typography.labelMedium)
                Text("Kenali garis lurus, lingkaran, oval, segitiga dan persegi.", style = MaterialTheme.typography.bodySmall)
            }
            Switch(checked = vm.shapeCorrectionEnabled, onCheckedChange = { vm.shapeCorrectionEnabled = it })
        }
        if (vm.tool.isSelect || vm.hasSelection || vm.floatingActive) SelectionBar(vm)
    }
}

@Composable
fun SelectionBar(vm: EditorViewModel) {
    Column(Modifier.padding(top = 2.dp)) {
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (vm.floatingActive) {
                OutlinedButton(onClick = { vm.floatApply() }) { Text("Apply") }
                OutlinedButton(onClick = { vm.floatCancel() }) { Text("Cancel") }
                OutlinedButton(onClick = { vm.floatFlip(true) }) { Text("Flip ↔") }
                OutlinedButton(onClick = { vm.floatFlip(false) }) { Text("Flip ↕") }
            } else {
                OutlinedButton(onClick = { vm.deselect() }, enabled = vm.hasSelection) { Text("Deselect") }
                OutlinedButton(onClick = { vm.invertSelection() }, enabled = vm.hasSelection) { Text("Invert") }
                OutlinedButton(onClick = { vm.liftSelection(false) }) { Text(if (vm.hasSelection) "Cut & move" else "Transform active layer") }
                OutlinedButton(onClick = { vm.liftSelection(true) }) { Text("Copy & move") }
                OutlinedButton(onClick = { vm.clearSelectionContent() }) { Text("Clear") }
                OutlinedButton(onClick = { vm.fillSelection() }) { Text("Fill colour") }
            }
        }
        if (vm.floatingActive) {
            Text("Drag to move · two fingers to scale and rotate · then Apply", style = MaterialTheme.typography.bodySmall)
        } else if (vm.tool.isSelect) {
            Text(if (vm.hasSelection) "Drag to select, then use Cut & move to reposition or pinch to resize." else "To reposition an applied import: tap Transform active layer, then drag with one finger or pinch with two fingers. Drawings on other layers stay untouched.", style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
fun TextDialog(vm: EditorViewModel) {
    var text by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = { vm.cancelText() }, title = { Text("Text") },
        text = {
            Column {
                OutlinedTextField(text, { text = it }, label = { Text("Text (new line = new row)") })
                Text("Uses the current colour, opacity and size (size × 2 = text height).", style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = { vm.commitText(text) }) { Text("Add") } },
        dismissButton = { TextButton(onClick = { vm.cancelText() }) { Text("Cancel") } }
    )
}
