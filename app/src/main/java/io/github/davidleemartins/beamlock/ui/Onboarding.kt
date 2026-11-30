package io.github.davidleemartins.beamlock.ui

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ---------- First launch ----------

@Composable
fun AlphaNotice(onContinue: (checkCamera: Boolean) -> Unit) {
    Column(
        Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding().padding(24.dp).verticalScroll(rememberScrollState()),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Spacer(Modifier.height(24.dp))
        TvIcon(Modifier.size(132.dp))
        Text("ALPHA", Modifier.clip(RoundedCornerShape(14.dp)).background(Bars.alpha).padding(horizontal = 12.dp, vertical = 4.dp),
            color = Bars.onAlpha, fontWeight = FontWeight.ExtraBold, letterSpacing = 1.sp, fontSize = 13.sp)
        Text("Beamlock is an early alpha", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        Text("It films CRT screens without the rolling band by locking the camera to the screen's refresh. " +
            "So far it has only been tested on one phone, the Fairphone 6.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Bullet("Your phone needs a 120 fps high-speed video mode with manual exposure. If it doesn't have one, Beamlock will say so.")
        Bullet("Keep the whole CRT screen in view, with a bright picture, while it locks.")
        Bullet("Expect rough edges: features and settings can change between alpha versions.")
        Spacer(Modifier.height(8.dp))
        Button({ onContinue(true) }, Modifier.fillMaxWidth().height(56.dp)) { Text("Check my camera", fontSize = 16.sp) }
        TextButton({ onContinue(false) }, Modifier.fillMaxWidth()) { Text("Skip for now") }
    }
}

@Composable
internal fun Bullet(text: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        Icon(Icons.Filled.Check, null, tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
fun PermissionScreen(request: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(32.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        TvIcon(Modifier.size(96.dp))
        Spacer(Modifier.height(24.dp))
        Text("Beamlock needs the camera", style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.height(8.dp))
        Text("And the microphone, if you want sound in your videos.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(24.dp))
        Button(request) { Text("Allow") }
    }
}
