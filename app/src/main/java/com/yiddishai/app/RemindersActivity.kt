package com.yiddishai.app

import android.Manifest
import android.app.Activity
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * The Reminders screen, opened from the drawer's Reminders row: the
 * saved reminders (soonest first, past ones marked "Passed"), an add
 * form (text + date/time pickers) and a delete button per row.
 * Scheduling itself lives in [Reminders] (AlarmManager); this screen
 * is only list + form. Notifications permission is requested here on
 * API 33+, the first time the screen opens.
 */
class RemindersActivity : Activity() {

    private lateinit var listBox: LinearLayout
    private lateinit var whenBtn: TextView
    private var chosenAt: Long = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        buildUi()
        refreshList()
        maybeAskNotifications()
    }

    override fun onResume() {
        super.onResume()
        refreshList()   // "Passed" states and outside deletions stay honest
    }

    private fun buildUi() {
        val sc = ScrollView(this)
        sc.setBackgroundColor(Ui.BG)
        val col = Ui.col(this)
        col.setPadding(Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20))
        sc.addView(col)
        setContentView(sc)

        val title = Ui.text(this, "Reminders", 21f, Ui.TEXT, true)
        col.addView(title)
        col.addView(Ui.spacer(this, 4))
        col.addView(Ui.muted(this, "I'll remind you right on this phone, at the time you pick.", 13.5f))
        col.addView(Ui.spacer(this, 18))

        listBox = Ui.col(this)
        col.addView(listBox)
        col.addView(Ui.spacer(this, 10))

        // ---- add form ----
        val card = Ui.card(this)
        card.addView(Ui.text(this, "New reminder", 16f, Ui.TEXT, true))
        card.addView(Ui.spacer(this, 10))
        val input = EditText(this)
        input.hint = "Remind me to…"
        input.textSize = 16f
        input.setTextColor(Ui.TEXT)
        input.setHintTextColor(Ui.MUTED)
        input.background = Ui.rounded(this, Ui.PILL, 12)
        input.setPadding(Ui.dp(this, 12), Ui.dp(this, 11), Ui.dp(this, 12), Ui.dp(this, 11))
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        card.addView(input)

        // default: one hour from now, rounded up to the next quarter hour
        val cal = Calendar.getInstance()
        cal.add(Calendar.HOUR_OF_DAY, 1)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        cal.set(Calendar.MINUTE, ((cal.get(Calendar.MINUTE) / 15) + 1) * 15 % 60)
        chosenAt = cal.timeInMillis

        whenBtn = Ui.text(this, "", 15f, Ui.ACCENT, true)
        whenBtn.background = Ui.rounded(this, Ui.PILL, 12)
        whenBtn.setPadding(Ui.dp(this, 12), Ui.dp(this, 11), Ui.dp(this, 12), Ui.dp(this, 11))
        whenBtn.isClickable = true
        whenBtn.setOnClickListener { pickDateTime() }
        card.addView(whenBtn, Ui.matchWrap(Ui.dp(this, 10), 0))
        paintWhen()

        card.addView(Ui.button(this, "Add reminder") {
            val text = input.text.toString().trim()
            if (text.isEmpty()) {
                Toast.makeText(this, "Write what to remind you about first", Toast.LENGTH_SHORT).show()
                return@button
            }
            Reminders.add(this, text, chosenAt)
            input.text.clear()
            refreshList()
            Toast.makeText(this, "Reminder set", Toast.LENGTH_SHORT).show()
        })
        col.addView(card)

        if (!Reminders.canExact(this)) {
            val tip = Ui.muted(this,
                "Tip: for reminders at the exact minute, allow \"Alarms & reminders\" for this app in the phone's settings.",
                12.5f)
            tip.setPadding(0, Ui.dp(this, 6), 0, 0)
            col.addView(tip)
        }

        col.addView(Ui.ghostButton(this, "Done") { finish() })
    }

    private fun paintWhen() {
        whenBtn.text = "When: " + formatWhen(chosenAt) + "  ·  tap to change"
    }

    private fun pickDateTime() {
        val cal = Calendar.getInstance().apply { timeInMillis = chosenAt }
        DatePickerDialog(this, { _, y, mo, d ->
            TimePickerDialog(this, { _, h, mi ->
                val c = Calendar.getInstance()
                c.set(y, mo, d, h, mi, 0)
                c.set(Calendar.MILLISECOND, 0)
                chosenAt = c.timeInMillis
                paintWhen()
            }, cal.get(Calendar.HOUR_OF_DAY), cal.get(Calendar.MINUTE), false).show()
        }, cal.get(Calendar.YEAR), cal.get(Calendar.MONTH), cal.get(Calendar.DAY_OF_MONTH)).show()
    }

    private fun refreshList() {
        if (!::listBox.isInitialized) return
        listBox.removeAllViews()
        val list = Reminders.load(this)
        if (list.isEmpty()) {
            listBox.addView(Ui.muted(this, "No reminders yet.", 14f))
            return
        }
        val now = System.currentTimeMillis()
        // The reminders as ONE grouped card, a hairline between them.
        val card = Ui.listCard(this)
        list.forEachIndexed { i, r ->
            if (i > 0) card.addView(Ui.rowDivider(this, 16))
            val row = Ui.row(this)
            row.setPadding(Ui.dp(this, 16), Ui.dp(this, 11), Ui.dp(this, 6), Ui.dp(this, 11))
            row.layoutParams = Ui.matchWrap()
            val texts = Ui.col(this)
            texts.addView(Ui.text(this, r.text, 15.5f, Ui.TEXT))
            val passed = r.at <= now
            val whenLine = Ui.muted(this, formatWhen(r.at) + if (passed) " · Passed" else "", 13f)
            texts.addView(whenLine)
            row.addView(texts, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
            val del = Ui.iconBtn(this, R.drawable.ic_delete, Ui.ERROR_TEXT, 20, 44) {
                Reminders.delete(this, r.id)
                refreshList()
            }
            del.contentDescription = "Delete reminder"
            row.addView(del)
            card.addView(row)
        }
        listBox.addView(card)
    }

    private fun maybeAskNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        }
    }

    private fun formatWhen(at: Long): String =
        SimpleDateFormat("EEE, MMM d · h:mm a", Locale.US).format(at)

    companion object { private const val REQ_NOTIF = 51 }
}
