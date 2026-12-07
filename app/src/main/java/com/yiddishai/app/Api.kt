package com.yiddishai.app

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Talks to the Yiddish AI worker (live on the owner's new Cloudflare
 * account). Plain HttpURLConnection on a background thread, like the
 * dispatch app — callbacks fire on that thread, callers hop to the UI
 * thread themselves. Failures come back as nulls; the UI turns them
 * into one short clean Yiddish line, never raw error text.
 */
object Api {
    const val BASE = "https://yiddish-ai.yiddish-ai.workers.dev"

    /** Typed question -> Yiddish answer (null on any failure). */
    fun chat(message: String, cb: (String?) -> Unit) {
        thread {
            var answer: String? = null
            try {
                val c = URL(BASE + "/api/chat").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 15000; c.readTimeout = 45000
                c.setRequestProperty("Content-Type", "application/json")
                c.doOutput = true
                val body = JSONObject().put("message", message).toString()
                c.outputStream.write(body.toByteArray(Charsets.UTF_8))
                if (c.responseCode in 200..299) {
                    val text = c.inputStream.bufferedReader().readText()
                    val a = JSONObject(text).optString("answer", "")
                    if (a.isNotBlank()) answer = a
                }
            } catch (e: Exception) { answer = null }
            cb(answer)
        }
    }

    /**
     * Recorded voice (m4a bytes) -> what it heard + the Yiddish answer.
     * Either value is null on failure; [heard] null means nothing usable
     * came back at all.
     */
    fun hear(audio: ByteArray, cb: (heard: String?, answer: String?) -> Unit) {
        thread {
            var heard: String? = null
            var answer: String? = null
            try {
                val c = URL(BASE + "/api/hear").openConnection() as HttpURLConnection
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
            cb(heard, answer)
        }
    }
}
