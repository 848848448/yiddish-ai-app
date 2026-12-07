package com.yiddishai.app

import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import android.os.SystemClock
import java.io.File

/**
 * One-shot voice recorder for the mic button: AAC in an .m4a file,
 * 16 kHz mono (small to upload, plenty for speech recognition),
 * 120-second cap like the dispatch gateway recorder. Records into
 * cacheDir/hear.m4a and hands the finished file back on [stop].
 */
class Recorder(private val ctx: Context) {

    private var rec: MediaRecorder? = null
    private var outFile: File? = null

    var startedAt: Long = 0L
        private set

    val isRecording: Boolean get() = rec != null

    /** Fires on the recorder's own thread when the 120s cap is reached. */
    var onMaxReached: (() -> Unit)? = null

    @Suppress("DEPRECATION")   // the no-arg MediaRecorder() is only for API < 31
    fun start(): Boolean {
        releaseQuiet()
        return try {
            val f = File(ctx.cacheDir, "hear.m4a")
            if (f.exists()) f.delete()
            val r = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) MediaRecorder(ctx) else MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioSamplingRate(16000)
            r.setAudioChannels(1)
            r.setAudioEncodingBitRate(64000)
            r.setMaxDuration(MAX_MS)
            r.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) onMaxReached?.invoke()
            }
            r.setOutputFile(f.absolutePath)
            r.prepare()
            r.start()
            rec = r
            outFile = f
            startedAt = SystemClock.elapsedRealtime()
            true
        } catch (e: Exception) {
            releaseQuiet()
            false
        }
    }

    /** Stops and returns the recording, or null if there is nothing usable. */
    fun stop(): File? {
        val r = rec ?: return null
        val f = outFile
        rec = null
        outFile = null
        try { r.stop() } catch (e: Exception) { /* too short / already stopped */ }
        try { r.release() } catch (e: Exception) { /* nothing to do */ }
        return if (f != null && f.exists() && f.length() > 0) f else null
    }

    /** Stops and throws the recording away (leaving the screen, errors). */
    fun discard() {
        val f = stop()
        if (f != null && f.exists()) f.delete()
    }

    private fun releaseQuiet() {
        val r = rec
        rec = null
        outFile = null
        if (r != null) {
            try { r.reset() } catch (e: Exception) { /* ignore */ }
            try { r.release() } catch (e: Exception) { /* ignore */ }
        }
    }

    companion object { const val MAX_MS = 120_000 }
}
