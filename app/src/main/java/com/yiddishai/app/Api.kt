package com.yiddishai.app

import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Talks to the Yiddish AI worker (live on the owner's new Cloudflare
 * account). Plain HttpURLConnection on a background thread, like the
 * dispatch app — callbacks fire on that thread, callers hop to the UI
 * thread themselves. Failures come back as nulls; the UI turns them
 * into one short clean line, never raw error text.
 *
 * Every call takes a [Handle]: cancel() disconnects the socket, and
 * the UI's generation counter discards any callback that still slips
 * through, so a stopped answer can never land late.
 */
object Api {
    const val BASE = "https://yiddish-ai.yiddish-ai.workers.dev"

    class Handle {
        @Volatile var cancelled = false
            private set
        @Volatile internal var conn: HttpURLConnection? = null
        fun cancel() {
            cancelled = true
            try { conn?.disconnect() } catch (e: Exception) { /* already gone */ }
        }
    }

    /**
     * Typed question -> Yiddish answer (null on any failure).
     * [history] is the conversation before this message (oldest first);
     * only the last 10 turns are sent — the server keeps the last 10 too.
     */
    fun chat(message: String, history: List<Store.Msg>, handle: Handle, cb: (String?) -> Unit) {
        thread {
            var answer: String? = null
            try {
                val c = URL(BASE + "/api/chat").openConnection() as HttpURLConnection
                handle.conn = c
                c.requestMethod = "POST"
                c.connectTimeout = 15000; c.readTimeout = 45000
                c.setRequestProperty("Content-Type", "application/json")
                c.doOutput = true
                val hist = JSONArray()
                for (m in history.takeLast(10)) {
                    hist.put(JSONObject().put("role", m.role).put("content", m.text))
                }
                val body = JSONObject().put("message", message).put("history", hist).toString()
                c.outputStream.write(body.toByteArray(Charsets.UTF_8))
                if (c.responseCode in 200..299) {
                    val text = c.inputStream.bufferedReader().readText()
                    val a = JSONObject(text).optString("answer", "")
                    if (a.isNotBlank()) answer = a
                }
            } catch (e: Exception) { answer = null }
            if (!handle.cancelled) cb(answer)
        }
    }

    /**
     * Recorded voice (m4a bytes) -> what it heard + the Yiddish answer.
     * Either value is null on failure; [heard] null means nothing usable
     * came back at all. Voice turns are single-shot: /api/hear takes raw
     * audio bytes, so there is no room for a history field yet.
     */
    fun hear(audio: ByteArray, handle: Handle, cb: (heard: String?, answer: String?) -> Unit) {
        thread {
            var heard: String? = null
            var answer: String? = null
            try {
                val c = URL(BASE + "/api/hear").openConnection() as HttpURLConnection
                handle.conn = c
                c.requestMethod = "POST"
                c.connectTimeout = 15000; c.readTimeout = 90000
                c.setRequestProperty("Content-Type", "audio/mp4")
                c.doOutput = true
                c.outputStream.write(audio)
                if (c.responseCode in 200..299) {
                    val text = c.inputStream.bufferedReader().readText()
                    val j = JSONObject(text)
                    val h = j.optString("heard", "")
                    val a = j.optString("answer", "")
                    if (h.isNotBlank()) heard = h
                    if (a.isNotBlank()) answer = a
                }
            } catch (e: Exception) { heard = null; answer = null }
            if (!handle.cancelled) cb(heard, answer)
        }
    }
}
