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
 *    {seen, answer} for photo questions. [readPages] reuses it page
 *    by page for PDFs and keeps only the "seen" text.
 *  - POST /api/doc    {text, question?, history?} -> {answer} for
 *    document questions (the server caps text at 20,000 chars).
 *  - POST /api/remind {message} -> {reminder: {text, at} | null} —
 *    the server's own reading of a reminder request; "at" is
 *    "YYYY-MM-DDTHH:MM" in America/New_York local time.
 *  - GET  /api/memory -> {facts: [{id, fact}]}; POST /api/memory
 *    {fact} -> {ok, id}; POST /api/memory/delete {id} -> {ok} — the
 *    owner's cross-chat memory: facts the server keeps about him
 *    and brings into every conversation.
 *  - POST /api/remember {message} -> {fact: string|null} — extracts
 *    one clean fact from a "געדענק אַז…" sentence, for [memoryAdd].
 *  - GET  /api/stats -> {fixes, memory} and GET /api/fixes ->
 *    {fixes: [{id, heard, meant, hits}]}; POST /api/fixes/delete
 *    {id} -> {ok} — the Admin screen's view of the server: how much
 *    the learning fixer and the memory hold, and the correction
 *    pairs themselves. These are plain database reads on the
 *    server (no AI), so they answer even when the daily brain
 *    budget is used up.
 *  - GET  /api/word?w=<word> -> {entry, saved} — our own Yiddish
 *    dictionary, kept on the server: a word is asked of the brain
 *    once, then served from the collection forever (saved:true).
 *    GET /api/words -> {words: [{word, english}]} lists what the
 *    collection holds so far, and GET /api/wordoftheday ->
 *    {entry} is the day's word for the chat's welcome screen.
 *
 * The backend runs on a free daily neuron budget. When it runs out,
 * requests fail with a body naming the daily allocation (error 4006
 * / "daily free allocation"); [noteFailure] spots that in the error
 * body and [consumeDailyLimit] lets the UI swap its generic failure
 * line for the plain "limit is used up" one, once. Streaming chat
 * cannot read its error body — but its plain-retry fallback can, so
 * the detection still lands.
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

    /** The last 10 turns as the server wants them; a photo/doc turn speaks with its caption (or a placeholder). */
    private fun historyJson(history: List<Store.Msg>): JSONArray {
        val hist = JSONArray()
        for (m in history.takeLast(10)) {
            val content = when {
                m.photo != null && m.text.isBlank() -> "[photo]"
                m.doc != null && m.text.isBlank() -> "[document: " + m.docName.ifBlank { "file" } + "]"
                else -> m.text
            }
            hist.put(JSONObject().put("role", m.role).put("content", content))
        }
        return hist
    }

    // ---- the free daily budget: detection of the allocation error ----

    @Volatile private var dailyLimitHit = false

    /** Every request starts by clearing the flag; only its own failure may set it again. */
    private fun resetFailure() { dailyLimitHit = false }

    /**
     * Read a failed request's error body (when there is one) and
     * remember when it names the daily-allocation error — the body
     * carries "4006" or "daily free allocation". An unreadable body
     * leaves the flag clear and the failure stays generic.
     */
    private fun noteFailure(c: HttpURLConnection) {
        try {
            val body = c.errorStream?.bufferedReader()?.readText() ?: return
            if (body.contains("4006") || body.contains("daily free allocation", ignoreCase = true)) {
                dailyLimitHit = true
            }
        } catch (e: Exception) { /* no readable body — the generic failure stands */ }
    }

    /** True exactly once after a request died on the free daily budget; consuming clears it. */
    fun consumeDailyLimit(): Boolean {
        val hit = dailyLimitHit
        dailyLimitHit = false
        return hit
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
        resetFailure()
        return try {
            val c = openJson("/api/chat", handle, 45000)
            val body = JSONObject().put("message", message).put("history", historyJson(history)).toString()
            c.outputStream.write(body.toByteArray(Charsets.UTF_8))
            if (c.responseCode in 200..299) {
                val a = JSONObject(c.inputStream.bufferedReader().readText()).optString("answer", "")
                if (a.isNotBlank()) a else null
            } else { noteFailure(c); null }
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
            resetFailure()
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
            resetFailure()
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
                } else noteFailure(c)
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
            resetFailure()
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
                } else noteFailure(c)
            } catch (e: Exception) { answer = null }
            if (!handle.cancelled) cb(answer)
        }
    }

    /**
     * One rendered document page -> the vision model's reading of it
     * (the "seen" text only, no answer). Runs on the caller's thread;
     * null on any failure. Used by [readPages] for PDFs.
     */
    private fun seeOnce(jpeg: ByteArray, handle: Handle): String? {
        return try {
            val c = openJson("/api/see", handle, 90000)
            val body = JSONObject()
                .put("image", Base64.encodeToString(jpeg, Base64.NO_WRAP))
                .put("question", "")
                .toString()
            c.outputStream.write(body.toByteArray(Charsets.UTF_8))
            if (c.responseCode in 200..299) {
                JSONObject(c.inputStream.bufferedReader().readText()).optString("seen", "")
            } else { noteFailure(c); null }
        } catch (e: Exception) { null }
    }

    /**
     * Read a list of JPEGs one by one, in order, and hand back the
     * combined "seen" text (items joined by a blank line; an item
     * that reads as nothing contributes nothing). Null when any
     * item's request itself fails. Written for a PDF's rendered
     * pages; the multi-photo flow reuses it as-is for the picked
     * photos' stored JPEGs — the server cannot tell the difference.
     */
    fun readPages(jpegs: List<ByteArray>, handle: Handle, cb: (String?) -> Unit) {
        thread {
            resetFailure()
            val parts = mutableListOf<String>()
            var failed = false
            for (jpg in jpegs) {
                if (handle.cancelled) return@thread
                val seen = seeOnce(jpg, handle)
                if (seen == null) { failed = true; break }
                if (seen.isNotBlank()) parts.add(seen)
            }
            if (!handle.cancelled) cb(if (failed) null else parts.joinToString("\n\n"))
        }
    }

    /**
     * A document's text plus an optional typed question -> the
     * brain's Yiddish answer about it. The server caps the text at
     * 20,000 chars (a longer text fails with 413, which lands here
     * as null like any other failure). Null on any failure.
     */
    fun doc(text: String, question: String, history: List<Store.Msg>, handle: Handle, cb: (String?) -> Unit) {
        thread {
            resetFailure()
            var answer: String? = null
            try {
                val c = openJson("/api/doc", handle, 90000)
                val body = JSONObject()
                    .put("text", text)
                    .put("question", question)
                    .put("history", historyJson(history))
                    .toString()
                c.outputStream.write(body.toByteArray(Charsets.UTF_8))
                if (c.responseCode in 200..299) {
                    val a = JSONObject(c.inputStream.bufferedReader().readText()).optString("answer", "")
                    if (a.isNotBlank()) answer = a
                } else noteFailure(c)
            } catch (e: Exception) { answer = null }
            if (!handle.cancelled) cb(answer)
        }
    }

    /** One parsed reminder from /api/remind: what to remind about, and when (epoch millis). */
    class ReminderHit(val text: String, val atMillis: Long)

    /**
     * Ask the server to read a reminder out of a chat message:
     * {message} -> {reminder: {text, at} | null}, where "at" is
     * "YYYY-MM-DDTHH:MM" in America/New_York local time — parsed to
     * epoch millis here. cb(null) when the server found no reminder
     * in the message, or on any failure (the caller stays silent
     * either way). Fire-and-forget: no Handle, like [fix].
     */
    fun remind(message: String, cb: (ReminderHit?) -> Unit) {
        thread {
            var hit: ReminderHit? = null
            try {
                val c = URL(BASE + "/api/remind").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("Content-Type", "application/json")
                c.doOutput = true
                val body = JSONObject().put("message", message).toString()
                c.outputStream.write(body.toByteArray(Charsets.UTF_8))
                if (c.responseCode in 200..299) {
                    val r = JSONObject(c.inputStream.bufferedReader().readText()).optJSONObject("reminder")
                    if (r != null) {
                        val text = r.optString("text", "")
                        val at = r.optString("at", "")
                        if (text.isNotBlank() && at.isNotBlank()) {
                            val ldt = java.time.LocalDateTime.parse(at, java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm"))
                            val millis = ldt.atZone(java.time.ZoneId.of("America/New_York")).toInstant().toEpochMilli()
                            hit = ReminderHit(text, millis)
                        }
                    }
                }
            } catch (e: Exception) { hit = null }
            cb(hit)
        }
    }

    /** One fact from the owner's cross-chat memory. [id] is the server's own id, kept in whatever shape it arrived (number or string) so a delete can hand it straight back. */
    class MemoryFact(val id: Any, val text: String)

    /**
     * The memory list: GET /api/memory -> {facts: [{id, fact}]},
     * handed back in the server's order (newest first). cb(null) on
     * any failure. Fire-and-forget: no Handle, like [fix].
     */
    fun memoryList(cb: (List<MemoryFact>?) -> Unit) {
        thread {
            var out: List<MemoryFact>? = null
            try {
                val c = URL(BASE + "/api/memory").openConnection() as HttpURLConnection
                c.requestMethod = "GET"
                c.connectTimeout = 15000; c.readTimeout = 30000
                if (c.responseCode in 200..299) {
                    val arr = JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("facts")
                    val list = mutableListOf<MemoryFact>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val fact = o.optString("fact", "")
                            if (fact.isBlank()) continue
                            val id: Any = if (o.isNull("id")) "" else (o.opt("id") ?: "")
                            list.add(MemoryFact(id, fact))
                        }
                    }
                    out = list
                }
            } catch (e: Exception) { out = null }
            cb(out)
        }
    }

    /**
     * Save one fact: POST /api/memory {fact} -> {ok, id}. cb(true)
     * only on a 2xx whose body does not explicitly say ok:false.
     * Fire-and-forget: no Handle, like [fix].
     */
    fun memoryAdd(fact: String, cb: (Boolean) -> Unit) {
        thread {
            var ok = false
            try {
                val c = URL(BASE + "/api/memory").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("Content-Type", "application/json")
                c.doOutput = true
                val body = JSONObject().put("fact", fact).toString()
                c.outputStream.write(body.toByteArray(Charsets.UTF_8))
                if (c.responseCode in 200..299) {
                    val text = c.inputStream.bufferedReader().readText()
                    ok = try {
                        val j = JSONObject(text)
                        if (j.has("ok")) j.optBoolean("ok", false) else true
                    } catch (e: Exception) { true }
                }
            } catch (e: Exception) { ok = false }
            cb(ok)
        }
    }

    /**
     * Forget one fact: POST /api/memory/delete {id} -> {ok}. The id
     * goes back in the same shape it arrived in (see [MemoryFact]).
     * cb(true) on the same terms as [memoryAdd]. Fire-and-forget.
     */
    fun memoryDelete(id: Any, cb: (Boolean) -> Unit) {
        thread {
            var ok = false
            try {
                val c = URL(BASE + "/api/memory/delete").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("Content-Type", "application/json")
                c.doOutput = true
                val body = JSONObject().put("id", id).toString()
                c.outputStream.write(body.toByteArray(Charsets.UTF_8))
                if (c.responseCode in 200..299) {
                    val text = c.inputStream.bufferedReader().readText()
                    ok = try {
                        val j = JSONObject(text)
                        if (j.has("ok")) j.optBoolean("ok", false) else true
                    } catch (e: Exception) { true }
                }
            } catch (e: Exception) { ok = false }
            cb(ok)
        }
    }

    /**
     * Read a "remember this" sentence: POST /api/remember {message}
     * -> {fact: string|null} — the one clean fact the server pulled
     * out of the sentence, or null when there was nothing to keep
     * (or on any failure; the caller stays silent either way).
     * Fire-and-forget: no Handle, like [remind].
     */
    fun remember(message: String, cb: (String?) -> Unit) {
        thread {
            var fact: String? = null
            try {
                val c = URL(BASE + "/api/remember").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("Content-Type", "application/json")
                c.doOutput = true
                val body = JSONObject().put("message", message).toString()
                c.outputStream.write(body.toByteArray(Charsets.UTF_8))
                if (c.responseCode in 200..299) {
                    val j = JSONObject(c.inputStream.bufferedReader().readText())
                    if (!j.isNull("fact")) fact = j.optString("fact", "").ifBlank { null }
                }
            } catch (e: Exception) { fact = null }
            cb(fact)
        }
    }

    /** The Admin screen's server counts: learned correction pairs and remembered facts. */
    class Stats(val fixes: Int, val memory: Int)

    /**
     * The server at a glance: GET /api/stats -> {fixes, memory}.
     * A plain database read on the server — no AI involved, so it
     * answers even when the daily brain budget is used up. cb(null)
     * on any failure. Fire-and-forget: no Handle, like [memoryList].
     */
    fun stats(cb: (Stats?) -> Unit) {
        thread {
            var out: Stats? = null
            try {
                val c = URL(BASE + "/api/stats").openConnection() as HttpURLConnection
                c.requestMethod = "GET"
                c.connectTimeout = 15000; c.readTimeout = 30000
                if (c.responseCode in 200..299) {
                    val j = JSONObject(c.inputStream.bufferedReader().readText())
                    out = Stats(j.optInt("fixes", 0), j.optInt("memory", 0))
                }
            } catch (e: Exception) { out = null }
            cb(out)
        }
    }

    /** One learned correction pair. [id] is the server's own id, kept in whatever shape it arrived (number or string) so a delete can hand it straight back. */
    class FixPair(val id: Any, val heard: String, val meant: String, val hits: Int)

    /**
     * The fixer's learned corrections: GET /api/fixes ->
     * {fixes: [{id, heard, meant, hits}]}, handed back in the
     * server's order (most-used first). cb(null) on any failure.
     * Fire-and-forget: no Handle, like [memoryList].
     */
    fun fixesList(cb: (List<FixPair>?) -> Unit) {
        thread {
            var out: List<FixPair>? = null
            try {
                val c = URL(BASE + "/api/fixes").openConnection() as HttpURLConnection
                c.requestMethod = "GET"
                c.connectTimeout = 15000; c.readTimeout = 30000
                if (c.responseCode in 200..299) {
                    val arr = JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("fixes")
                    val list = mutableListOf<FixPair>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val heard = o.optString("heard", "")
                            val meant = o.optString("meant", "")
                            if (heard.isBlank() && meant.isBlank()) continue
                            val id: Any = if (o.isNull("id")) "" else (o.opt("id") ?: "")
                            list.add(FixPair(id, heard, meant, o.optInt("hits", 0)))
                        }
                    }
                    out = list
                }
            } catch (e: Exception) { out = null }
            cb(out)
        }
    }

    /**
     * Forget one learned correction: POST /api/fixes/delete {id}
     * -> {ok}. The id goes back in the same shape it arrived in
     * (see [FixPair]). cb(true) on the same terms as [memoryAdd].
     * Fire-and-forget.
     */
    fun fixesDelete(id: Any, cb: (Boolean) -> Unit) {
        thread {
            var ok = false
            try {
                val c = URL(BASE + "/api/fixes/delete").openConnection() as HttpURLConnection
                c.requestMethod = "POST"
                c.connectTimeout = 15000; c.readTimeout = 30000
                c.setRequestProperty("Content-Type", "application/json")
                c.doOutput = true
                val body = JSONObject().put("id", id).toString()
                c.outputStream.write(body.toByteArray(Charsets.UTF_8))
                if (c.responseCode in 200..299) {
                    val text = c.inputStream.bufferedReader().readText()
                    ok = try {
                        val j = JSONObject(text)
                        if (j.has("ok")) j.optBoolean("ok", false) else true
                    } catch (e: Exception) { true }
                }
            } catch (e: Exception) { ok = false }
            cb(ok)
        }
    }

    /** One dictionary entry: the word, its Yiddish meaning, the English translation, an example sentence, and similar words worth a tap. */
    class WordEntry(
        val word: String,
        val meaning: String,
        val english: String,
        val example: String,
        val similar: List<String>
    )

    /** One line of the dictionary index: a collected word and its English translation. */
    class WordRef(val word: String, val english: String)

    /** The server's entry JSON -> a [WordEntry]; null when the shape is unusable. */
    private fun parseEntry(j: JSONObject?): WordEntry? {
        if (j == null) return null
        val word = j.optString("word", "")
        val meaning = j.optString("meaning", "")
        if (word.isBlank() || meaning.isBlank()) return null
        val similar = mutableListOf<String>()
        val arr = j.optJSONArray("similar")
        if (arr != null) {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "")
                if (s.isNotBlank()) similar.add(s)
            }
        }
        return WordEntry(word, meaning, j.optString("english", ""), j.optString("example", ""), similar)
    }

    /**
     * Look one Yiddish word up in our own dictionary: GET
     * /api/word?w=<word> -> {entry, saved}. A word the collection
     * already holds comes straight back; a new word is asked of
     * the brain once and kept — so a first lookup can fail on the
     * free daily budget exactly like a chat can, and [noteFailure]
     * is wired the same way as [doc]'s so the Dictionary screen
     * can show the same plain limit line. cb(null) on any failure.
     */
    fun word(w: String, handle: Handle, cb: (WordEntry?) -> Unit) {
        thread {
            resetFailure()
            var entry: WordEntry? = null
            try {
                val path = "/api/word?w=" + java.net.URLEncoder.encode(w, "UTF-8")
                val c = URL(BASE + path).openConnection() as HttpURLConnection
                handle.conn = c
                c.requestMethod = "GET"
                c.connectTimeout = 15000; c.readTimeout = 45000
                if (c.responseCode in 200..299) {
                    entry = parseEntry(JSONObject(c.inputStream.bufferedReader().readText()).optJSONObject("entry"))
                } else noteFailure(c)
            } catch (e: Exception) { entry = null }
            if (!handle.cancelled) cb(entry)
        }
    }

    /**
     * The dictionary so far: GET /api/words -> {words: [{word,
     * english}]}, newest first — every word anyone has looked up
     * and the collection kept. A plain database read on the
     * server (no AI). cb(null) on any failure. Fire-and-forget:
     * no Handle, like [memoryList].
     */
    fun wordsList(cb: (List<WordRef>?) -> Unit) {
        thread {
            var out: List<WordRef>? = null
            try {
                val c = URL(BASE + "/api/words").openConnection() as HttpURLConnection
                c.requestMethod = "GET"
                c.connectTimeout = 15000; c.readTimeout = 30000
                if (c.responseCode in 200..299) {
                    val arr = JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("words")
                    val list = mutableListOf<WordRef>()
                    if (arr != null) {
                        for (i in 0 until arr.length()) {
                            val o = arr.optJSONObject(i) ?: continue
                            val w = o.optString("word", "")
                            if (w.isBlank()) continue
                            list.add(WordRef(w, o.optString("english", "")))
                        }
                    }
                    out = list
                }
            } catch (e: Exception) { out = null }
            cb(out)
        }
    }

    /**
     * The Word of the Day: GET /api/wordoftheday -> {entry} — one
     * word per day, from the same collection. Until the day's word
     * has been generated this can fail (the brain's daily budget),
     * and the caller treats every failure the same way: cb(null)
     * and the welcome screen simply shows no card. Deliberately no
     * [noteFailure] here — this fetch must stay silent and never
     * colour a later chat error. Fire-and-forget: no Handle, like
     * [wordsList].
     */
    fun wordOfDay(cb: (WordEntry?) -> Unit) {
        thread {
            var entry: WordEntry? = null
            try {
                val c = URL(BASE + "/api/wordoftheday").openConnection() as HttpURLConnection
                c.requestMethod = "GET"
                c.connectTimeout = 15000; c.readTimeout = 45000
                if (c.responseCode in 200..299) {
                    entry = parseEntry(JSONObject(c.inputStream.bufferedReader().readText()).optJSONObject("entry"))
                }
            } catch (e: Exception) { entry = null }
            cb(entry)
        }
    }
}
