package io.github.davidleemartins.beamlock.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.davidleemartins.beamlock.sync.Presets

// ---------- How to use ----------

@Composable
internal fun HelpSheet(onDismiss: () -> Unit) {
    val steps = listOf(
        "Show a plain, bright picture" to "A white or light screen works best (240p Test Suite → solid color, a light menu, a blank page).",
        "Hold the phone sideways" to "Get the whole CRT screen in view. A tripod or a steady surface helps.",
        "Pick the refresh rate" to "Choose the closest preset; Beamlock measures the exact rate while it locks.",
        "Tap Ready" to "When Beamlock says \"CRT found\", tap Ready and keep still for about 45 seconds.",
        "Switch to your game" to "Once it says Locked, change to whatever you want to film.",
        "Record or take a photo" to "Use the big button or a volume key. Clips go to Movies/Beamlock, photos to Pictures/Beamlock.",
    )
    val tips = listOf(
        "If it asks you to move back, do: there has to be room to tuck the band out of sight.",
        "Pink or rainbow patches on camera are moiré. Open Focus and raise Moiré reduction.",
        "If a line shows up, tap Re-lock (on a bright screen).",
        "Touch and hold the picture to refocus.",
    )
    ModalBottomSheet(onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.padding(horizontal = 24.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("How to film a CRT", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            steps.forEachIndexed { i, (title, body) ->
                Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(Modifier.size(32.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(MaterialTheme.colorScheme.primary),
                        contentAlignment = Alignment.Center) {
                        Text("${i + 1}", color = MaterialTheme.colorScheme.onPrimary, fontWeight = FontWeight.Bold)
                    }
                    Column(Modifier.weight(1f)) {
                        Text(title, fontWeight = FontWeight.SemiBold)
                        Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
            Text("Tips", Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
            tips.forEach { Bullet(it) }
        }
    }
}

// ---------- Refresh picker ----------

@Composable
internal fun RefreshPicker(currentName: String, currentHz: Double, onDismiss: () -> Unit, onPick: (String, Double) -> Unit) {
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var custom by remember { mutableStateOf(if (Presets.all.none { it.name == currentName }) "%.3f".format(currentHz) else "") }
    ModalBottomSheet(onDismiss, sheetState = sheet) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Refresh rate", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
            Text("Pick the closest match. Beamlock measures the exact rate while it locks.",
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
            Spacer(Modifier.height(8.dp))
            Presets.all.groupBy { it.group }.forEach { (group, list) ->
                Text(group, Modifier.padding(top = 12.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
                list.forEachIndexed { i, p ->
                    val selected = p.name == currentName
                    val shape = RoundedCornerShape(
                        topStart = if (i == 0) 18.dp else 4.dp, topEnd = if (i == 0) 18.dp else 4.dp,
                        bottomStart = if (i == list.size - 1) 18.dp else 4.dp, bottomEnd = if (i == list.size - 1) 18.dp else 4.dp)
                    Row(Modifier.fillMaxWidth().height(56.dp).clip(shape)
                        .background(if (selected) MaterialTheme.colorScheme.secondaryContainer else MaterialTheme.colorScheme.surfaceContainerHigh)
                        .clickable { onPick(p.name, p.hz) }.padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(p.name, Modifier.weight(1f), fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
                        Text(Presets.label(p.hz), fontFamily = Mono, fontSize = 14.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (selected) { Spacer(Modifier.width(10.dp)); Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary) }
                    }
                    Spacer(Modifier.height(2.dp))
                }
            }
            Text("Other", Modifier.padding(top = 12.dp, bottom = 4.dp), color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
            val value = custom.replace(',', '.').toDoubleOrNull()
            val valid = value != null && value in Presets.range
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(custom, { custom = it }, Modifier.weight(1f), label = { Text("Hz, e.g. 59.826") }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    isError = custom.isNotBlank() && !valid,
                    supportingText = { Text("45–118 Hz. Your device's info screen (like MiSTer's video_info) shows it.") })
                Button({ onPick("Custom", value!!) }, enabled = valid) { Text("Use") }
            }
        }
    }
}
