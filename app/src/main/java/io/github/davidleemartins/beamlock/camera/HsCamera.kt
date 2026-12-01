package io.github.davidleemartins.beamlock.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.SurfaceTexture
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraConstrainedHighSpeedCaptureSession
import android.hardware.camera2.CameraDevice
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureFailure
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.TotalCaptureResult
import android.hardware.camera2.params.OutputConfiguration
import android.hardware.camera2.params.SessionConfiguration
import android.os.Handler
import android.os.HandlerThread
import android.util.Range
import android.util.Size
import android.view.Surface
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.Executor
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * The camera in constrained high-speed mode, fixed at [120,120] fps, with manual
 * exposure, frame duration and ISO. This is the mode crt-probe proved on the
 * Fairphone 6: every frame is real, frame durations follow the request, and
 * one-off "nudge" bursts shift the phase without visible glitches.
 *
 * Frames go to the preview and to a video encoder surface. The encoder runs the
 * whole time; it only writes to a file while recording.
 */
class HsCamera(context: Context) {

    class Unsupported(message: String) : Exception(message)

    data class Shot(
        /** Frame duration per batch, cycled by the repeating burst. */
        val frameDurationsNs: List<Long>,
        val exposureNs: Long,
        val iso: Int,
        val awbLock: Boolean,
        /** Manual focus in diopters; null keeps autofocus. */
        val focusDiopters: Float? = null,
    )

    private val manager = context.getSystemService(CameraManager::class.java)
    private val fps = Range(120, 120)

    val cameraId: String
    val characteristics: CameraCharacteristics
    val size = Size(1920, 1080)
    val isoRange: IntRange
    val sensorOrientation: Int
    /** True when sensor timestamps share the clock of SystemClock.elapsedRealtimeNanos(). */
    val realtimeTimestamps: Boolean

    private val thread = HandlerThread("camera").also { it.start() }
    val handler = Handler(thread.looper)
    private val executor = Executor { handler.post(it) }

    private var device: CameraDevice? = null
    /** Called (camera thread) if the camera is lost after opening, e.g. the system takes it while we're in the background. */
    @Volatile var onLost: ((String) -> Unit)? = null
    private var session: CameraConstrainedHighSpeedCaptureSession? = null
    private var preview: Surface? = null
    private var encoder: Surface? = null
    @Volatile var shot: Shot? = null
        private set
    @Volatile var frames = 0L
        private set
    @Volatile var failures = 0L
        private set
    /** Recent frame timestamps (ns), for the camera check. */
    private val timestamps = ArrayDeque<Long>()
    fun timestampsSnapshot(): List<Long> = synchronized(timestamps) { timestamps.toList() }
    fun clearTimestamps() = synchronized(timestamps) { timestamps.clear() }

    /** Frame duration the camera reports for the latest frame (ns). */
    @Volatile var lastFrameDuration: Long? = null
        private set

    /** Autofocus state of the latest frame (CaptureResult.CONTROL_AF_STATE). */
    @Volatile var afState: Int? = null
        private set
    /** Focus distance (diopters) of the latest frame. */
    @Volatile var lastFocus: Float? = null
        private set
    val minFocusDiopters: Float

    init {
        val id = manager.cameraIdList.firstOrNull { id ->
            val c = manager.getCameraCharacteristics(id)
            c.get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_BACK &&
                c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
                    ?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO) == true &&
                c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
                    ?.highSpeedVideoSizes?.contains(size) == true
        } ?: throw Unsupported("This phone's back camera has no 1080p high-speed video mode. Beamlock needs it for now.")
        cameraId = id
        characteristics = manager.getCameraCharacteristics(id)
        val ranges = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
            .getHighSpeedVideoFpsRangesFor(size)
        if (ranges.none { it == fps }) throw Unsupported("This phone has no fixed 120 fps high-speed mode at 1080p.")
        val iso = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE) ?: Range(100, 1600)
        isoRange = iso.lower..iso.upper
        sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 90
        minFocusDiopters = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        realtimeTimestamps = characteristics.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) ==
            CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME
    }

    /** Nudges in flight: tag -> (frames still to complete, completion). */
    private val nudges = HashMap<Any, Pair<IntArray, kotlinx.coroutines.CompletableDeferred<Unit>>>()

    private val callback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            frames++
            result.get(android.hardware.camera2.CaptureResult.SENSOR_TIMESTAMP)?.let { ts ->
                synchronized(timestamps) { timestamps.addLast(ts); if (timestamps.size > 600) timestamps.removeFirst() }
            }
            r.tag?.let { tag ->
                nudges[tag]?.let { (left, done) -> if (--left[0] <= 0) { nudges.remove(tag); done.complete(Unit) } }
            }
            result.get(android.hardware.camera2.CaptureResult.LENS_FOCUS_DISTANCE)?.let { lastFocus = it }
            afState = result.get(android.hardware.camera2.CaptureResult.CONTROL_AF_STATE)
            result.get(android.hardware.camera2.CaptureResult.SENSOR_FRAME_DURATION)?.let { lastFrameDuration = it }
        }
        override fun onCaptureFailed(s: CameraCaptureSession, r: CaptureRequest, f: CaptureFailure) { failures++ }
    }

    private suspend fun <T> onCamera(block: () -> T): T = suspendCancellableCoroutine { c ->
        handler.post {
            try { c.resume(block()) } catch (e: Exception) { c.resumeWithException(e) }
        }
    }

    /** Open the camera and the high-speed session. */
    @SuppressLint("MissingPermission") // The activity asks first.
    suspend fun open(previewTexture: SurfaceTexture, encoderSurface: Surface) {
        previewTexture.setDefaultBufferSize(size.width, size.height)
        val p = Surface(previewTexture)
        preview = p
        encoder = encoderSurface
        val d = suspendCancellableCoroutine { c ->
            manager.openCamera(cameraId, executor, object : CameraDevice.StateCallback() {
                override fun onOpened(d: CameraDevice) { device = d; if (c.isActive) c.resume(d) }
                override fun onDisconnected(d: CameraDevice) {
                    d.close(); device = null
                    if (c.isActive) c.resumeWithException(IllegalStateException("The camera was taken by another app."))
                    else onLost?.invoke("disconnected")
                }
                override fun onError(d: CameraDevice, error: Int) {
                    d.close(); device = null
                    if (c.isActive) c.resumeWithException(IllegalStateException("Camera error $error."))
                    else onLost?.invoke("error $error")
                }
            })
        }
        session = suspendCancellableCoroutine { c ->
            val outputs = listOf(OutputConfiguration(p), OutputConfiguration(encoderSurface))
            val config = SessionConfiguration(
                SessionConfiguration.SESSION_HIGH_SPEED, outputs, executor,
                object : CameraCaptureSession.StateCallback() {
                    override fun onConfigured(s: CameraCaptureSession) {
                        val hs = s as? CameraConstrainedHighSpeedCaptureSession
                        if (hs == null) { s.close(); c.resumeWithException(Unsupported("Not a high-speed session.")) }
                        else c.resume(hs)
                    }
                    override fun onConfigureFailed(s: CameraCaptureSession) {
                        c.resumeWithException(Unsupported("The high-speed camera session could not be set up."))
                    }
                })
            d.createCaptureSession(config)
        }
    }

    private fun requests(s: Shot, frameDurationNs: Long, tag: Any? = null, afTrigger: Boolean = false): List<CaptureRequest> {
        val d = device ?: error("camera closed")
        val hs = session ?: error("no session")
        val b = d.createCaptureRequest(CameraDevice.TEMPLATE_RECORD).apply {
            addTarget(preview!!)
            addTarget(encoder!!)
            set(CaptureRequest.CONTROL_AE_TARGET_FPS_RANGE, fps)
            set(CaptureRequest.CONTROL_MODE, CameraMetadata.CONTROL_MODE_AUTO)
            set(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            set(CaptureRequest.CONTROL_AWB_MODE, CameraMetadata.CONTROL_AWB_MODE_AUTO)
            set(CaptureRequest.CONTROL_AWB_LOCK, s.awbLock)
            set(CaptureRequest.SENSOR_EXPOSURE_TIME, s.exposureNs)
            set(CaptureRequest.SENSOR_FRAME_DURATION, frameDurationNs)
            set(CaptureRequest.SENSOR_SENSITIVITY, s.iso)
            if (tag != null) setTag(tag)
            val f = s.focusDiopters
            if (f != null) {
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
                set(CaptureRequest.LENS_FOCUS_DISTANCE, f)
            } else {
                // Say so explicitly: after manual focus some cameras leave autofocus idle otherwise.
                set(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_VIDEO)
                if (afTrigger) set(CaptureRequest.CONTROL_AF_TRIGGER, CameraMetadata.CONTROL_AF_TRIGGER_START)
            }
        }
        return hs.createHighSpeedRequestList(b.build())
    }

    /** Replace the repeating burst: one 2-frame batch per entry of [Shot.frameDurationsNs]. */
    suspend fun repeat(s: Shot) = onCamera {
        val list = s.frameDurationsNs.flatMap { requests(s, it) }
        session!!.setRepeatingBurst(list, callback, handler)
        shot = s
    }

    /**
     * One batch with frames [extraNs] longer, then the repeating burst carries on.
     * Returns once the camera has actually captured those frames: the camera only
     * slips a burst in between rounds of the repeating pattern, so with a 20-batch
     * mix that can take most of a second, and checking the picture sooner would see
     * the band where it was before the nudge.
     */
    /** Ask autofocus to focus now (one batch, no timing change beyond the first pattern step). */
    suspend fun triggerAutofocus() = onCamera {
        val s = shot ?: return@onCamera
        if (s.focusDiopters != null) return@onCamera
        session!!.captureBurst(requests(s, s.frameDurationsNs[0], afTrigger = true), callback, handler)
    }

    /**
     * Change the next [batches] batches' frame durations by [extraNs] each (negative
     * shortens), in one burst so they run back to back. Nudges land between rounds of the
     * repeating burst, so several separate nudges would be ~2 s apart.
     */
    suspend fun nudge(extraNs: Long, batches: Int = 1) {
        val done = kotlinx.coroutines.CompletableDeferred<Unit>()
        onCamera {
            val s = shot ?: run { done.complete(Unit); return@onCamera }
            val tag = Any()
            val list = (0 until batches.coerceIn(1, io.github.davidleemartins.beamlock.sync.SyncEngine.MAX_BATCHES)).flatMap { requests(s, s.frameDurationsNs[0] + extraNs, tag) }
            nudges[tag] = intArrayOf(list.size) to done
            session!!.captureBurst(list, callback, handler)
        }
        kotlinx.coroutines.withTimeoutOrNull(2500) { done.await() }
    }

    fun close() {
        handler.post {
            try { session?.stopRepeating() } catch (_: Exception) {}
            try { session?.close() } catch (_: Exception) {}
            session = null
            device?.close(); device = null
            preview?.release(); preview = null
            thread.quitSafely()
        }
    }
}
