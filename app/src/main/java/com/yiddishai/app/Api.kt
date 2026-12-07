package com.yiddishai.app

import android.util.Base64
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
 *
 * Endpoints used by the app:
 *  - POST /api/chat   {message, history?, stream?} — with stream:true
 *    the answer arrives as server-sent events, word by word.
 *  - POST /api/listen raw m4a bytes -> {heard, raw} ("heard" is the
 *    server's fixed Yiddish — its learning fixer corrects the raw
 *    Whisper output; "raw" is what the hearer actually wrote). The
 *    answer then goes through /api/chat, so voice turns carry the
 *    conversation history like typed ones.
 *  - POST /api/fix    {heard: <raw>, meant: <correct Yiddish>} ->
 *    {ok} — teaches the fixer one correction pair.
 *  - POST /api/see    {image: base64 jpeg, question?, history?} ->
 *    {seen, answer} for photo questions.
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

    /** The last 10 turns as the server wants them; a photo turn speaks with its caption (or a placeholder). */
    private fun historyJson(history: List<Store.Msg>): JSONArray {
        val hist = JSONArray()
        for (m in history.takeLast(10)) {
            val content = if (m.photo != null && m.text.isBlank()) "[photo]" else m.text
            hist.put(JSONObject().put("role", m.role).put("content", content))
        }
        return hist
    }

    private fun openJson(path: String, handle: Handle, readTimeout: Int): HttpURLConnection {
        val c = URL(BASE + path).openConnection() as HttpURLConnection
        handle.conn = c
        c.requestMethod = "POST"
        c.connectTimeout = 15000; c.readTimeout = readTimeout
        c.setRequestProperty("Content-Type", "application/json")
        c.doOutput = true
        return c
    }

    /** One plain (non-streaming) chat round-trip; null on any failure. Runs on the caller's thread. */
    private fun chatOnce(message: String, history: List<Store.Msg>, handle: Handle): String? {
        return try {
            val c = openJson("/api/chat", handle, 45000)
            val body = JSONObject().put("message", message).put("history", historyJson(history)).toString()
            c.outputStream.write(body.toByteArray(Charsets.UTF_8))
            if (c.responseCode in 200..299) {
                val a = JSONObject(c.inputStream.bufferedReader().readText()).optString("answer", "")
                if (a.isNotBlank()) a else null
            } else null
        } catch (e: Exception) { null }
    }

    /** Typed question -> Yiddish answer (null on any failure). */
    fun chat(message: String, history: List<Store.Msg>, handle: Handle, cb: (String?) -> Unit) {
        thread {
            val answer = chatOnce(message, history, handle)
            if (!handle.cancelled) cb(answer)
        }
    }

    /**
     * Streaming answer: [onText] fires with the FULL text so far each
     * time a chunk lands; [onDone] fires once with the final text —
     * or null when nothing usable arrived at all.
     *
     * Fallbacks, per the design: if the stream dies before ANY content
     * arrived, retry once with the plain non-streaming /api/chat; if
     * content already arrived and the stream dies, keep what arrived
     * and finish gracefully with it.
     */
    fun chatStream(
        message: String,
        history: List<Store.Msg>,
        handle: Handle,
        onText: (String) -> Unit,
        onDone: (String?) -> Unit
    ) {
        thread {
            val acc = StringBuilder()
            var gotAny = false
            try {
                val c = openJson("/api/chat", handle, 120000)
                val body = JSONObject()
                    .put("message", message)
                    .put("history", historyJson(history))
                    .put("stream", true)
                    .toString()
                c.outputStream.write(body.toByteArray(Charsets.UTF_8))
                if (c.responseCode in 200..299) {
                    val reader = c.inputStream.bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (handle.cancelled) break
                        if (!line.startsWith("data:")) continue
                        val data = line.substring(5).trim()
                        if (data.isEmpty() || data == "[DONE]") continue
                        val delta = deltaOf(data) ?: continue
                        if (delta.isEmpty()) continue
                        acc.append(delta)
                        gotAny = true
                        if (!handle.cancelled) onText(acc.toString())
                    }
                }
            } catch (e: Exception) { /* dropped socket / bad chunk — the fallback logic below decides */ }
            if (handle.cancelled) return@thread
            when {
                gotAny -> onDone(acc.toString())
                else -> {
                    // The stream never got going — one plain retry.
                    val answer = chatOnce(message, history, handle)
                    if (handle.cancelled) return@thread
                    if (answer != null) onText(answer)
                    onDone(answer)
                }
            }
        }
    }

    /** One SSE chunk -> its text delta, from choices[0].delta.content or the top-level "response". */
    private fun deltaOf(data: String): String? {
        return try {
            val j = JSONObject(data)
            val choices = j.optJSONArray("choices")
            if (choices != null && choices.length() > 0) {
                val d = choices.getJSONObject(0).optJSONObject("delta")
                if (d != null && d.has("content")) return d.optString("content", "")
            }
            if (j.has("response")) j.optString("response", "") else null
        } catch (e: Exception) { null }
    }

    /**
     * Recorded voice (m4a bytes) -> what it heard, in two forms: the
     * fixed Yiddish the chat should run on, and the hearer's raw
     * words (kept on the message so a wrong fix can be corrected via
     * /api/fix). Callback gets (heard, raw); heard is null when
     * nothing usable came back. The answer is a separate /api/chat
     * call, so spoken turns join the conversation memory.
     */
    fun listen(audio: ByteArray, handle: Handle, cb: (String?, String?) -> Unit) {
        thread {
            var heard: String? = null
            var raw: String? = null
            try {
                val c = URL(BASE + "/api/listen").openConnection() as HttpURLConnection
                handle.conn = c
                c.requestMethod = "POST"
                c.connectTimeout = 15000; c.readTimeout = 90000
                c.setRequestProperty("Content-Type", "audio/mp4")
                c.doOutput = true
                c.outputStream.write(audio)
                if (c.responseCode in 200..299) {
                    val j = JSONObject(c.inputStream.bufferedReader().readText())
                    val h = j.optString("heard", "")
                    if (h.isNotBlank()) {
                        heard = h
                        raw = j.optString("raw", "")
                    }
                }
            } catch (e: Exception) { heard = null; raw = null }
            if (!handle.cancelled) cb(heard, raw)
        }
    }

    /**
     * Teach the server's learning fixer one correction pair: [raw] is
     * what the hearer actually wrote, [meant] is the correct Yiddish.
     * The server saves the pair and, next time the same sounds come
     * in, returns the correction directly. cb(true) only when the
     * server confirmed the save with {ok:true}.
     */
    fun fix(raw: String, meant: String, cb: (Boolean) -> Unit) {
        thread {
            var ok = false
            try {
                val c = URL(BASE + "/api/fix").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("Content-Type", "application/json")
                c.doOutput = true
                val body = JSONObject().put("heard", raw).put("meant", meant).toString()
                c.outputStream.write(body.toByteArray(Charsets.UTF_8))
                if (c.responseCode in 200..299) {
                    ok = JSONObject(c.inputStream.bufferedReader().readText()).optBoolean("ok", false)
                }
            } catch (e: Exception) { ok = false }
            cb(ok)
        }
    }

    /**
     * A photo (JPEG bytes, already downscaled by the app) plus an
     * optional typed question -> the brain's Yiddish answer about it.
     * The server's own "seen" reading is ignored; the answer is the
     * product. Null on any failure.
     */
    fun see(jpeg: ByteArray, question: String, history: List<Store.Msg>, handle: Handle, cb: (String?) -> Unit) {
        thread {
            var answer: String? = null
            try {
                val c = openJson("/api/see", handle, 90000)
                val body = JSONObject()
                    .put("image", Base64.encodeToString(jpeg, Base64.NO_WRAP))
                    .put("question", question)
                    .put("history", historyJson(history))
                    .toString()
                c.outputStream.write(body.toByteArray(Charsets.UTF_8))
                if (c.responseCode in 200..299) {
                    val a = JSONObject(c.inputStream.bufferedReader().readText()).optString("answer", "")
                    if (a.isNotBlank()) answer = a
                }
            } catch (e: Exception) { answer = null }
            if (!handle.cancelled) cb(answer)
        }
    }
}
