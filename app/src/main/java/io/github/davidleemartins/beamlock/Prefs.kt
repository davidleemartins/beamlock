package io.github.davidleemartins.beamlock

import android.content.Context
import android.net.Uri
import io.github.davidleemartins.beamlock.sync.Presets
import io.github.davidleemartins.beamlock.sync.SyncStatus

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
    /** Readout-speed readings (px/µs) from past locks; see ReadoutMemory. */
    var readoutHistory: String
        get() = p.getString("readoutHistory", "")!!
        set(v) = p.edit().putString("readoutHistory", v).apply()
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
