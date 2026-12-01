package io.github.davidleemartins.beamlock.camera

import android.content.Context
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.os.Build
import android.util.Range
import android.util.Size
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Works out whether this phone has what Beamlock needs, and writes a report people
 * can paste into the GitHub device-report form. Static checks read the camera's
 * published capabilities; the live check runs the high-speed mode briefly and
 * measures whether frames come at the requested rate.
 */
object CameraCheck {

    enum class Result { Pass, Warn, Fail, Skipped }

    data class Item(val title: String, val result: Result, val detail: String)

    data class Report(val items: List<Item>, val text: String) {
        val verdict: Result get() = when {
            items.any { it.result == Result.Fail } -> Result.Fail
            items.any { it.result == Result.Warn } -> Result.Warn
            else -> Result.Pass
        }
    }

    private val hd = Size(1920, 1080)
    private val fixed120 = Range(120, 120)

    private fun levelName(l: Int?) = when (l) {
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
        else -> "unknown ($l)"
    }

    /** Capability checks that don't open the camera. */
    fun staticChecks(context: Context): Pair<List<Item>, String> {
        val manager = context.getSystemService(CameraManager::class.java)
        val items = ArrayList<Item>()
        val dump = StringBuilder()
        val backs = manager.cameraIdList.filter {
            manager.getCameraCharacteristics(it).get(CameraCharacteristics.LENS_FACING) == CameraMetadata.LENS_FACING_BACK
        }
        dump.appendLine("cameras: ${manager.cameraIdList.joinToString()} (back: ${backs.joinToString()})")
        if (backs.isEmpty()) {
            items += Item("Back camera", Result.Fail, "No back camera found.")
            return items to dump.toString()
        }
        for (id in backs) {
            val c = manager.getCameraCharacteristics(id)
            val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList().orEmpty()
            val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            val hsSizes = if (caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO))
                map?.highSpeedVideoSizes?.toList().orEmpty() else emptyList()
            val ranges = if (hd in hsSizes) map?.getHighSpeedVideoFpsRangesFor(hd)?.toList().orEmpty() else emptyList()
            dump.appendLine("camera $id: level ${levelName(c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL))}, caps $caps")
            dump.appendLine("  high-speed sizes ${hsSizes.joinToString()}; 1080p ranges ${ranges.joinToString()}")
            dump.appendLine("  iso ${c.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)}, exposure ${c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)} ns, " +
                "max frame ${c.get(CameraCharacteristics.SENSOR_INFO_MAX_FRAME_DURATION)} ns")
            dump.appendLine("  timestamp source ${c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE)}, min focus ${c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)} D, " +
                "orientation ${c.get(CameraCharacteristics.SENSOR_ORIENTATION)}")
        }
        // Judge the camera Beamlock would use: the first back camera with 1080p fixed-120 high speed, else the first back camera.
        val id = backs.firstOrNull { cid ->
            val c = manager.getCameraCharacteristics(cid)
            c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)?.highSpeedVideoSizes?.contains(hd) == true
        } ?: backs.first()
        val c = manager.getCameraCharacteristics(id)
        val caps = c.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)?.toList().orEmpty()
        val level = c.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
        items += when (level) {
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL, CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 ->
                Item("Camera hardware level", Result.Pass, levelName(level))
            CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED ->
                Item("Camera hardware level", Result.Warn, "LIMITED: some manual controls may be missing")
            else -> Item("Camera hardware level", Result.Fail, "${levelName(level)}: no manual frame timing")
        }
        items += if (caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR))
            Item("Manual exposure and frame timing", Result.Pass, "Supported")
        else Item("Manual exposure and frame timing", Result.Fail, "Not supported (needed to match the CRT)")
        val map = c.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val hs = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_CONSTRAINED_HIGH_SPEED_VIDEO)
        val hd120 = hs && map?.highSpeedVideoSizes?.contains(hd) == true && map.getHighSpeedVideoFpsRangesFor(hd).contains(fixed120)
        items += when {
            hd120 -> Item("High-speed video", Result.Pass, "1080p at a fixed 120 fps")
            hs -> Item("High-speed video", Result.Fail, "Has high-speed video, but not 1080p at a fixed 120 fps (sizes: ${map?.highSpeedVideoSizes?.joinToString()})")
            else -> Item("High-speed video", Result.Fail, "No high-speed video mode. A slower 30 fps mode is planned for phones like this.")
        }
        val exp = c.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
        items += if (exp != null && exp.upper >= 20_000_000L) Item("Long enough exposures", Result.Pass, "Up to ${exp.upper / 1_000_000} ms")
        else Item("Long enough exposures", Result.Warn, "Up to ${(exp?.upper ?: 0) / 1_000_000} ms; 50 Hz screens need about 20 ms")
        items += if (c.get(CameraCharacteristics.SENSOR_INFO_TIMESTAMP_SOURCE) == CameraMetadata.SENSOR_INFO_TIMESTAMP_SOURCE_REALTIME)
            Item("Frame clock", Result.Pass, "Shared with audio (accurate lip sync)")
        else Item("Frame clock", Result.Warn, "Separate from audio; sound may be a frame or two off")
        val minFocus = c.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
        items += if (minFocus > 0f) Item("Manual focus", Result.Pass, "Down to ${"%.0f".format(100 / minFocus)} cm")
        else Item("Manual focus", Result.Warn, "Fixed focus: no manual focus or moiré softening")
        return items to dump.toString()
    }

    /**
     * Live check: request one frame per 60.1 Hz refresh in high-speed mode for 2 s and
     * see whether frames come at that rate, evenly. [camera] must be open and idle.
     */
    suspend fun liveTiming(camera: HsCamera): Item {
        val t = 1e9 / 60.0988
        val fd = t.roundToLong()
        camera.repeat(HsCamera.Shot(listOf(fd), (t / 2).roundToLong(), 400.coerceIn(camera.isoRange), awbLock = false))
        delay(600)
        camera.clearTimestamps()
        delay(2000)
        val ts = camera.timestampsSnapshot()
        if (ts.size < 20) return Item("Frame timing (live)", Result.Fail, "Only ${ts.size} frames in 2 s")
        val gaps = ts.zipWithNext { a, b -> (b - a).toDouble() }.filter { it > 0 }
        val med = gaps.sorted()[gaps.size / 2]
        // High-speed mode may report one result per 2-frame batch.
        val perBatch = abs(med / (2 * fd) - 1) < 0.01
        val per = if (perBatch) med / 2 else med
        val err = (per - fd) / fd
        val jitter = gaps.map { abs(it - med) }.sorted()[gaps.size / 2] / 1000.0
        val detail = "asked %.1f µs, got %.1f µs per frame (%+.3f%%), jitter %.1f µs%s".format(
            fd / 1000.0, per / 1000.0, err * 100, jitter, if (perBatch) ", reported per batch" else "")
        return when {
            abs(err) < 0.002 && jitter < 50 -> Item("Frame timing (live)", Result.Pass, detail)
            abs(err) < 0.01 -> Item("Frame timing (live)", Result.Warn, detail)
            else -> Item("Frame timing (live)", Result.Fail, "Frames don't follow the requested timing: $detail")
        }
    }

    /**
     * Research probe: does the camera move frame duration in steps, and does it report the
     * duration it really used? Asks for 16,639 µs + 0..20 µs in 2 µs steps and records the
     * reported duration and the measured frame interval for each. If reported values track
     * the real steps, Beamlock can compute drift from them instead of measuring it on a
     * plain picture (see docs/research/line-problem.md).
     */
    suspend fun durationSteps(camera: HsCamera): Item {
        val base = 16_639_000L
        val rows = ArrayList<String>()
        val reported = ArrayList<Long>()
        for (i in 0..10) {
            val fd = base + i * 2_000L
            camera.repeat(HsCamera.Shot(listOf(fd), 8_000_000L, 400.coerceIn(camera.isoRange), awbLock = false))
            delay(250)
            camera.clearTimestamps()
            delay(500)
            val ts = camera.timestampsSnapshot()
            val gaps = ts.zipWithNext { a, b -> (b - a).toDouble() }.filter { it > 0 }.sorted()
            val med = if (gaps.isEmpty()) Double.NaN else gaps[gaps.size / 2]
            val per = if (abs(med / (2 * fd) - 1) < 0.01) med / 2 else med
            val rep = camera.lastFrameDuration ?: -1
            reported += rep
            rows += "%.1f→%s µs (measured %.2f)".format(fd / 1000.0, if (rep > 0) "%.1f".format(rep / 1000.0) else "?", per / 1000.0)
        }
        val distinct = reported.filter { it > 0 }.distinct().size
        return Item("Frame duration steps (research)", Result.Pass,
            "$distinct distinct reported values for 11 requests 2 µs apart: " + rows.joinToString("; "))
    }

    /**
     * Research probe: is a big nudge applied in full? Sends one-batch nudges of 1, 2, 4, 6
     * and 8 ms per frame and measures how much later the following frames arrive.
     */
    suspend fun nudgeSizes(camera: HsCamera): Item {
        val fd = 16_639_000L
        camera.repeat(HsCamera.Shot(listOf(fd), 8_000_000L, 400.coerceIn(camera.isoRange), awbLock = false))
        delay(500)
        val rows = ArrayList<String>()
        for (extraMs in listOf(1, 2, 4, 6, 8)) {
            camera.clearTimestamps()
            delay(300)
            camera.nudge(extraMs * 1_000_000L)
            delay(500)
            val ts = camera.timestampsSnapshot()
            if (ts.size < 10) { rows += "$extraMs ms: no data"; continue }
            // Lateness = how much the stretched gaps exceed a normal gap. Expected: 2 × the
            // per-frame extra, since one nudge stretches both frames of a batch.
            val gaps = ts.zipWithNext { a, b -> (b - a).toDouble() }.filter { it > 0 }
            val unit = gaps.sorted()[gaps.size / 2] // a normal gap (per frame or per batch)
            val late = gaps.filter { it > unit + 200_000 }.sumOf { it - unit } / 1e6
            rows += "%d ms/frame → %.2f ms later (want %d)".format(extraMs, late, 2 * extraMs)
        }
        return Item("Nudge sizes (research)", Result.Pass, rows.joinToString("; "))
    }

    fun reportText(versionName: String, items: List<Item>, dump: String): String = buildString {
        appendLine("Beamlock $versionName camera check")
        appendLine("${Build.MANUFACTURER} ${Build.MODEL} (${Build.DEVICE}), Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT}), ${Build.DISPLAY}")
        appendLine()
        for (i in items) appendLine("[${i.result.name.uppercase()}] ${i.title}: ${i.detail}")
        appendLine()
        append(dump)
    }
}
