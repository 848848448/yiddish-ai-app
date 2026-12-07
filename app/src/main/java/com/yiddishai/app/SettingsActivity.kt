package com.yiddishai.app

import android.app.Activity
import android.app.AlertDialog
import android.os.Bundle
import android.view.Gravity
import android.widget.ScrollView
import android.widget.Switch
import android.widget.Toast

/**
 * A simple Settings screen, opened from the drawer's bottom row:
 * the app name and version, a "Speak answers automatically" toggle
 * (stored in [Store]), a door into the updates screen, and a
 * "Clear all conversations" action (with a confirm) that wipes the
 * local history in [Store]. MainActivity notices the wipe through
 * Store's data-generation counter when it resumes.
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
        col.setPadding(Ui.dp(this, 22), Ui.dp(this, 30), Ui.dp(this, 22), Ui.dp(this, 22))
        sc.addView(col)
        setContentView(sc)

        val badgeRow = Ui.row(this)
        badgeRow.gravity = Gravity.CENTER
        badgeRow.addView(Ui.brandBadge(this, 64))
        col.addView(badgeRow)
        val name = Ui.text(this, getString(R.string.app_name), 21f, Ui.TEXT, true)
        name.gravity = Gravity.CENTER
        name.setPadding(0, Ui.dp(this, 12), 0, 0)
        col.addView(name)
        val ver = Ui.muted(this, "Version " + Update.currentVersionName(this), 14f)
        ver.gravity = Gravity.CENTER
        col.addView(ver)
        col.addView(Ui.spacer(this, 26))

        val title = Ui.text(this, "Settings", 18f, Ui.TEXT, true)
        col.addView(title)
        col.addView(Ui.spacer(this, 10))

        // Speak answers automatically — the phone's own voice reads each
        // new answer aloud as it lands. Off by default.
        val speakRow = Ui.row(this)
        speakRow.background = Ui.rounded(this, Ui.SURFACE, 14, Ui.STROKE)
        speakRow.setPadding(Ui.dp(this, 14), Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12))
        speakRow.layoutParams = Ui.matchWrap(0, Ui.dp(this, 10))
        val speakTexts = Ui.col(this)
        speakTexts.addView(Ui.text(this, "Speak answers automatically", 15.5f, Ui.TEXT))
        speakTexts.addView(Ui.muted(this, "Read each new answer aloud (Hebrew voice).", 12.5f))
        speakRow.addView(speakTexts, Ui.lp(0, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
        val speakSwitch = Switch(this)
        speakSwitch.isChecked = Store.speakAuto(this)
        speakSwitch.setOnCheckedChangeListener { _, checked -> Store.setSpeakAuto(this, checked) }
        speakRow.addView(speakSwitch)
        col.addView(speakRow)

        col.addView(Ui.button(this, "Check for updates") { UpdateActivity.open(this) })
        val clear = Ui.ghostButton(this, "Clear all conversations") { confirmClear() }
        clear.setTextColor(Ui.ERROR_TEXT)
        col.addView(clear)
        col.addView(Ui.ghostButton(this, "Done") { finish() })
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
