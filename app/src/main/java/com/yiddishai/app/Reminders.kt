package com.yiddishai.app

import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import org.json.JSONArray
import org.json.JSONObject

/**
 * Reminders: a plain local list (SharedPreferences JSON) plus one
 * AlarmManager alarm per reminder. When an alarm fires,
 * [ReminderReceiver] posts the notification. Exact alarms are used
 * when the system allows them (API 31+ gates them behind
 * canScheduleExactAlarms); otherwise the alarm is inexact — a
 * reminder may land a few minutes late rather than never.
 *
 * Known limit: alarms do not survive a device reboot (there is no
 * BOOT receiver), so a reminder set for after a restart won't fire.
 */
object Reminders {

    data class Reminder(val id: Long, val text: String, val at: Long)

    const val CHANNEL_ID = "reminders"
    const val EXTRA_ID = "reminder_id"
    const val EXTRA_TEXT = "reminder_text"

    private const val PREFS = "yiddish_ai_reminders"
    private const val KEY_LIST = "reminders_v1"

    private fun prefs(ctx: Context) = ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun load(ctx: Context): MutableList<Reminder> {
        val out = mutableListOf<Reminder>()
        val raw = prefs(ctx).getString(KEY_LIST, null) ?: return out
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                out.add(Reminder(o.optLong("id", 0L), o.optString("text", ""), o.optLong("at", 0L)))
            }
        } catch (e: Exception) { /* a corrupt list reads as empty, never a crash */ }
        out.sortBy { it.at }
        return out
    }

    fun save(ctx: Context, list: List<Reminder>) {
        try {
            val arr = JSONArray()
            for (r in list) {
                arr.put(JSONObject().put("id", r.id).put("text", r.text).put("at", r.at))
            }
            prefs(ctx).edit().putString(KEY_LIST, arr.toString()).apply()
        } catch (e: Exception) { /* storage failure — the screen still works */ }
    }

    fun add(ctx: Context, text: String, at: Long): Reminder {
        val r = Reminder(System.currentTimeMillis(), text, at)
        val list = load(ctx)
        list.add(r)
        save(ctx, list)
        schedule(ctx, r)
        return r
    }

    fun delete(ctx: Context, id: Long) {
        val list = load(ctx)
        list.removeAll { it.id == id }
        save(ctx, list)
        cancelAlarm(ctx, id)
    }

    fun canExact(ctx: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        return am.canScheduleExactAlarms()
    }

    fun schedule(ctx: Context, r: Reminder) {
        if (r.at <= System.currentTimeMillis()) return   // already past — it just shows as Passed
        ensureChannel(ctx)
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pendingIntent(ctx, r)
        try {
            if (canExact(ctx)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pi)
            else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pi)
        } catch (e: Exception) {
            // Exact permission revoked between check and call — fall back to inexact.
            try { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, r.at, pi) } catch (e2: Exception) { /* nothing more to do */ }
        }
    }

    fun cancelAlarm(ctx: Context, id: Long) {
        try {
            val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
            val intent = Intent(ctx, ReminderReceiver::class.java)
            val flags = PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
            val pi = PendingIntent.getBroadcast(ctx, id.toInt(), intent, flags)
            if (pi != null) {
                am.cancel(pi)
                pi.cancel()
            }
        } catch (e: Exception) { /* already gone */ }
    }

    private fun pendingIntent(ctx: Context, r: Reminder): PendingIntent {
        val intent = Intent(ctx, ReminderReceiver::class.java)
        intent.putExtra(EXTRA_ID, r.id)
        intent.putExtra(EXTRA_TEXT, r.text)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(ctx, r.id.toInt(), intent, flags)
    }

    fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            val ch = NotificationChannel(CHANNEL_ID, "Reminders", NotificationManager.IMPORTANCE_HIGH)
            ch.description = "Reminder notifications from Yiddish AI"
            nm.createNotificationChannel(ch)
        }
    }
}
