package io.github.davidleemartins.beamlock

import android.content.Context
import java.io.File

/**
 * The diagnostic log, kept for the whole app process and written to a file, so the
 * previous session's log is still there after the app is closed or restarted. (It used
 * to live in the camera screen's controller and was lost whenever the app restarted.)
 */
object DebugLog {
    private val text = StringBuilder()
    private val t0 = android.os.SystemClock.uptimeMillis()
    private var file: File? = null
    private var previous = ""

    fun init(context: Context) {
        if (file != null) return
        val dir = context.filesDir
        val cur = File(dir, "debug-log.txt")
        val prev = File(dir, "debug-log-previous.txt")
        try {
            if (cur.exists()) { cur.copyTo(prev, overwrite = true); cur.delete() }
            previous = if (prev.exists()) prev.readText().takeLast(60_000) else ""
        } catch (_: Exception) {}
        file = cur
    }

    fun log(line: String) {
        val entry = "%8.2f  %s\n".format((android.os.SystemClock.uptimeMillis() - t0) / 1000.0, line)
        synchronized(text) {
            text.append(entry)
            if (text.length > 200_000) text.delete(0, 50_000)
        }
        try { file?.appendText(entry) } catch (_: Exception) {}
    }

    fun current(): String = synchronized(text) { text.toString() }
    fun previousSession(): String = previous
}
