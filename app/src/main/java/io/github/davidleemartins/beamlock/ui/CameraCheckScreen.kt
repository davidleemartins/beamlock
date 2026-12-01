package io.github.davidleemartins.beamlock.ui

import android.graphics.SurfaceTexture
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.davidleemartins.beamlock.Controller
import io.github.davidleemartins.beamlock.camera.CameraCheck
import io.github.davidleemartins.beamlock.camera.HsCamera
import io.github.davidleemartins.beamlock.camera.VideoPipeline
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * "Camera check": what this phone can do, with a report for GitHub. The main camera
 * is released while this screen is open and reopened when it closes.
 */
@Composable
fun CameraCheckScreen(controller: Controller, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val ctx = LocalContext.current
    var items by remember { mutableStateOf<List<CameraCheck.Item>>(emptyList()) }
    var dump by remember { mutableStateOf("") }
    var live by remember { mutableStateOf<CameraCheck.Item?>(null) }
    var liveRunning by remember { mutableStateOf(false) }
    var steps by remember { mutableStateOf<CameraCheck.Item?>(null) }
    var nudges by remember { mutableStateOf<CameraCheck.Item?>(null) }
    var texture by remember { mutableStateOf<SurfaceTexture?>(null) }
    var copied by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        controller.pause()
        onDispose { controller.resume() }
    }
    LaunchedEffect(Unit) {
        val (i, d) = withContext(Dispatchers.Default) { CameraCheck.staticChecks(ctx) }
        items = i; dump = d
    }
    val canRunLive = items.isNotEmpty() && items.none { it.result == CameraCheck.Result.Fail }
    LaunchedEffect(canRunLive, texture) {
        val st = texture ?: return@LaunchedEffect
        if (!canRunLive || live != null) return@LaunchedEffect
        liveRunning = true
        kotlinx.coroutines.delay(800) // let the main camera finish closing
        live = try {
            val cam = withContext(Dispatchers.Default) { HsCamera(ctx) }
            val pipe = VideoPipeline(cam.size.width, cam.size.height, 8_000_000)
            try {
                cam.open(st, pipe.inputSurface)
                val timing = CameraCheck.liveTiming(cam)
                steps = try { CameraCheck.durationSteps(cam) } catch (e: Exception) { null }
                nudges = try { CameraCheck.nudgeSizes(cam) } catch (e: Exception) { null }
                timing
            } finally {
                cam.close()
                Thread { Thread.sleep(400); pipe.release() }.start()
            }
        } catch (e: Exception) {
            CameraCheck.Item("Frame timing (live)", CameraCheck.Result.Fail, "Couldn't run the high-speed camera: ${e.message}")
        }
        liveRunning = false
    }
    val all = items + listOfNotNull(live ?: if (items.isNotEmpty() && !canRunLive)
        CameraCheck.Item("Frame timing (live)", CameraCheck.Result.Skipped, "Skipped: the checks above have to pass first") else null, steps, nudges)
    val done = items.isNotEmpty() && !liveRunning && (live != null || !canRunLive)
    val report = CameraCheck.Report(all, CameraCheck.reportText(controller.versionName, all, dump))

    Row(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding().navigationBarsPadding().padding(16.dp),
        horizontalArrangement = Arrangement.spacedBy(20.dp)) {
        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Camera check", Modifier.weight(1f), style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                TextButton(onDone) { Text("Done") }
            }
            Text("What this phone's camera can do for Beamlock.", color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 10.dp))
            all.forEachIndexed { i, item ->
                val shape = RoundedCornerShape(
                    topStart = if (i == 0) 20.dp else 4.dp, topEnd = if (i == 0) 20.dp else 4.dp,
                    bottomStart = if (i == all.lastIndex) 20.dp else 4.dp, bottomEnd = if (i == all.lastIndex) 20.dp else 4.dp)
                Row(Modifier.fillMaxWidth().clip(shape).background(MaterialTheme.colorScheme.surfaceContainer).padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    ResultBadge(item.result)
                    Column(Modifier.weight(1f)) {
                        Text(item.title)
                        Text(item.detail, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (liveRunning) Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LoadingIndicator(Modifier.size(28.dp))
                Text("Running a 15-second high-speed camera test…")
            }
        }
        Column(Modifier.width(320.dp).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp)).background(Bars.viewfinder)) {
                AndroidView(factory = { c ->
                    TextureView(c).apply {
                        surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { texture = st }
                            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
                            override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { texture = null; return true }
                            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                        }
                    }
                }, Modifier.fillMaxSize())
            }
            if (done) {
                val (title, body) = when (report.verdict) {
                    CameraCheck.Result.Pass -> "This phone should work" to "Everything Beamlock needs is here. Results on real CRTs still vary during the alpha."
                    CameraCheck.Result.Warn -> "This phone should mostly work" to "Some extras are missing; see the warnings."
                    else -> "Beamlock can't sync on this phone yet" to "The report lists what's missing. Support for more phones is planned."
                }
                Text(title, style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text(body, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
                Spacer(Modifier.weight(1f))
                FilledTonalButton({
                    val cm = ctx.getSystemService(android.content.ClipboardManager::class.java)
                    cm.setPrimaryClip(android.content.ClipData.newPlainText("Beamlock camera check", report.text))
                    copied = true
                }, Modifier.fillMaxWidth().height(48.dp)) { Text(if (copied) "Copied" else "Copy device report") }
            }
        }
    }
}

@Composable
private fun ResultBadge(r: CameraCheck.Result) {
    val (bg, fg) = when (r) {
        CameraCheck.Result.Pass -> Bars.locked to Bars.onLocked
        CameraCheck.Result.Warn -> Bars.alpha to Bars.onAlpha
        CameraCheck.Result.Fail -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
        CameraCheck.Result.Skipped -> MaterialTheme.colorScheme.surfaceContainerHighest to MaterialTheme.colorScheme.onSurfaceVariant
    }
    Box(Modifier.size(28.dp).clip(CircleShape).background(bg), contentAlignment = Alignment.Center) {
        when (r) {
            CameraCheck.Result.Pass -> Icon(Icons.Filled.Check, "Pass", Modifier.size(18.dp), tint = fg)
            CameraCheck.Result.Warn -> Icon(Icons.Filled.Warning, "Warning", Modifier.size(16.dp), tint = fg)
            CameraCheck.Result.Fail -> Icon(Icons.Filled.Close, "Fail", Modifier.size(18.dp), tint = fg)
            CameraCheck.Result.Skipped -> Text("–", color = fg)
        }
    }
}
