package io.github.davidleemartins.beamlock.camera

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTimestamp
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.MediaRecorder
import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.Surface
import io.github.davidleemartins.beamlock.sync.FrameClock
import java.io.FileDescriptor

/**
 * H.264 encoder fed straight by the camera, plus AAC audio from the mic.
 *
 * The encoder runs for as long as the camera does, so starting and stopping a
 * recording never touches the camera stream (stopping the stream would lose
 * the sync). Output is only written while recording.
 *
 * Video timestamps are rewritten to an even spacing of the CRT's real refresh
 * period (see [FrameClock]); the camera's own high-speed timestamps alternate
 * between short and long gaps.
 */
class VideoPipeline(width: Int, height: Int, private val bitrate: Int) {

    private val tag = "VideoPipeline"
    private val video = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    val inputSurface: Surface
    private val lock = Object()
    @Volatile private var running = true
    private var videoFormat: MediaFormat? = null
    private val drainThread: Thread

    // Recording state, guarded by [lock].
    private var muxer: MediaMuxer? = null
    private var videoTrack = -1
    private var audioTrack = -1
    private var clock: FrameClock? = null
    private var waitingForKeyframe = false
    private var firstVideoBootNs = Long.MIN_VALUE
    private var framesWritten = 0L
    private var lastVideoPtsUs = 0L
    private var audio: AudioPart? = null
    private var timestampsAreBoottime = true

    init {
        val f = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
            setInteger(MediaFormat.KEY_FRAME_RATE, 60)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            setInteger(MediaFormat.KEY_PROFILE, MediaCodecInfo.CodecProfileLevel.AVCProfileHigh)
            setInteger(MediaFormat.KEY_LEVEL, MediaCodecInfo.CodecProfileLevel.AVCLevel42)
        }
        try {
            video.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        } catch (e: Exception) {
            // Some encoders refuse an explicit profile/level; fall back to defaults.
            f.removeKey(MediaFormat.KEY_PROFILE); f.removeKey(MediaFormat.KEY_LEVEL)
            video.reset()
            video.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }
        inputSurface = video.createInputSurface()
        video.start()
        drainThread = Thread({ drainVideo() }, "video-drain").also { it.start() }
    }

    val isRecording: Boolean get() = synchronized(lock) { muxer != null }

    /** Seconds recorded so far. */
    val recordedSeconds: Double get() = synchronized(lock) { lastVideoPtsUs / 1e6 }

    private fun drainVideo() {
        val info = MediaCodec.BufferInfo()
        while (running) {
            val i = try { video.dequeueOutputBuffer(info, 10_000) } catch (e: IllegalStateException) { break }
            when {
                i == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> synchronized(lock) { videoFormat = video.outputFormat }
                i >= 0 -> {
                    val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!isConfig && info.size > 0) synchronized(lock) { writeVideo(i, info) }
                    try { video.releaseOutputBuffer(i, false) } catch (_: IllegalStateException) { break }
                }
            }
        }
    }

    private fun writeVideo(index: Int, info: MediaCodec.BufferInfo) {
        val m = muxer ?: return
        val c = clock ?: return
        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
        if (waitingForKeyframe) {
            if (!key) return
            waitingForKeyframe = false
            firstVideoBootNs = if (timestampsAreBoottime) info.presentationTimeUs * 1000 else SystemClock.elapsedRealtimeNanos()
        }
        val buf = video.getOutputBuffer(index) ?: return
        val out = MediaCodec.BufferInfo().apply {
            set(info.offset, info.size, c.ptsUsOf(c.indexOf(info.presentationTimeUs)), info.flags)
        }
        lastVideoPtsUs = out.presentationTimeUs
        m.writeSampleData(videoTrack, buf, out)
        framesWritten++
    }

    /**
     * Start writing to [fd]. [periodNs] is the real time between recorded frames
     * (the CRT refresh period, or twice it at half rate). Returns an error or null.
     */
    fun startRecording(
        fd: FileDescriptor,
        orientationHint: Int,
        periodNs: Double,
        withAudio: Boolean,
        cameraTimestampsAreBoottime: Boolean,
    ): String? {
        val vf = synchronized(lock) { videoFormat } ?: return "The video encoder isn't ready yet."
        val a = if (withAudio) try { AudioPart().also { it.start() } } catch (e: Exception) {
            Log.w(tag, "audio", e); null
        } else null
        val af = a?.awaitFormat()
        if (withAudio && af == null) { a?.stop(); return "Couldn't start the microphone." }
        synchronized(lock) {
            val m = try { MediaMuxer(fd, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4) } catch (e: Exception) {
                a?.stop(); return "Couldn't create the video file: ${e.message}"
            }
            m.setOrientationHint(orientationHint)
            videoTrack = m.addTrack(vf)
            audioTrack = if (af != null) m.addTrack(af) else -1
            m.start()
            muxer = m
            clock = FrameClock(periodNs)
            timestampsAreBoottime = cameraTimestampsAreBoottime
            waitingForKeyframe = true
            firstVideoBootNs = Long.MIN_VALUE
            framesWritten = 0
            lastVideoPtsUs = 0
            audio = a
        }
        a?.attach()
        video.setParameters(Bundle().apply { putInt(MediaCodec.PARAMETER_KEY_REQUEST_SYNC_FRAME, 0) })
        return null
    }

    /** Stop writing and close the file. Returns the number of video frames written. */
    fun stopRecording(): Long {
        val a = synchronized(lock) { audio }
        a?.stop()
        synchronized(lock) {
            val m = muxer ?: return 0
            muxer = null
            audio = null
            clock = null
            val n = framesWritten
            try { if (n > 0) m.stop() } catch (e: Exception) { Log.w(tag, "muxer stop", e) }
            m.release()
            return n
        }
    }

    fun release() {
        if (isRecording) stopRecording()
        running = false
        drainThread.join(500)
        try { video.stop() } catch (_: Exception) {}
        video.release()
        inputSurface.release()
    }

    /** Mic → AAC, written into the same muxer, timed against the first video frame. */
    private inner class AudioPart {
        private val rate = 48_000
        private val record: AudioRecord
        private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        @Volatile private var go = true
        @Volatile private var attached = false
        @Volatile private var format: MediaFormat? = null
        private var thread: Thread? = null
        private var framesRead = 0L
        private var bootAtFrame0 = Long.MIN_VALUE

        init {
            val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
            @SuppressLint("MissingPermission") // The activity asks first.
            val r = AudioRecord(MediaRecorder.AudioSource.CAMCORDER, rate, AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT, maxOf(min * 4, 16_384))
            record = r
            if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); error("AudioRecord not initialized") }
            val f = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, rate, 1).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 160_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
        }

        fun start() {
            codec.start()
            record.startRecording()
            thread = Thread({ loop() }, "audio").also { it.start() }
        }

        fun awaitFormat(): MediaFormat? {
            val until = SystemClock.uptimeMillis() + 1500
            while (format == null && SystemClock.uptimeMillis() < until) Thread.sleep(5)
            return format
        }

        fun attach() { attached = true }

        private fun bootNsOfFrame(frame: Long): Long {
            if (bootAtFrame0 == Long.MIN_VALUE) {
                val ts = AudioTimestamp()
                bootAtFrame0 = if (record.getTimestamp(ts, AudioTimestamp.TIMEBASE_BOOTTIME) == AudioRecord.SUCCESS) {
                    ts.nanoTime - ts.framePosition * 1_000_000_000L / rate
                } else SystemClock.elapsedRealtimeNanos() - framesRead * 1_000_000_000L / rate
            }
            return bootAtFrame0 + frame * 1_000_000_000L / rate
        }

        private fun loop() {
            val info = MediaCodec.BufferInfo()
            var eosSent = false
            while (true) {
                if (!eosSent) {
                    val inIdx = codec.dequeueInputBuffer(5_000)
                    if (inIdx >= 0) {
                        val buf = codec.getInputBuffer(inIdx)!!
                        buf.clear()
                        if (!go) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            eosSent = true
                        } else {
                            val n = record.read(buf, buf.capacity())
                            if (n > 0) {
                                val boot = bootNsOfFrame(framesRead)
                                framesRead += n / 2
                                codec.queueInputBuffer(inIdx, 0, n, boot / 1000, 0)
                            } else codec.queueInputBuffer(inIdx, 0, 0, 0, 0)
                        }
                    }
                }
                val outIdx = codec.dequeueOutputBuffer(info, 5_000)
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) format = codec.outputFormat
                else if (outIdx >= 0) {
                    val config = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                    if (!config && info.size > 0 && attached) synchronized(lock) {
                        val m = muxer
                        val v0 = firstVideoBootNs
                        if (m != null && audioTrack >= 0 && v0 != Long.MIN_VALUE) {
                            val pts = info.presentationTimeUs - v0 / 1000
                            if (pts >= 0) {
                                val out = MediaCodec.BufferInfo().apply { set(info.offset, info.size, pts, info.flags) }
                                m.writeSampleData(audioTrack, codec.getOutputBuffer(outIdx)!!, out)
                            }
                        }
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                }
            }
        }

        fun stop() {
            go = false
            thread?.join(1500)
            try { record.stop() } catch (_: Exception) {}
            record.release()
            try { codec.stop() } catch (_: Exception) {}
            codec.release()
        }
    }
}
