package io.github.davidleemartins.beamlock.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.davidleemartins.beamlock.Controller
import io.github.davidleemartins.beamlock.Quality

// ---------- Settings ----------

@Composable
fun SettingsScreen(controller: Controller, wallpaperColors: Boolean, setWallpaperColors: (Boolean) -> Unit, openCheck: () -> Unit, close: () -> Unit) {
    BackHandler(onBack = close)
    val prefs = controller.prefs
    var manual by remember { mutableStateOf(prefs.manualSlider) }
    val uri = LocalUriHandler.current
    Column(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(close) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
            Text("Settings", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
        }
        Section("Sync")
        SwitchRow("Manual band slider", "Move the band yourself while recording, if auto-hide misses", manual, top = true, bottom = true) {
            manual = it; prefs.manualSlider = it
        }
        Section("Look")
        SwitchRow("Wallpaper colors", "Use your wallpaper's colors instead of the color-bar palette", wallpaperColors, top = true, bottom = true, onChange = setWallpaperColors)
        Section("Recording")
        var quality by remember { mutableStateOf(Quality.of(prefs.quality)) }
        Column(Modifier.fillMaxWidth().clip(rowShape(true, false)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Video quality")
            Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                Quality.entries.forEachIndexed { i, q ->
                    ToggleButton(quality == q, { quality = q; controller.setQuality(q) }, Modifier.weight(1f),
                        shapes = when (i) {
                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                            Quality.entries.size - 1 -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                        }) { Text(q.label, fontSize = 13.sp) }
                }
            }
            Text(quality.about, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        InfoRow("Saved to", "Movies/Beamlock")
        InfoRow("Format", "1080p H.264, AAC audio")
        InfoRow("Photos", "Pictures/Beamlock, 1080p JPEG", bottom = true)
        Section("This phone")
        Row(Modifier.fillMaxWidth().clip(rowShape(true, true)).background(MaterialTheme.colorScheme.surfaceContainer)
            .clickable(onClick = openCheck).padding(16.dp)) {
            Column {
                Text("Camera check")
                Text("See what this phone's camera can do, and copy a device report", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Section("About")
        InfoRow("Version", controller.versionName, top = true)
        InfoRow("Status", "Alpha. Only tested on a Fairphone 6.")
        val ctx = androidx.compose.ui.platform.LocalContext.current
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer).clickable {
                val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(android.content.Intent.EXTRA_SUBJECT, "Beamlock debug log")
                    putExtra(android.content.Intent.EXTRA_TEXT, controller.logReport())
                }
                ctx.startActivity(android.content.Intent.createChooser(send, "Share debug log"))
            }.padding(16.dp)) {
            Column {
                Text("Share debug log")
                Text("What the last lock attempts measured. Helps fix problems.", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(4.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer).clickable { uri.openUri(REPO) }.padding(16.dp)) {
            Column {
                Text("Source code")
                Text("github.com/davidleemartins/beamlock · GPL-3.0", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp, bottomStart = 20.dp, bottomEnd = 20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer).clickable { uri.openUri("$REPO/issues/new/choose") }.padding(16.dp)) {
            Column {
                Text("Report how it works on your phone")
                Text("Opens GitHub", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Spacer(Modifier.height(16.dp))
        Text("Beamlock is free software under the GPL-3.0. It uses AndroidX and Jetpack Compose (Apache 2.0). Not affiliated with CRT Sync Camera, which inspired it.",
            Modifier.padding(horizontal = 8.dp), fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun Section(title: String) {
    Text(title, Modifier.padding(start = 8.dp, top = 18.dp, bottom = 6.dp), color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
}

internal fun rowShape(top: Boolean, bottom: Boolean) = RoundedCornerShape(
    topStart = if (top) 20.dp else 4.dp, topEnd = if (top) 20.dp else 4.dp,
    bottomStart = if (bottom) 20.dp else 4.dp, bottomEnd = if (bottom) 20.dp else 4.dp)

@Composable
internal fun SwitchRow(title: String, sub: String, checked: Boolean, top: Boolean = false, bottom: Boolean = false, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clip(rowShape(top, bottom)).background(MaterialTheme.colorScheme.surfaceContainer)
        .clickable { onChange(!checked) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title)
            Text(sub, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked, onChange)
    }
}

@Composable
internal fun InfoRow(title: String, value: String, top: Boolean = false, bottom: Boolean = false) {
    Row(Modifier.fillMaxWidth().clip(rowShape(top, bottom)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp)) {
        Text(title, Modifier.weight(1f))
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
    }
}
