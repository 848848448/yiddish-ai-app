package com.yiddishai.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Local conversation storage — SharedPreferences holding one JSON
 * document, no backend involved. Every chat is saved automatically as
 * it happens; the drawer lists them newest-first. A data-generation
 * counter lets MainActivity notice when Settings cleared everything
 * while it was in the background.
 */
object Store {

    /**
     * One turn. [photo] is the absolute path of the stored photo file
     * for a photo question (user turns only); null for plain text.
     * [photos] is the full path list when a turn carries several
     * photos at once (0.8.0, gallery picks of up to 3); it includes
     * [photo] as its first entry, and [photo] alone stays the field
     * older stores and single-photo turns use — [photoPaths] is the
     * one accessor that reads both. [raw] is what the hearer
     * actually wrote for a voice turn, before the server's learning
     * fixer corrected it into [text] — kept so the owner can teach
     * the fixer ("Fix what I said"); "" for typed/photo turns and
     * for anything saved before 0.5.0. [doc] is the absolute path
     * of the stored document file for a document question
     * (files/docs/, user turns only) and [docName] its display name;
     * both null/"" for everything else and for anything saved
     * before 0.7.0.
     */
    data class Msg(
        val role: String, val text: String, val photo: String? = null, val raw: String = "",
        val doc: String? = null, val docName: String = "",
        val photos: List<String>? = null
    ) {   // role: "user" | "assistant"

        /** Every stored photo path of this turn: the multi list when present, else the single [photo]. */
        fun photoPaths(): List<String> =
            photos ?: photo?.let { listOf(it) } ?: emptyList()
    }

    /**
     * One saved chat. [customTitle] marks a title the owner set
     * himself (drawer → Rename): while it is set, the automatic
     * title-from-first-message logic never touches [title] again.
     * [pinned] sorts the chat above the rest in the drawer. Both
     * read as false for anything saved before 0.8.0.
     */
    class Conversation(
        val id: Long,
        var title: String,
        val messages: MutableList<Msg>,
        var updatedAt: Long,
        var customTitle: Boolean = false,
        var pinned: Boolean = false
    )

    private const val PREFS = "yiddish_ai_store"
    private const val KEY_CONVS = "conversations_v1"
    private const val KEY_CURRENT = "current_id"
    private const val KEY_GEN = "data_gen"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** All saved conversations, newest activity first. */
    fun load(ctx: Context): MutableList<Conversation> {
        val out = mutableListOf<Conversation>()
        val raw = prefs(ctx).getString(KEY_CONVS, null) ?: return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val msgs = mutableListOf<Msg>()
                val ma = o.optJSONArray("msgs") ?: JSONArray()
                for (j in 0 until ma.length()) {
                    val m = ma.getJSONObject(j)
                    val p = m.optString("p", "")
                    val d = m.optString("d", "")
                    // Keys: "r" is the role (taken since 0.3.0), so the
                    // hearer's raw words live under "w"; absent in old
                    // stores, where raw simply reads as "". Same for
                    // the document path/name under "d"/"n" (0.7.0) and
                    // the multi-photo path list under "ps" (0.8.0) —
                    // written only for turns with 2+ photos.
                    val pa = m.optJSONArray("ps")
                    val photos = if (pa != null && pa.length() > 0) {
                        (0 until pa.length()).map { pa.optString(it) }.filter { it.isNotBlank() }
                            .ifEmpty { null }
                    } else null
                    msgs.add(Msg(
                        m.optString("r", "user"), m.optString("t", ""),
                        if (p.isBlank()) null else p, m.optString("w", ""),
                        if (d.isBlank()) null else d, m.optString("n", ""),
                        photos
                    ))
                }
                out.add(Conversation(
                    o.optLong("id", 0L),
                    o.optString("title", ""),
                    msgs,
                    o.optLong("updated", 0L),
                    o.optBoolean("ct", false),
                    o.optBoolean("pin", false)
                ))
            }
        } catch (e: Exception) { /* a corrupt store reads as empty, never a crash */ }
        out.sortByDescending { it.updatedAt }
        return out
    }

    fun save(ctx: Context, convs: List<Conversation>) {
        try {
            val arr = JSONArray()
            for (c in convs) {
                val o = JSONObject()
                o.put("id", c.id)
                o.put("title", c.title)
                o.put("updated", c.updatedAt)
                if (c.customTitle) o.put("ct", true)
                if (c.pinned) o.put("pin", true)
                val ma = JSONArray()
                for (m in c.messages) {
                    val mo = JSONObject().put("r", m.role).put("t", m.text)
                    if (m.photo != null) mo.put("p", m.photo)
                    if (m.raw.isNotBlank()) mo.put("w", m.raw)
                    if (m.doc != null) mo.put("d", m.doc)
                    if (m.docName.isNotBlank()) mo.put("n", m.docName)
                    val ps = m.photos
                    if (ps != null && ps.size > 1) {
                        val ja = JSONArray()
                        for (path in ps) ja.put(path)
                        mo.put("ps", ja)
                    }
                    ma.put(mo)
                }
                o.put("msgs", ma)
                arr.put(o)
            }
            prefs(ctx).edit().putString(KEY_CONVS, arr.toString()).apply()
        } catch (e: Exception) { /* storage full / JSON failure — the chat on screen still works */ }
    }

    fun currentId(ctx: Context): Long = prefs(ctx).getLong(KEY_CURRENT, -1L)

    fun setCurrentId(ctx: Context, id: Long) {
        prefs(ctx).edit().putLong(KEY_CURRENT, id).apply()
    }

    /** Bumped by [clearAll]; MainActivity compares it in onResume. */
    fun dataGen(ctx: Context): Int = prefs(ctx).getInt(KEY_GEN, 0)

    // ---- settings (same prefs file, separate keys) ----
    private const val KEY_SPEAK_AUTO = "speak_auto"
    private const val KEY_THEME = "theme"
    private const val KEY_TEXT_SIZE = "text_size"
    private const val KEY_SPEECH_RATE = "speech_rate"

    /** Settings toggle: read each new answer aloud as it lands. Default OFF. */
    fun speakAuto(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_SPEAK_AUTO, false)

    fun setSpeakAuto(ctx: Context, v: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_SPEAK_AUTO, v).apply()
    }

    /** Appearance: the theme choice — [Theme.SYSTEM] / [Theme.LIGHT] / [Theme.DARK]. Default SYSTEM. */
    fun themePref(ctx: Context): String = prefs(ctx).getString(KEY_THEME, Theme.SYSTEM) ?: Theme.SYSTEM

    fun setThemePref(ctx: Context, v: String) {
        prefs(ctx).edit().putString(KEY_THEME, v).apply()
    }

    /** Appearance: the answer text size — [Theme.SMALL] / [Theme.MEDIUM] / [Theme.LARGE]. Default MEDIUM. */
    fun textSizePref(ctx: Context): String = prefs(ctx).getString(KEY_TEXT_SIZE, Theme.MEDIUM) ?: Theme.MEDIUM

    fun setTextSizePref(ctx: Context, v: String) {
        prefs(ctx).edit().putString(KEY_TEXT_SIZE, v).apply()
    }

    /** Voice: the spoken-answer speed multiplier (0.85 / 1.0 / 1.15). Default 1.0 (normal). */
    fun speechRate(ctx: Context): Float = prefs(ctx).getFloat(KEY_SPEECH_RATE, 1.0f)

    fun setSpeechRate(ctx: Context, v: Float) {
        prefs(ctx).edit().putFloat(KEY_SPEECH_RATE, v).apply()
    }

    fun clearAll(ctx: Context) {
        prefs(ctx).edit()
            .remove(KEY_CONVS)
            .remove(KEY_CURRENT)
            .putInt(KEY_GEN, dataGen(ctx) + 1)
            .apply()
    }
}
