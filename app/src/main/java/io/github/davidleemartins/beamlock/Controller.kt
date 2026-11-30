package io.github.davidleemartins.beamlock

import android.content.ContentValues
import android.content.Context
import android.graphics.SurfaceTexture
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.Log
import android.view.TextureView
import io.github.davidleemartins.beamlock.camera.HsCamera
import io.github.davidleemartins.beamlock.camera.VideoPipeline
import io.github.davidleemartins.beamlock.sync.Phase
import io.github.davidleemartins.beamlock.sync.Presets
import io.github.davidleemartins.beamlock.sync.SyncEngine
import io.github.davidleemartins.beamlock.sync.SyncStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** User settings, kept in SharedPreferences. */
class Prefs(context: Context) {
    private val p = context.getSharedPreferences("beamlock", Context.MODE_PRIVATE)
    var alphaSeen: Boolean
        get() = p.getBoolean("alphaSeen", false)
        set(v) = p.edit().putBoolean("alphaSeen", v).apply()
    var hz: Double
        get() = p.getFloat("hz", Presets.all[0].hz.toFloat()).toDouble()
        set(v) = p.edit().putFloat("hz", v.toFloat()).apply()
    var presetName: String
        get() = p.getString("preset", Presets.all[0].name)!!
        set(v) = p.edit().putString("preset", v).apply()
    var halfRate: Boolean
        get() = p.getBoolean("halfRate", false)
        set(v) = p.edit().putBoolean("halfRate", v).apply()
    var muted: Boolean
        get() = p.getBoolean("muted", false)
        set(v) = p.edit().putBoolean("muted", v).apply()
    var manualSlider: Boolean
        get() = p.getBoolean("manualSlider", false)
        set(v) = p.edit().putBoolean("manualSlider", v).apply()
    var photoMode: Boolean
        get() = p.getBoolean("photoMode", false)
        set(v) = p.edit().putBoolean("photoMode", v).apply()
    /** Moiré reduction: 0 = sharp (autofocus), 1 = most softened. */
    var soften: Float
        get() = p.getFloat("soften", 0f)
        set(v) = p.edit().putFloat("soften", v).apply()
    /** "v|uri" or "p|uri" of the newest saved clip or photo. */
    var lastMedia: String?
        get() = p.getString("lastMedia", null)
        set(v) = p.edit().putString("lastMedia", v).apply()
    var quality: String
        get() = p.getString("quality", Quality.High.name)!!
        set(v) = p.edit().putString("quality", v).apply()
    var wallpaperColors: Boolean
        get() = p.getBoolean("wallpaperColors", false)
        set(v) = p.edit().putBoolean("wallpaperColors", v).apply()
}

/** Video bitrate choices (H.264 1080p). */
enum class Quality(val label: String, val bitrate: Int, val about: String) {
    Standard("Standard", 16_000_000, "16 Mbps · about 120 MB a minute"),
    High("High", 24_000_000, "24 Mbps · about 180 MB a minute"),
    Max("Maximum", 40_000_000, "40 Mbps · about 300 MB a minute");
    companion object { fun of(name: String) = entries.firstOrNull { it.name == name } ?: High }
}

data class UiState(
    val cameraError: String? = null,
    val cameraReady: Boolean = false,
    val sync: SyncStatus = SyncStatus(),
    val recording: Boolean = false,
    val recordedSeconds: Double = 0.0,
    val message: String? = null,
    /** Bumped on every re-lock, for the degauss wobble. */
    val relocks: Int = 0,
    /** Bumped on every photo, for the shutter flash. */
    val photos: Int = 0,
    /** The newest Beamlock photo or video, for the thumbnail button. */
    val lastMedia: Uri? = null,
    val lastMediaIsVideo: Boolean = true,
    /** Locked focus (diopters, before softening) and the nearest the lens can focus. */
    val focusDiopters: Float? = null,
    val minFocusDiopters: Float = 0f,
)

/**
 * Owns the camera, the encoder and the sync engine for the life of the camera
 * screen. All public methods are called on the main thread.
 */
class Controller(private val context: Context, private val scope: CoroutineScope, val prefs: Prefs) {
    private val _state = MutableStateFlow(UiState())
    val state: StateFlow<UiState> = _state

    private var camera: HsCamera? = null
    private var pipeline: VideoPipeline? = null
    private var engine: SyncEngine? = null
    private var syncJob: Job? = null
    private var tickJob: Job? = null
    private var statusJob: Job? = null
    private var view: TextureView? = null
    private var file: Pair<Uri, ParcelFileDescriptor>? = null

    val versionName: String = try {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName ?: "?"
    } catch (e: Exception) { "?" }


    /** Find the newest photo or video Beamlock saved (our own MediaStore items need no permission). */
    fun loadLastMedia() {
        scope.launch(Dispatchers.IO) {
            fun newest(collection: Uri, path: String): Pair<Uri, Long>? = try {
                context.contentResolver.query(collection, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DATE_ADDED),
                    "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$path%"),
                    "${MediaStore.MediaColumns.DATE_ADDED} DESC")?.use { c ->
                    if (c.moveToFirst()) android.content.ContentUris.withAppendedId(collection, c.getLong(0)) to c.getLong(1) else null
                }
            } catch (e: Exception) { null }
            val v = newest(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "Movies/Beamlock")
            val p = newest(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), "Pictures/Beamlock")
            val pick = listOfNotNull(v?.let { Triple(it.first, it.second, true) }, p?.let { Triple(it.first, it.second, false) })
                .maxByOrNull { it.second } ?: prefs.lastMedia?.let { saved ->
                    val uri = Uri.parse(saved.substringAfter('|'))
                    val exists = try { context.contentResolver.openFileDescriptor(uri, "r")?.use { true } ?: false } catch (e: Exception) { false }
                    if (exists) Triple(uri, 0L, saved.startsWith("v|")) else null
                } ?: return@launch
            _state.update { it.copy(lastMedia = pick.first, lastMediaIsVideo = pick.third) }
        }
    }

    /** Open the newest photo or video in the phone's viewer. */
    fun openLastMedia(activity: android.content.Context) {
        val uri = _state.value.lastMedia ?: return
        val view = android.content.Intent(android.content.Intent.ACTION_VIEW).apply {
            setDataAndType(uri, if (_state.value.lastMediaIsVideo) "video/mp4" else "image/jpeg")
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try { activity.startActivity(view) } catch (e: Exception) { say("No app found to open it.") }
    }

    private var starting = false
    /** True between the activity's onStart and onStop. */
    private var visible = true

    fun start(textureView: TextureView, texture: SurfaceTexture) {
        view = textureView
        if (camera != null || starting || !visible) return
        starting = true
        loadLastMedia()
        scope.launch {
            try {
                val cam = withContext(Dispatchers.Default) { HsCamera(context) }
                val pipe = VideoPipeline(cam.size.width, cam.size.height, bitrate = Quality.of(prefs.quality).bitrate)
                camera = cam; pipeline = pipe
                cam.onLost = { why ->
                    scope.launch {
                        log("camera lost ($why)")
                        if (camera === cam) { stop(); if (visible) { delay(500); resume() } }
                    }
                }
                cam.open(texture, pipe.inputSurface)
                log("camera ${cam.cameraId}: iso ${cam.isoRange}, sensor ${cam.sensorOrientation} deg, realtime ts ${cam.realtimeTimestamps}")
                val e = SyncEngine(cam, { view?.let { v -> if (v.isAvailable) v.getBitmap(v.width / 4, v.height / 4) else null } }, ::log)
                engine = e
                _state.update { it.copy(cameraReady = true, cameraError = null) }
                statusJob = scope.launch {
                    var wasLocked = false
                    e.status.collect { s ->
                        _state.update { it.copy(sync = s) }
                        val locked = s.phase == Phase.Locked
                        // Freeze focus where autofocus settled, so it can't hunt while recording.
                        if (locked && !wasLocked) { baseFocus = cam.lastFocus; applySoften() }
                        wasLocked = locked
                    }
                }
                relock(first = true)
            } catch (e: Exception) {
                Log.e("Controller", "start", e)
                _state.update { it.copy(cameraError = e.message ?: e.toString()) }
                stop()
            } finally {
                starting = false
            }
        }
    }

    /** Activity came back to the foreground: reopen the camera if the preview is still there. */
    fun resume() {
        visible = true
        val v = view ?: return
        val st = v.surfaceTexture
        if (camera == null && v.isAvailable && st != null) start(v, st)
    }

    /** Activity went to the background (e.g. to view a clip): release the camera. */
    fun pause() {
        visible = false
        stop()
    }

    /** The preview surface itself is gone. */
    fun surfaceGone() {
        stop()
        view = null
    }

    /** New video quality: restart the camera (and encoder) unless recording. */
    fun setQuality(q: Quality) {
        prefs.quality = q.name
        if (_state.value.recording || camera == null) return
        stop()
        scope.launch { delay(400); resume() }
    }

    /** Volume keys: take a photo or start/stop recording. Returns true if handled. */
    fun shutter(): Boolean {
        if (!_state.value.cameraReady) return false
        if (prefs.photoMode) takePhoto() else toggleRecording()
        return true
    }

    /**
     * Start locking. Normally Beamlock first waits for the user to tap Ready (after it
     * sees a CRT), so changing a setting never starts a lock by surprise; the Re-lock
     * button passes [first] = false and starts straight away.
     */
    fun relock(first: Boolean = false) {
        val e = engine ?: return
        if (_state.value.recording) return
        syncJob?.cancel()
        if (!first) _state.update { it.copy(relocks = it.relocks + 1) }
        log("lock: ${prefs.presetName} ${prefs.hz} Hz, half rate ${prefs.halfRate}, wait for CRT $first")
        syncJob = scope.launch {
            // run() only returns if locking failed; try once more on our own, then wait for the user.
            e.run(prefs.hz, prefs.halfRate, waitForCrt = first)
            say("Couldn't lock (${e.status.value.error}). Trying again…")
            delay(2000)
            e.run(prefs.hz, prefs.halfRate, waitForCrt = false)
        }
    }

    /** Skip waiting for a CRT. */
    fun lockNow() = engine?.lockNow()

    fun setRate(name: String, hz: Double) {
        prefs.presetName = name; prefs.hz = hz
        relock(first = true)
    }

    fun setHalfRate(half: Boolean) {
        if (prefs.halfRate == half) return
        prefs.halfRate = half
        relock(first = true)
    }

    fun moveBand(fraction: Double) = engine?.manualMove(fraction)

    private var baseFocus: Float? = null

    /** Soften focus slightly so the CRT's dot pattern can't beat against the sensor. */
    fun setSoften(v: Float) {
        prefs.soften = v
        if (_state.value.sync.phase == Phase.Locked) applySoften()
    }

    /** Run autofocus once (about 1.5 s), then lock focus there. */
    fun refocus() {
        val e = engine ?: return
        val cam = camera ?: return
        scope.launch {
            e.setFocus(null)
            say("Focusing…")
            // Wait for autofocus to settle (up to 4 s) rather than locking mid-hunt.
            delay(400)
            val until = android.os.SystemClock.uptimeMillis() + 4000
            var settled = 0
            while (android.os.SystemClock.uptimeMillis() < until && settled < 3) {
                val st = cam.afState
                settled = if (st == android.hardware.camera2.CameraMetadata.CONTROL_AF_STATE_PASSIVE_FOCUSED ||
                    st == android.hardware.camera2.CameraMetadata.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                    st == android.hardware.camera2.CameraMetadata.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED) settled + 1 else 0
                delay(150)
            }
            log("refocus: af state ${cam.afState}, focus ${cam.lastFocus}")
            baseFocus = cam.lastFocus
            applySoften()
            say("Focus locked")
        }
    }

    /** Manual focus in diopters (0 = infinity). */
    fun setManualFocus(diopters: Float) {
        baseFocus = diopters
        applySoften()
    }

    private fun applySoften() {
        val e = engine ?: return
        val cam = camera ?: return
        val v = prefs.soften
        val base = baseFocus ?: cam.lastFocus
        _state.update { it.copy(focusDiopters = base, minFocusDiopters = cam.minFocusDiopters) }
        val target = when {
            base == null || cam.minFocusDiopters <= 0f -> null       // no manual focus: leave autofocus
            else -> (base + v * 1.0f).coerceAtMost(cam.minFocusDiopters) // locked, softened up to 1 diopter nearer
        }
        scope.launch { e.setFocus(target) }
    }

    fun toggleRecording() {
        if (_state.value.recording) stopRecording() else startRecording()
    }

    private fun startRecording() {
        val pipe = pipeline ?: return
        val cam = camera ?: return
        val sync = _state.value.sync
        if (sync.phase != Phase.Locked) { say("Wait for the lock first."); return }
        val period = (sync.periodNs ?: (1e9 / sync.hz)) * (if (prefs.halfRate) 2 else 1)
        val name = "Beamlock_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date()) + ".mp4"
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/Beamlock")
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: return say("Couldn't create the video file.")
        val pfd = resolver.openFileDescriptor(uri, "rw") ?: return say("Couldn't open the video file.")
        // The app runs in landscape (display rotation 90).
        val hint = (cam.sensorOrientation - 90 + 360) % 360
        scope.launch {
            val err = withContext(Dispatchers.IO) {
                log("record: period %.1f ns, hint $hint, audio ${!prefs.muted}".format(period))
            pipe.startRecording(pfd.fileDescriptor, hint, period, !prefs.muted, cam.realtimeTimestamps)
            }
            if (err != null) {
                pfd.close(); resolver.delete(uri, null, null); say(err); return@launch
            }
            file = uri to pfd
            _state.update { it.copy(recording = true, recordedSeconds = 0.0) }
            tickJob = scope.launch {
                while (true) { delay(250); _state.update { it.copy(recordedSeconds = pipe.recordedSeconds) } }
            }
        }
    }

    private fun stopRecording() {
        val pipe = pipeline ?: return
        val (uri, pfd) = file ?: return
        file = null
        tickJob?.cancel()
        _state.update { it.copy(recording = false) }
        scope.launch {
            val frames = withContext(Dispatchers.IO) { pipe.stopRecording() }
            pfd.close()
            val resolver = context.contentResolver
            if (frames > 0) {
                resolver.update(uri, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                _state.update { it.copy(lastMedia = uri, lastMediaIsVideo = true) }
                prefs.lastMedia = "v|$uri"
                say("Saved to Movies/Beamlock")
            } else {
                resolver.delete(uri, null, null)
                say("Nothing was recorded.")
            }
        }
    }

    /**
     * Save the current frame as a photo. With the band hidden, one frame at the sync
     * exposure shows the whole screen evenly. For now this is the 1080p preview frame.
     */
    fun takePhoto() {
        val v = view ?: return
        if (_state.value.sync.phase != Phase.Locked) { say("Wait for the lock first."); return }
        // TextureView.getBitmap() returns the camera picture without the view's landscape
        // transform (the phone's natural, portrait way up), so grab it portrait and turn it.
        val bmp = v.getBitmap(1080, 1920) ?: return say("Couldn't grab the picture.")
        val deg = 270
        _state.update { it.copy(photos = it.photos + 1) }
        scope.launch(Dispatchers.IO) {
            val upright = if (deg == 0) bmp else android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height,
                android.graphics.Matrix().apply { postRotate(deg.toFloat()) }, true).also { bmp.recycle() }
            val name = "Beamlock_" + SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date()) + ".jpg"
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Beamlock")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val resolver = context.contentResolver
            val uri = resolver.insert(MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            val ok = uri != null && try {
                resolver.openOutputStream(uri)?.use { upright.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) } == true
            } catch (e: Exception) { false }
            upright.recycle()
            if (ok) {
                resolver.update(uri!!, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
                _state.update { it.copy(lastMedia = uri, lastMediaIsVideo = false) }
                prefs.lastMedia = "p|$uri"
            }
            else if (uri != null) resolver.delete(uri, null, null)
            withContext(Dispatchers.Main) { say(if (ok) "Photo saved to Pictures/Beamlock" else "Couldn't save the photo.") }
        }
    }

    private val logText = StringBuilder()
    private val t0 = android.os.SystemClock.uptimeMillis()

    /** Add a line to the diagnostic log (kept in memory, shared from Settings). */
    fun log(line: String) {
        synchronized(logText) {
            logText.append("%8.2f  ".format((android.os.SystemClock.uptimeMillis() - t0) / 1000.0)).append(line).append('\n')
            if (logText.length > 200_000) logText.delete(0, 50_000)
        }
    }

    fun logReport(): String = synchronized(logText) {
        "Beamlock $versionName on ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE}\n" +
            "rate ${prefs.presetName} ${prefs.hz} Hz, half rate ${prefs.halfRate}\n\n" + logText
    }

    private fun say(msg: String) = _state.update { it.copy(message = msg) }
    fun messageShown() = _state.update { it.copy(message = null) }

    /** Release everything (screen closed or app in background). */
    fun stop() {
        syncJob?.cancel(); syncJob = null
        tickJob?.cancel()
        statusJob?.cancel()
        engine = null
        val p = pipeline
        val f = file
        file = null
        pipeline = null
        camera?.close(); camera = null
        // Finish any recording and free the encoder off the main thread; the activity's
        // scope may already be gone.
        Thread {
            if (p != null && f != null) {
                val frames = p.stopRecording()
                f.second.close()
                val resolver = context.contentResolver
                if (frames > 0) resolver.update(f.first, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null)
                else resolver.delete(f.first, null, null)
            }
            Thread.sleep(300)
            p?.release()
        }.start()
        _state.update { it.copy(cameraReady = false, recording = false, sync = SyncStatus()) }
    }
}
