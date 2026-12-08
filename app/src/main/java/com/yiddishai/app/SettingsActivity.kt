package com.yiddishai.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast

/**
 * The Settings screen, opened from the drawer's Settings row —
 * grouped cards in the app's shared screen language (see [Ui]):
 *
 *  - Appearance: the theme (system / light / dark) and the answer
 *    text size. Both persist in [Store], resolve through [Theme],
 *    and apply at once — this screen rebuilds in the new look, and
 *    the chat screen re-resolves when it resumes.
 *  - Voice: "Speak answers automatically" (the phone's own voice
 *    reads each new answer aloud) and the speech speed, applied to
 *    [Speaker] the moment it changes.
 *  - Data: export every conversation as one shared text, and
 *    "Clear all conversations" (with a confirm) — MainActivity
 *    notices the wipe through Store's data-generation counter.
 *  - Admin: the door into [AdminActivity] (server status and the
 *    fixer's learned corrections).
 *  - About: the version, and the door into the updates screen.
 */
class SettingsActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        buildUi()
    }

    private fun buildUi() {
        val sc = ScrollView(this)
        sc.setBackgroundColor(Ui.BG)
        val col = Ui.col(this)
        col.setPadding(Ui.dp(this, 16), Ui.dp(this, 24), Ui.dp(this, 16), Ui.dp(this, 20))
        sc.addView(col)
        setContentView(sc)

        // ---- header: the brand mark and name ----
        val badgeRow = Ui.row(this)
        badgeRow.gravity = Gravity.CENTER
        badgeRow.addView(Ui.brandBadge(this, 56))
        col.addView(badgeRow)
        val name = Ui.text(this, getString(R.string.app_name), 19f, Ui.TEXT, true)
        name.gravity = Gravity.CENTER
        name.setPadding(0, Ui.dp(this, 10), 0, 0)
        col.addView(name)
        col.addView(Ui.spacer(this, 22))

        // ---- Appearance ----
        group(col, "Appearance") { card ->
            card.addView(Ui.settingsRow(this, R.drawable.ic_theme, "Theme",
                value = Theme.themeLabel(Store.themePref(this))) { pickTheme() })
            card.addView(Ui.rowDivider(this))
            card.addView(Ui.settingsRow(this, R.drawable.ic_text_size, "Answer size",
                value = Theme.sizeLabel(Store.textSizePref(this))) { pickTextSize() })
        }

        // ---- Voice ----
        group(col, "Voice") { card ->
            card.addView(speakAutoRow())
            card.addView(Ui.rowDivider(this))
            card.addView(Ui.settingsRow(this, R.drawable.ic_speaker, "Speech speed",
                subtitle = "How fast answers are read aloud",
                value = speedLabel(Store.speechRate(this))) { pickSpeechSpeed() })
        }

        // ---- Data ----
        group(col, "Data") { card ->
            card.addView(Ui.settingsRow(this, R.drawable.ic_share, "Export all conversations",
                subtitle = "Share every chat as one text") { exportAll() })
            card.addView(Ui.rowDivider(this))
            card.addView(Ui.settingsRow(this, R.drawable.ic_delete, "Clear all conversations",
                subtitle = "Delete every saved chat on this phone",
                iconColor = Ui.ERROR_TEXT, titleColor = Ui.ERROR_TEXT) { confirmClear() })
        }

        // ---- Admin ----
        group(col, "Admin") { card ->
            card.addView(Ui.settingsRow(this, R.drawable.ic_admin, "Admin",
                subtitle = "Server status and learned corrections") {
                startActivity(Intent(this, AdminActivity::class.java))
            })
        }

        // ---- About ----
        group(col, "About") { card ->
            card.addView(Ui.settingsRow(this, R.drawable.ic_chat, "Version",
                value = Update.currentVersionName(this)))
            card.addView(Ui.rowDivider(this))
            card.addView(Ui.settingsRow(this, R.drawable.ic_update, "Check for updates") {
                UpdateActivity.open(this)
            })
        }

        col.addView(Ui.ghostButton(this, "Done") { finish() })
    }

    /** One titled group: the section heading, then its card of rows. */
    private fun group(col: LinearLayout, title: String, fill: (LinearLayout) -> Unit) {
        val t = Ui.sectionTitle(this, title)
        col.addView(t, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT, mB = Ui.dp(this, 8)))
        val card = Ui.listCard(this)
        fill(card)
        col.addView(card)
        col.addView(Ui.spacer(this, 8))
    }

    /** The speak-answers switch row — a [Ui.settingsRow] with a switch where the value would go. */
    private fun speakAutoRow(): LinearLayout {
        val r = Ui.row(this)
        r.setPadding(Ui.dp(this, 14), Ui.dp(this, 11), Ui.dp(this, 14), Ui.dp(this, 11))
        r.layoutParams = Ui.matchWrap()
        r.addView(Ui.iconTile(this, R.drawable.ic_speaker))
        val texts = Ui.col(this)
        texts.setPadding(Ui.dp(this, 14), 0, 0, 0)
        texts.addView(Ui.text(this, "Speak answers automatically", 15.5f, Ui.TEXT))
        texts.addView(Ui.muted(this, "Read each new answer aloud (Hebrew voice).", 12.5f))
        r.addView(texts, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
        val sw = Switch(this)
        sw.isChecked = Store.speakAuto(this)
        sw.setOnCheckedChangeListener { _, checked -> Store.setSpeakAuto(this, checked) }
        r.addView(sw)
        return r
    }

    // ================= choices =================

    /** A single-choice dialog; picking an entry applies it at once and closes. */
    private fun choiceDialog(title: String, labels: Array<String>, current: Int, onPick: (Int) -> Unit) {
        AlertDialog.Builder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels, current) { d, which ->
                onPick(which)
                d.dismiss()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun pickTheme() {
        val prefs = arrayOf(Theme.SYSTEM, Theme.LIGHT, Theme.DARK)
        val labels = arrayOf("System", "Light", "Dark")
        choiceDialog("Theme", labels, prefs.indexOf(Store.themePref(this)).coerceAtLeast(0)) { which ->
            Store.setThemePref(this, prefs[which])
            Ui.init(this)   // this screen rebuilds in the new palette at once
            buildUi()
        }
    }

    private fun pickTextSize() {
        val prefs = arrayOf(Theme.SMALL, Theme.MEDIUM, Theme.LARGE)
        val labels = arrayOf("Small", "Medium", "Large")
        choiceDialog("Answer size", labels, prefs.indexOf(Store.textSizePref(this)).coerceAtLeast(0)) { which ->
            Store.setTextSizePref(this, prefs[which])
            Ui.init(this)
            buildUi()
        }
    }

    private fun speedLabel(rate: Float): String = when {
        rate < 1.0f -> "Slow"
        rate > 1.0f -> "Fast"
        else -> "Normal"
    }

    private fun pickSpeechSpeed() {
        val rates = floatArrayOf(0.85f, 1.0f, 1.15f)
        val labels = arrayOf("Slow", "Normal", "Fast")
        val current = rates.indexOfFirst { it == Store.speechRate(this) }
        choiceDialog("Speech speed", labels, if (current >= 0) current else 1) { which ->
            Store.setSpeechRate(this, rates[which])
            Speaker.setSpeechRate(rates[which])
            buildUi()
        }
    }

    // ================= data =================

    /** Every conversation as one plain text, shared — the Settings twin of the drawer's per-chat Share. */
    private fun exportAll() {
        val all = Store.load(this).filter { it.messages.isNotEmpty() }
        if (all.isEmpty()) {
            Toast.makeText(this, "No conversations yet", Toast.LENGTH_SHORT).show()
            return
        }
        val sb = StringBuilder()
        for (c in all) {
            sb.append("== ").append(c.title.ifBlank { "New chat" }).append(" ==\n\n")
            for (m in c.messages) {
                val who = if (m.role == "user") "You" else "Yiddish AI"
                val body = when {
                    m.photo != null && m.text.isBlank() -> "[photo]"
                    m.photo != null -> "[photo] " + m.text
                    m.doc != null && m.text.isBlank() -> "[document: " + m.docName.ifBlank { "file" } + "]"
                    m.doc != null -> "[document: " + m.docName.ifBlank { "file" } + "] " + m.text
                    else -> m.text
                }
                if (body.isBlank()) continue
                sb.append(who).append(": ").append(body).append("\n\n")
            }
        }
        shareText(sb.toString().trim())
    }

    private fun shareText(s: String) {
        val i = Intent(Intent.ACTION_SEND)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_TEXT, s)
        startActivity(Intent.createChooser(i, "Share"))
    }

    private fun confirmClear() {
        AlertDialog.Builder(this)
            .setTitle("Clear all conversations?")
            .setMessage("Every saved chat on this phone will be deleted. This cannot be undone.")
            .setPositiveButton("Clear all") { _, _ ->
                Store.clearAll(this)
                Toast.makeText(this, "All conversations cleared", Toast.LENGTH_SHORT).show()
                finish()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
