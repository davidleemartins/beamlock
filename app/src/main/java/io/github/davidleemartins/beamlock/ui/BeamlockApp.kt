package io.github.davidleemartins.beamlock.ui

import android.graphics.SurfaceTexture
import android.view.HapticFeedbackConstants
import android.view.TextureView
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FilledTonalIconToggleButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.davidleemartins.beamlock.Controller
import io.github.davidleemartins.beamlock.Quality
import io.github.davidleemartins.beamlock.sync.Phase
import io.github.davidleemartins.beamlock.sync.Presets
import kotlin.math.roundToInt

private const val REPO = "https://github.com/davidleemartins/beamlock"

@Composable
fun BeamlockApp(
    controller: Controller,
    hasPermissions: Boolean,
    requestPermissions: () -> Unit,
    wallpaperColors: Boolean,
    setWallpaperColors: (Boolean) -> Unit,
) {
    var alphaSeen by remember { mutableStateOf(controller.prefs.alphaSeen) }
    var showSettings by remember { mutableStateOf(false) }
    var showCheck by remember { mutableStateOf(false) }
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        when {
            !alphaSeen -> AlphaNotice { check ->
                controller.prefs.alphaSeen = true; alphaSeen = true
                showCheck = check
                if (!hasPermissions) requestPermissions()
            }
            !hasPermissions -> PermissionScreen(requestPermissions)
            showCheck -> CameraCheckScreen(controller) { showCheck = false }
            else -> Box(Modifier.fillMaxSize()) {
                // The camera keeps running under Settings so the lock isn't lost.
                CameraScreen(controller, openCheck = { showCheck = true }) { showSettings = true }
                if (showSettings) Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    SettingsScreen(controller, wallpaperColors, setWallpaperColors, openCheck = { showSettings = false; showCheck = true }) { showSettings = false }
                }
            }
        }
    }
}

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
        Bullet("Report how it works on your phone on GitHub; it helps the most right now.")
        Spacer(Modifier.height(8.dp))
        Button({ onContinue(true) }, Modifier.fillMaxWidth().height(56.dp)) { Text("Check my camera", fontSize = 16.sp) }
        TextButton({ onContinue(false) }, Modifier.fillMaxWidth()) { Text("Skip for now") }
    }
}

@Composable
private fun Bullet(text: String) {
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

// ---------- Camera ----------

@Composable
fun CameraScreen(controller: Controller, openCheck: () -> Unit, openSettings: () -> Unit) {
    val state by controller.state.collectAsState()
    val prefs = controller.prefs
    var showPicker by remember { mutableStateOf(false) }
    var hz by remember { mutableStateOf(prefs.hz) }
    var presetName by remember { mutableStateOf(prefs.presetName) }
    var halfRate by remember { mutableStateOf(prefs.halfRate) }
    var muted by remember { mutableStateOf(prefs.muted) }
    var photoMode by remember { mutableStateOf(prefs.photoMode) }
    val snack = remember { SnackbarHostState() }
    val view = LocalView.current
    val sync = state.sync
    val locked = sync.phase == Phase.Locked

    LaunchedEffect(state.message) {
        state.message?.let { snack.showSnackbar(it); controller.messageShown() }
    }
    LaunchedEffect(locked) { if (locked) view.performHapticFeedback(HapticFeedbackConstants.CONFIRM) }

    // Landscape: the camera has to scan the same way as the CRT (rows parallel to its
    // scan lines), so Beamlock is used with the phone sideways.
    Row(Modifier.fillMaxSize().background(Bars.viewfinder).windowInsetsPadding(WindowInsets.displayCutout)) {
        Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.Center) {
            // Fit the 16:9 picture inside the space left of the rail (by width first), so
            // nothing on it is cut off on screens narrower than 16:9 after the rail.
            Box(Modifier.aspectRatio(16f / 9f)) {
                Viewfinder(controller, locked, state.relocks, state.cameraReady, state.photos)
                // Touch and hold anywhere on the picture: focus once, then lock focus.
                var ring by remember { mutableStateOf<Offset?>(null) }
                Box(Modifier.fillMaxSize().pointerInput(locked) {
                    detectTapGestures(onLongPress = { p -> if (locked) { ring = p; controller.refocus() } })
                })
                ring?.let { p ->
                    LaunchedEffect(p) { kotlinx.coroutines.delay(1600); ring = null }
                    Canvas(Modifier.fillMaxSize()) {
                        drawCircle(Color.White, 36.dp.toPx(), p, style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                        drawCircle(Bars.yellow, 4.dp.toPx(), p)
                    }
                }
                var showHelp by remember { mutableStateOf(false) }
                Column(Modifier.align(Alignment.TopStart).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    IconButton(openSettings, colors = IconButtonDefaults.iconButtonColors(containerColor = Bars.scrim)) {
                        Icon(Icons.Filled.Settings, "Settings")
                    }
                    IconButton({ showHelp = true }, colors = IconButtonDefaults.iconButtonColors(containerColor = Bars.scrim)) {
                        Text("?", fontWeight = FontWeight.Bold, fontSize = 20.sp)
                    }
                }
                if (showHelp) HelpSheet { showHelp = false }
                Column(Modifier.align(Alignment.TopCenter).padding(top = 16.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    StatusPill(state.recording, state.recordedSeconds, sync.phase, sync.hz)
                    sync.hint?.let { hint ->
                        Text(hint, Modifier.widthIn(max = 380.dp).clip(RoundedCornerShape(16.dp)).background(Bars.alpha)
                            .padding(horizontal = 14.dp, vertical = 8.dp), color = Bars.onAlpha, fontSize = 13.sp)
                    }
                }
                Column(Modifier.align(Alignment.BottomStart).padding(12.dp).widthIn(max = 340.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    when {
                        state.cameraError != null -> ErrorPanel(state.cameraError!!, retryLabel = "Run camera check", retry = openCheck)
                        sync.phase == Phase.Failed -> ErrorPanel(sync.error ?: "Couldn't lock.", retry = { controller.relock() })
                        sync.phase == Phase.Searching && state.cameraReady -> Column(Modifier.clip(RoundedCornerShape(24.dp))
                            .background(Bars.scrim).padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            val seen = sync.crtSeen > 0
                            Text(if (seen) "CRT found" else "Point at your CRT", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                            Text(if (seen) "Set the phone up so the whole screen is in view, then tap Ready. A bright, plain picture works best."
                                else "Beamlock will let you know when it sees one.",
                                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                            if (seen) Button({ controller.lockNow() }) { Text("Ready") }
                            else FilledTonalButton({ controller.lockNow() }) { Text("Lock anyway") }
                        }
                        !locked && !state.recording && state.cameraReady -> Box(Modifier.clip(RoundedCornerShape(24.dp))
                            .background(Bars.scrim).padding(16.dp)) {
                            CalibratingPanel(sync.phase, sync.progress, sync.driftPxPerSec, sync.mix)
                        }
                        locked || state.recording -> BandChip(sync.bandVisible)
                    }
                }
                var showFocus by remember { mutableStateOf(false) }
                if (locked || state.recording) TextButton({ showFocus = !showFocus }, Modifier.align(Alignment.TopEnd).padding(12.dp),
                    colors = ButtonDefaults.textButtonColors(containerColor = if (showFocus) MaterialTheme.colorScheme.secondaryContainer else Bars.scrim,
                        contentColor = MaterialTheme.colorScheme.onSurface)) { Text("Focus") }
                if (showFocus && (locked || state.recording)) FocusPanel(controller, state.focusDiopters, state.minFocusDiopters,
                    Modifier.align(Alignment.TopEnd).padding(top = 64.dp, end = 12.dp))
                Row(Modifier.align(Alignment.BottomEnd).padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (locked || state.recording) Text(
                        if (photoMode) "PHOTO 1080P" else "1080P ${fpsLabel(hz, halfRate).uppercase()}",
                        Modifier.clip(RoundedCornerShape(12.dp)).background(Bars.scrim).padding(horizontal = 10.dp, vertical = 8.dp),
                        style = osd(Bars.locked, 13))
                    if (!photoMode) FilledTonalIconToggleButton(!muted, { muted = !it; prefs.muted = !it }, Modifier.size(44.dp),
                        enabled = !state.recording) {
                        Icon(if (muted) MicOff else Mic, if (muted) "Microphone off" else "Microphone on", Modifier.size(20.dp))
                    }
                }
                if (state.recording && prefs.manualSlider) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 52.dp).width(320.dp)
                    .clip(RoundedCornerShape(20.dp)).background(Bars.scrim).padding(horizontal = 16.dp, vertical = 4.dp)) {
                    ManualBandSlider { controller.moveBand(it) }
                }
                SnackbarHost(snack, Modifier.align(Alignment.TopCenter).padding(top = 72.dp).widthIn(max = 520.dp))
            }
        }

        // Control rail
        Column(Modifier.width(168.dp).fillMaxHeight().background(MaterialTheme.colorScheme.background)
            .padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
            if (!state.recording) {
                FilledTonalButton({ showPicker = true }, Modifier.fillMaxWidth().height(52.dp),
                    contentPadding = ButtonDefaults.ContentPadding.let { androidx.compose.foundation.layout.PaddingValues(horizontal = 12.dp) }) {
                    Column(Modifier.weight(1f)) {
                        Text(presetName, fontSize = 12.sp, maxLines = 1, color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f))
                        Text(Presets.label(hz), fontFamily = Mono, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Icon(Icons.Filled.KeyboardArrowDown, null)
                }
                if (!photoMode) Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                    ToggleButton(!halfRate, { halfRate = false; controller.setHalfRate(false) },
                        shapes = ButtonGroupDefaults.connectedLeadingButtonShapes()) { Text(fpsLabel(hz, false), fontSize = 13.sp) }
                    ToggleButton(halfRate, { halfRate = true; controller.setHalfRate(true) },
                        shapes = ButtonGroupDefaults.connectedTrailingButtonShapes()) { Text(fpsLabel(hz, true), fontSize = 13.sp) }
                } else Spacer(Modifier.height(40.dp))
            }
            if (photoMode) ShutterButton(enabled = locked) { controller.takePhoto() }
            else RecordButton(state.recording, enabled = locked || state.recording) { controller.toggleRecording() }
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                LastMediaButton(controller, state.lastMedia, state.lastMediaIsVideo, enabled = !state.recording)
                FilledTonalIconButton({ controller.relock() }, Modifier.size(52.dp), enabled = state.cameraReady && !state.recording) {
                    Icon(Icons.Filled.Refresh, "Re-lock to the screen")
                }
            }
            if (!state.recording) Row(horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)) {
                ToggleButton(photoMode, { photoMode = true; prefs.photoMode = true },
                    shapes = ButtonGroupDefaults.connectedLeadingButtonShapes()) { Text("Photo", fontSize = 13.sp) }
                ToggleButton(!photoMode, { photoMode = false; prefs.photoMode = false },
                    shapes = ButtonGroupDefaults.connectedTrailingButtonShapes()) { Text("Video", fontSize = 13.sp) }
            }
        }
    }

    if (showPicker) RefreshPicker(presetName, hz, onDismiss = { showPicker = false }) { name, newHz ->
        showPicker = false
        presetName = name; hz = newHz
        controller.setRate(name, newHz)
    }
}

/** Rotate the camera buffer for a landscape TextureView (as in Google's Camera2Basic sample). */
private fun TextureView.fitLandscape() {
    val w = width.toFloat(); val h = height.toFloat()
    if (w == 0f || h == 0f) return
    val rotation = display?.rotation ?: android.view.Surface.ROTATION_90
    val m = android.graphics.Matrix()
    val viewRect = android.graphics.RectF(0f, 0f, w, h)
    val bufferRect = android.graphics.RectF(0f, 0f, 1080f, 1920f)
    val cx = viewRect.centerX(); val cy = viewRect.centerY()
    if (rotation == android.view.Surface.ROTATION_90 || rotation == android.view.Surface.ROTATION_270) {
        bufferRect.offset(cx - bufferRect.centerX(), cy - bufferRect.centerY())
        m.setRectToRect(viewRect, bufferRect, android.graphics.Matrix.ScaleToFit.FILL)
        val scale = maxOf(h / 1080f, w / 1920f)
        m.postScale(scale, scale, cx, cy)
        m.postRotate(90f * (rotation - 2), cx, cy)
    } else if (rotation == android.view.Surface.ROTATION_180) m.postRotate(180f, cx, cy)
    setTransform(m)
}

private fun fpsLabel(hz: Double, half: Boolean) = "${(if (half) hz / 2 else hz).roundToInt()} fps"

@Composable
private fun Viewfinder(controller: Controller, locked: Boolean, relocks: Int, ready: Boolean, photos: Int) {
    val flash = remember { Animatable(0f) }
    val view = LocalView.current
    LaunchedEffect(photos) {
        if (photos > 0) {
            view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
            flash.snapTo(0.85f); flash.animateTo(0f, tween(260))
        }
    }
    val power = remember { Animatable(0.004f) }
    val sweep = remember { Animatable(-1f) }
    val wobble = remember { Animatable(0f) }
    LaunchedEffect(ready) { if (ready) power.animateTo(1f, tween(380)) else power.snapTo(0.004f) }
    LaunchedEffect(locked) { if (locked) { sweep.snapTo(0f); sweep.animateTo(1f, tween(700, easing = LinearEasing)); sweep.snapTo(-1f) } }
    LaunchedEffect(relocks) {
        if (relocks > 0) wobble.animateTo(0f, keyframes {
            durationMillis = 700
            1.6f at 80; -1.3f at 200; 0.9f at 330; -0.5f at 460; 0.2f at 580
        })
    }
    Box(Modifier.fillMaxSize().graphicsLayer {
        scaleY = power.value
        rotationZ = wobble.value
        val s = 1f + kotlin.math.abs(wobble.value) * 0.012f
        scaleX = s
    }) {
        AndroidView(factory = { ctx ->
            TextureView(ctx).apply {
                surfaceTextureListener = object : TextureView.SurfaceTextureListener {
                    override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) { fitLandscape(); controller.start(this@apply, st) }
                    override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) { st.setDefaultBufferSize(1920, 1080); fitLandscape() }
                    override fun onSurfaceTextureDestroyed(st: SurfaceTexture): Boolean { controller.surfaceGone(); return true }
                    override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
                }
            }
        }, modifier = Modifier.fillMaxSize())
        if (flash.value > 0f) Box(Modifier.fillMaxSize().background(Color.White.copy(alpha = flash.value)))
        if (sweep.value >= 0f) Canvas(Modifier.fillMaxSize()) {
            val y = size.height * sweep.value
            val a = 1f - sweep.value * 0.6f
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, Color.White.copy(alpha = 0.35f * a), Color.Transparent),
                startY = y - 40f, endY = y + 40f), topLeft = Offset(0f, y - 40f), size = androidx.compose.ui.geometry.Size(size.width, 80f))
            drawLine(Color.White.copy(alpha = a), Offset(0f, y), Offset(size.width, y), strokeWidth = 4f)
        }
    }
}

@Composable
private fun StatusPill(recording: Boolean, seconds: Double, phase: Phase, hz: Double) {
    val locked = phase == Phase.Locked
    val bg by animateColorAsState(when {
        recording -> Bars.record
        locked -> Bars.locked
        phase == Phase.Failed -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    }, label = "pill")
    val fg = when {
        recording -> Color.White
        locked -> Bars.onLocked
        phase == Phase.Failed -> MaterialTheme.colorScheme.onErrorContainer
        else -> MaterialTheme.colorScheme.onSecondaryContainer
    }
    val radius by animateDpAsState(if (locked || recording) 20.dp else 12.dp, label = "pillShape")
    Row(Modifier.height(40.dp).clip(RoundedCornerShape(radius)).background(bg).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        AnimatedContent(Triple(recording, locked, phase == Phase.Failed), transitionSpec = { fadeIn() togetherWith fadeOut() }, label = "pillText") { (rec, lk, failed) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    rec -> {
                        Box(Modifier.size(10.dp).clip(CircleShape).background(Color.White))
                        val s = seconds.toInt()
                        Text("REC %02d:%02d".format(s / 60, s % 60), style = osd(fg, 15))
                    }
                    lk -> {
                        Icon(Icons.Filled.Lock, null, Modifier.size(18.dp), tint = fg)
                        Text("Locked", color = fg, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                        Text(Presets.label(hz).uppercase(), style = osd(fg, 14))
                    }
                    failed -> {
                        Icon(Icons.Filled.Warning, null, Modifier.size(18.dp), tint = fg)
                        Text("Not locked", color = fg, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    phase == Phase.Searching -> {
                        Text("Looking for a CRT", color = fg, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                    else -> {
                        LoadingIndicator(Modifier.size(22.dp), color = fg)
                        Text("Locking…", color = fg, fontWeight = FontWeight.Bold, fontSize = 15.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun BandChip(visible: Boolean) {
    Row(Modifier.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Bars.scrim).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Canvas(Modifier.size(16.dp)) {
            val c = if (visible) Color(0xFFFFB4AB) else Bars.yellow
            drawLine(c, Offset(1f, size.height / 2), Offset(size.width - 1f, size.height / 2), strokeWidth = 3f)
            drawLine(c.copy(alpha = 0.35f), Offset(1f, size.height * 0.2f), Offset(size.width - 1f, size.height * 0.2f), strokeWidth = 3f)
            drawLine(c.copy(alpha = 0.35f), Offset(1f, size.height * 0.8f), Offset(size.width - 1f, size.height * 0.8f), strokeWidth = 3f)
        }
        Text(if (visible) "Band showing, fixing…" else "Band hidden", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun RecordButton(recording: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(12_000, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    val inner by animateDpAsState(if (recording) 10.dp else 30.dp, label = "inner")
    val innerSize by animateDpAsState(if (recording) 32.dp else 52.dp, label = "innerSize")
    val cookie = MaterialShapes.Cookie9Sided.toShape()
    Box(Modifier.size(96.dp).graphicsLayer { alpha = if (enabled) 1f else 0.4f }
        .clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(88.dp).rotate(if (recording) angle else 0f).clip(cookie).background(MaterialTheme.colorScheme.primary))
        Box(Modifier.size(innerSize).clip(RoundedCornerShape(inner)).background(Bars.record))
    }
}

/** The newest photo or video; tap to open it in the phone's viewer. */
@Composable
private fun LastMediaButton(controller: Controller, uri: android.net.Uri?, isVideo: Boolean, enabled: Boolean) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var thumb by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }
    LaunchedEffect(uri) {
        thumb = if (uri == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try { ctx.contentResolver.loadThumbnail(uri, android.util.Size(160, 160), null).asImageBitmap() } catch (e: Exception) { null }
        }
    }
    Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh)
        .border(2.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
        .clickable(enabled = enabled && uri != null) { controller.openLastMedia(ctx) }, contentAlignment = Alignment.Center) {
        val t = thumb
        if (t != null) androidx.compose.foundation.Image(t, "Open the last ${if (isVideo) "video" else "photo"}",
            Modifier.fillMaxSize(), contentScale = androidx.compose.ui.layout.ContentScale.Crop)
        else Text("—", color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (t != null && isVideo) Box(Modifier.align(Alignment.BottomEnd).padding(4.dp).size(10.dp).clip(CircleShape).background(Bars.record))
    }
}

/** Manual focus (with autofocus-once) and moiré softening; changes apply without breaking the lock. */
@Composable
private fun FocusPanel(controller: Controller, focus: Float?, minFocus: Float, modifier: Modifier) {
    val prefs = controller.prefs
    var soften by remember { mutableFloatStateOf(prefs.soften) }
    // Slider position s maps to s² x the nearest focus, so far distances (where a CRT is) get most of the travel.
    var pos by remember(focus, minFocus) {
        mutableFloatStateOf(if (focus == null || minFocus <= 0f) 0f else kotlin.math.sqrt((focus / minFocus).coerceIn(0f, 1f)))
    }
    fun label(d: Float) = if (d < 0.05f) "∞" else if (1 / d >= 1) "%.1f m".format(1 / d) else "%.0f cm".format(100 / d)
    Column(modifier.width(300.dp).clip(RoundedCornerShape(24.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh.copy(alpha = 0.94f))
        .padding(horizontal = 16.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (minFocus > 0f) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Focus", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                Text(label(pos * pos * minFocus), style = osd(MaterialTheme.colorScheme.primary, 14))
                Spacer(Modifier.width(8.dp))
                FilledTonalButton({ controller.refocus() }, Modifier.height(36.dp)) { Text("Auto", fontSize = 13.sp) }
            }
            Slider(pos, { pos = it }, onValueChangeFinished = { controller.setManualFocus(pos * pos * minFocus) })
        } else Text("This camera has a fixed focus.", fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Moiré reduction", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text(if (soften <= 0.01f) "OFF" else "${(soften * 100).roundToInt()}%", style = osd(MaterialTheme.colorScheme.primary, 14))
        }
        Slider(soften, { soften = it }, onValueChangeFinished = { controller.setSoften(if (soften < 0.03f) 0f else soften) })
        Text("Softens focus a little so the screen's dot pattern can't clash with the camera. Touch and hold the picture to refocus.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun ShutterButton(enabled: Boolean, onClick: () -> Unit) {
    val cookie = MaterialShapes.Cookie9Sided.toShape()
    Box(Modifier.size(96.dp).graphicsLayer { alpha = if (enabled) 1f else 0.4f }
        .clickable(enabled = enabled, onClick = onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(88.dp).clip(cookie).background(MaterialTheme.colorScheme.primary))
        Box(Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface))
    }
}

@Composable
private fun CalibratingPanel(phase: Phase, progress: Float, drift: Double?, mix: String?) {
    val steps = listOf(
        "Finding the screen" to Phase.FindingScreen,
        "Measuring the drift" to Phase.MeasuringDrift,
        "Matching the timing" to Phase.MatchingTiming,
        "Hiding the band" to Phase.Hiding,
    )
    val order = Phase.entries
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Locking to your CRT", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
        Text("Hold still with the whole screen in view, on a plain bright picture. About 45 seconds; switch to your game once it's locked.",
            color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
        // The wave calms down as the drift gets smaller.
        val calm = drift?.let { (kotlin.math.abs(it) / 20.0).coerceIn(0.15, 1.0).toFloat() } ?: 1f
        LinearWavyProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(), amplitude = { calm })
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            steps.forEach { (label, p) ->
                val done = order.indexOf(phase) > order.indexOf(p)
                val active = phase == p || (p == Phase.FindingScreen && (phase == Phase.Starting || phase == Phase.Brightness))
                val bg = if (active) MaterialTheme.colorScheme.tertiaryContainer else MaterialTheme.colorScheme.surfaceContainer
                Row(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    when {
                        done -> Box(Modifier.size(24.dp).clip(CircleShape).background(Bars.locked), contentAlignment = Alignment.Center) {
                            Icon(Icons.Filled.Check, null, Modifier.size(16.dp), tint = Bars.onLocked)
                        }
                        active -> LoadingIndicator(Modifier.size(24.dp), color = MaterialTheme.colorScheme.tertiary)
                        else -> Box(Modifier.size(24.dp).border(2.dp, MaterialTheme.colorScheme.outlineVariant, CircleShape))
                    }
                    Text(label, Modifier.weight(1f), fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = if (active) MaterialTheme.colorScheme.onTertiaryContainer else MaterialTheme.colorScheme.onSurface)
                    if (active && p == Phase.MatchingTiming && mix != null) Text(mix, fontFamily = Mono, fontSize = 13.sp)
                }
            }
        }
    }
}

@Composable
private fun ErrorPanel(message: String, retry: (() -> Unit)?, retryLabel: String = "Try again") {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Warning, null, tint = MaterialTheme.colorScheme.error)
            Text(message, style = MaterialTheme.typography.bodyMedium)
        }
        if (retry != null) Button(retry, Modifier.align(Alignment.End)) { Text(retryLabel) }
    }
}

@Composable
private fun ManualBandSlider(move: (Double) -> Unit) {
    var value by remember { mutableFloatStateOf(0.5f) }
    Column(Modifier.fillMaxWidth()) {
        Text("Band position", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(value, { v -> move((v - value).toDouble()); value = v })
    }
}

// ---------- How to use ----------

@Composable
private fun HelpSheet(onDismiss: () -> Unit) {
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
private fun RefreshPicker(currentName: String, currentHz: Double, onDismiss: () -> Unit, onPick: (String, Double) -> Unit) {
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
private fun Section(title: String) {
    Text(title, Modifier.padding(start = 8.dp, top = 18.dp, bottom = 6.dp), color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold, fontSize = 14.sp)
}

private fun rowShape(top: Boolean, bottom: Boolean) = RoundedCornerShape(
    topStart = if (top) 20.dp else 4.dp, topEnd = if (top) 20.dp else 4.dp,
    bottomStart = if (bottom) 20.dp else 4.dp, bottomEnd = if (bottom) 20.dp else 4.dp)

@Composable
private fun SwitchRow(title: String, sub: String, checked: Boolean, top: Boolean = false, bottom: Boolean = false, onChange: (Boolean) -> Unit) {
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
private fun InfoRow(title: String, value: String, top: Boolean = false, bottom: Boolean = false) {
    Row(Modifier.fillMaxWidth().clip(rowShape(top, bottom)).background(MaterialTheme.colorScheme.surfaceContainer).padding(16.dp)) {
        Text(title, Modifier.weight(1f))
        Text(value, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 14.sp)
    }
}

// ---------- Icon and glyphs ----------

/** App icon option A: a small CRT TV showing color bars, with one bright beam line. */
@Composable
fun TvIcon(modifier: Modifier) {
    Canvas(modifier) {
        val u = size.minDimension / 100f
        fun r(x: Float, y: Float, w: Float, h: Float, rad: Float, c: Color) =
            drawRoundRect(c, Offset(x * u, y * u), androidx.compose.ui.geometry.Size(w * u, h * u), androidx.compose.ui.geometry.CornerRadius(rad * u))
        r(0f, 0f, 100f, 100f, 30f, Color(0xFF17202A))
        r(21f, 78f, 11f, 5f, 2f, Color(0xFFBDB5A4)); r(68f, 78f, 11f, 5f, 2f, Color(0xFFBDB5A4))
        r(10f, 20f, 80f, 60f, 13f, Color(0xFFECE6D8))
        r(14.5f, 24.5f, 57f, 51f, 9f, Color(0xFF1A1B1E))
        val screen = Path().apply {
            moveTo(21f * u, 28.5f * u); quadraticTo(43f * u, 26.5f * u, 65f * u, 28.5f * u)
            quadraticTo(68.5f * u, 29f * u, 68.5f * u, 32f * u); quadraticTo(70f * u, 50f * u, 68.5f * u, 68f * u)
            quadraticTo(68.5f * u, 71f * u, 65f * u, 71.5f * u); quadraticTo(43f * u, 73.5f * u, 21f * u, 71.5f * u)
            quadraticTo(17.5f * u, 71f * u, 17.5f * u, 68f * u); quadraticTo(16f * u, 50f * u, 17.5f * u, 32f * u)
            quadraticTo(17.5f * u, 29f * u, 21f * u, 28.5f * u); close()
        }
        clipPath(screen) {
            val w = 54f / 7
            Bars.bars.forEachIndexed { i, c -> drawRect(c, Offset((16f + i * w) * u, 26f * u), androidx.compose.ui.geometry.Size((w + 0.2f) * u, 48f * u)) }
            drawRect(Color.White.copy(alpha = 0.5f), Offset(16f * u, 47.6f * u), androidx.compose.ui.geometry.Size(54f * u, 5f * u))
            drawRect(Color.White, Offset(16f * u, 48.8f * u), androidx.compose.ui.geometry.Size(54f * u, 2.4f * u))
        }
        drawCircle(Color(0xFF2A2B2F), 4.4f * u, Offset(80.5f * u, 35f * u))
        drawCircle(Color(0xFF2A2B2F), 3.2f * u, Offset(80.5f * u, 47.5f * u))
        for (y in listOf(58f, 62f, 66f, 70f)) drawLine(Color(0xFFBDB5A4), Offset(76f * u, y * u), Offset(85f * u, y * u), 1.6f * u)
    }
}

private fun glyph(name: String, d: String) = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
    .addPath(PathParser().parsePathString(d).toNodes(), fill = androidx.compose.ui.graphics.SolidColor(Color.Black)).build()

private val Mic = glyph("mic", "M12 14a3 3 0 0 0 3-3V5a3 3 0 0 0-6 0v6a3 3 0 0 0 3 3zM17 11a5 5 0 0 1-10 0H5a7 7 0 0 0 6 6.92V21h2v-3.08A7 7 0 0 0 19 11z")
private val MicOff = glyph("micOff", "M19 11h-2a5 5 0 0 1-.6 2.4l1.5 1.5A7 7 0 0 0 19 11zM15 11V5a3 3 0 0 0-5.9-.8L15 10.1zM4.3 3 3 4.3l6 6V11a3 3 0 0 0 4.4 2.6l1.6 1.6A5 5 0 0 1 7 11H5a7 7 0 0 0 6 6.9V21h2v-3.1a7 7 0 0 0 3.5-1.4l3.2 3.2 1.3-1.3z")
