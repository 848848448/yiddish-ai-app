package com.yiddishai.app

import android.content.Context
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import java.util.Locale

/**
 * Speaks answers aloud with the phone's own text-to-speech engine.
 * There is no Yiddish voice — the Hebrew voice is the closest match
 * (same alphabet, Hebrew-style pronunciation), so language selection
 * tries Hebrew (both locale spellings) and only then falls back to
 * the phone's default voice.
 *
 * TTS initialises asynchronously: [speak] called early queues one
 * pending utterance, spoken as soon as the engine is ready. If the
 * engine is missing or has no usable voice at all, [onUnavailable]
 * fires and [speak] returns false — the UI shows one plain toast,
 * never a crash.
 *
 * [onFinished] fires (on a binder thread — hop to the UI thread
 * yourself) with the utterance id when an utterance ends, errors,
 * or is stopped, so the Speak button can flip back from Stop.
 */
object Speaker {

    private var tts: TextToSpeech? = null
    private var ready = false
    private var failed = false
    private var pending: Pair<String, String>? = null   // utterance id -> cleaned text
    private var currentId: String? = null

    /** The spoken-answer speed (Settings → Speech speed); mirrored from [Store] at [init]. */
    private var rate: Float = 1.0f

    /** An utterance finished / errored / was stopped. Fires off the UI thread. */
    var onFinished: ((String) -> Unit)? = null

    /** TTS turned out to be unusable on this phone. Fires off the UI thread. */
    var onUnavailable: (() -> Unit)? = null

    fun init(ctx: Context) {
        rate = Store.speechRate(ctx)
        if (tts != null || failed) return
        try {
            tts = TextToSpeech(ctx.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) onEngineReady() else markFailed()
            }
        } catch (e: Exception) {
            markFailed()
        }
    }

    private fun onEngineReady() {
        val engine = tts ?: return
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { finish(utteranceId) }
            @Deprecated("kept for older engines")
            override fun onError(utteranceId: String?) { finish(utteranceId) }
            override fun onError(utteranceId: String?, errorCode: Int) { finish(utteranceId) }
        })
        if (!pickLanguage(engine)) { markFailed(); return }
        try { engine.setSpeechRate(rate) } catch (e: Exception) { /* the default speed will do */ }
        ready = true
        val p = pending
        pending = null
        if (p != null) doSpeak(p.first, p.second)
    }

    /** Hebrew if the engine has it (either locale spelling), else the default voice. */
    private fun pickLanguage(engine: TextToSpeech): Boolean {
        for (loc in listOf(Locale("iw", "IL"), Locale("he", "IL"), Locale.getDefault())) {
            try {
                val r = engine.setLanguage(loc)
                if (r != TextToSpeech.LANG_MISSING_DATA && r != TextToSpeech.LANG_NOT_SUPPORTED) return true
            } catch (e: Exception) { /* try the next one */ }
        }
        return false
    }

    private fun finish(utteranceId: String?) {
        if (utteranceId != null && utteranceId == currentId) {
            currentId = null
            onFinished?.invoke(utteranceId)
        }
    }

    private fun markFailed() {
        failed = true
        pending = null
        onUnavailable?.invoke()
    }

    /**
     * Set the spoken-answer speed (0.85 slow / 1.0 normal / 1.15
     * fast). Applies to the live engine at once when it is ready;
     * otherwise the next engine start picks it up. The caller
     * persists the choice in [Store].
     */
    fun setSpeechRate(r: Float) {
        rate = r
        if (ready) {
            try { tts?.setSpeechRate(r) } catch (e: Exception) { /* the current speed stands */ }
        }
    }

    /** Markdown asterisks (and stray backticks) read terribly aloud — strip them. */
    private fun clean(text: String): String =
        text.replace("*", "").replace("`", "").trim()

    /**
     * Speak [text] under the utterance [id]. Returns false only when
     * TTS is known-unavailable; while the engine is still warming up
     * the utterance is queued and true is returned.
     */
    fun speak(id: String, text: String): Boolean {
        if (failed) return false
        val cleaned = clean(text)
        if (cleaned.isEmpty()) return false
        val engine = tts
        if (engine == null || !ready) {
            pending = id to cleaned
            return true
        }
        doSpeak(id, cleaned)
        return true
    }

    private fun doSpeak(id: String, cleaned: String) {
        val engine = tts ?: return
        currentId = id
        try {
            engine.speak(cleaned, TextToSpeech.QUEUE_FLUSH, null, id)
        } catch (e: Exception) {
            currentId = null
            onFinished?.invoke(id)
        }
    }

    /** Stop whatever is speaking (the utterance reports itself finished). */
    fun stop() {
        try { tts?.stop() } catch (e: Exception) { /* nothing to do */ }
        val id = currentId
        currentId = null
        if (id != null) onFinished?.invoke(id)
    }

    fun shutdown() {
        try { tts?.stop() } catch (e: Exception) { /* nothing to do */ }
        try { tts?.shutdown() } catch (e: Exception) { /* nothing to do */ }
        tts = null
        ready = false
        pending = null
        currentId = null
    }
}
