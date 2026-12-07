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

    data class Msg(val role: String, val text: String)   // role: "user" | "assistant"

    class Conversation(
        val id: Long,
        var title: String,
        val messages: MutableList<Msg>,
        var updatedAt: Long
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
                    msgs.add(Msg(m.optString("r", "user"), m.optString("t", "")))
                }
                out.add(Conversation(
                    o.optLong("id", 0L),
                    o.optString("title", ""),
                    msgs,
                    o.optLong("updated", 0L)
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
                val ma = JSONArray()
                for (m in c.messages) {
                    ma.put(JSONObject().put("r", m.role).put("t", m.text))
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

    fun clearAll(ctx: Context) {
        prefs(ctx).edit()
            .remove(KEY_CONVS)
            .remove(KEY_CURRENT)
            .putInt(KEY_GEN, dataGen(ctx) + 1)
            .apply()
    }
}
