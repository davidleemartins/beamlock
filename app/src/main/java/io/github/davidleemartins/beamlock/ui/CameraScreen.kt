package io.github.davidleemartins.beamlock.ui

import android.graphics.SurfaceTexture
import android.view.HapticFeedbackConstants
import android.view.TextureView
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
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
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
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import io.github.davidleemartins.beamlock.Controller
import io.github.davidleemartins.beamlock.sync.Phase
import io.github.davidleemartins.beamlock.sync.Presets
import kotlin.math.roundToInt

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
                        Text("?", Modifier.semantics { contentDescription = "How to use Beamlock" }, fontWeight = FontWeight.Bold, fontSize = 20.sp)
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
internal fun TextureView.fitLandscape() {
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

/** True when the user turned on "Remove animations" (animator duration scale 0). */
@Composable
internal fun reduceMotion(): Boolean {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    return remember { android.provider.Settings.Global.getFloat(ctx.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f }
}

internal fun fpsLabel(hz: Double, half: Boolean) = "${(if (half) hz / 2 else hz).roundToInt()} fps"

@Composable
internal fun Viewfinder(controller: Controller, locked: Boolean, relocks: Int, ready: Boolean, photos: Int) {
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
    // With "Remove animations" on, skip the power-on, lock sweep and degauss wobble.
    val still = reduceMotion()
    LaunchedEffect(ready) { if (ready) { if (still) power.snapTo(1f) else power.animateTo(1f, tween(380)) } else power.snapTo(0.004f) }
    LaunchedEffect(locked) { if (locked && !still) { sweep.snapTo(0f); sweep.animateTo(1f, tween(700, easing = LinearEasing)); sweep.snapTo(-1f) } }
    LaunchedEffect(relocks) {
        if (relocks > 0 && !still) wobble.animateTo(0f, keyframes {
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
internal fun StatusPill(recording: Boolean, seconds: Double, phase: Phase, hz: Double) {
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
    // Read status changes aloud with TalkBack (Locking…, Locked, Not locked).
    Row(Modifier.height(40.dp).clip(RoundedCornerShape(radius)).background(bg).padding(horizontal = 14.dp)
        .semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite },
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
internal fun BandChip(visible: Boolean) {
    Row(Modifier.semantics(mergeDescendants = true) { liveRegion = LiveRegionMode.Polite }.height(32.dp).clip(RoundedCornerShape(16.dp)).background(Bars.scrim).padding(horizontal = 12.dp),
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
internal fun RecordButton(recording: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val still = reduceMotion()
    val spin = rememberInfiniteTransition(label = "spin")
    val angle by spin.animateFloat(0f, 360f, infiniteRepeatable(tween(12_000, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    val inner by animateDpAsState(if (recording) 10.dp else 30.dp, label = "inner")
    val innerSize by animateDpAsState(if (recording) 32.dp else 52.dp, label = "innerSize")
    val cookie = MaterialShapes.Cookie9Sided.toShape()
    Box(Modifier.size(96.dp).graphicsLayer { alpha = if (enabled) 1f else 0.4f }
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = if (recording) "stop recording" else "start recording", onClick = onClick)
        .semantics { contentDescription = if (recording) "Stop recording" else "Record" }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(88.dp).rotate(if (recording && !still) angle else 0f).clip(cookie).background(MaterialTheme.colorScheme.primary))
        Box(Modifier.size(innerSize).clip(RoundedCornerShape(inner)).background(Bars.record))
    }
}

/** The newest photo or video; tap to open it in the phone's viewer. */
@Composable
internal fun LastMediaButton(controller: Controller, uri: android.net.Uri?, isVideo: Boolean, enabled: Boolean) {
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
        else Text("—", Modifier.semantics { contentDescription = "No photos or videos yet" }, color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (t != null && isVideo) Box(Modifier.align(Alignment.BottomEnd).padding(4.dp).size(10.dp).clip(CircleShape).background(Bars.record))
    }
}

/** Manual focus (with autofocus-once) and moiré softening; changes apply without breaking the lock. */
@Composable
internal fun FocusPanel(controller: Controller, focus: Float?, minFocus: Float, modifier: Modifier) {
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
            Slider(pos, { pos = it }, Modifier.semantics { contentDescription = "Focus distance" },
                onValueChangeFinished = { controller.setManualFocus(pos * pos * minFocus) })
        } else Text("This camera has a fixed focus.", fontSize = 13.sp)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Moiré reduction", Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
            Text(if (soften <= 0.01f) "OFF" else "${(soften * 100).roundToInt()}%", style = osd(MaterialTheme.colorScheme.primary, 14))
        }
        Slider(soften, { soften = it }, Modifier.semantics { contentDescription = "Moiré reduction" },
            onValueChangeFinished = { controller.setSoften(if (soften < 0.03f) 0f else soften) })
        Text("Softens focus a little so the screen's dot pattern can't clash with the camera. Touch and hold the picture to refocus.",
            fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
internal fun ShutterButton(enabled: Boolean, onClick: () -> Unit) {
    val cookie = MaterialShapes.Cookie9Sided.toShape()
    Box(Modifier.size(96.dp).graphicsLayer { alpha = if (enabled) 1f else 0.4f }
        .clickable(enabled = enabled, role = Role.Button, onClickLabel = "take a photo", onClick = onClick)
        .semantics { contentDescription = "Take photo" }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(88.dp).clip(cookie).background(MaterialTheme.colorScheme.primary))
        Box(Modifier.size(56.dp).clip(CircleShape).background(MaterialTheme.colorScheme.onSurface))
    }
}

@Composable
internal fun CalibratingPanel(phase: Phase, progress: Float, drift: Double?, mix: String?) {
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
                Row(Modifier.fillMaxWidth().height(36.dp).clip(RoundedCornerShape(6.dp)).background(bg).padding(horizontal = 12.dp)
                    .semantics(mergeDescendants = true) { stateDescription = if (done) "done" else if (active) "in progress" else "waiting" },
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
internal fun ErrorPanel(message: String, retry: (() -> Unit)?, retryLabel: String = "Try again") {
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
internal fun ManualBandSlider(move: (Double) -> Unit) {
    var value by remember { mutableFloatStateOf(0.5f) }
    Column(Modifier.fillMaxWidth()) {
        Text("Band position", fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Slider(value, { v -> move((v - value).toDouble()); value = v }, Modifier.semantics { contentDescription = "Band position" })
    }
}
