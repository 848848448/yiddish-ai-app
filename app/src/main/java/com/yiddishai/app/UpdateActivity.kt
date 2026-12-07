package com.yiddishai.app

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import java.io.File
import java.util.Locale

/**
 * The updates screen — one proper home for the whole self-update flow
 * (the dispatch-app pattern): the version you have, a check you can run
 * any time, exactly what's new before you install, the download size up
 * front, a progress bar while it downloads, and a plain explanation if
 * Android asks for install permission. Opened from Settings, and by
 * the startup auto-check (only when an update actually exists).
 *
 * State handling: the screen has ONE stage container and every state
 * replaces the stage's whole content — exactly one state is ever on
 * screen (an earlier version let the "up to date" state draw over the
 * "checking" state for a moment). A generation counter makes stale
 * callbacks harmless, and download progress updates the existing
 * progress views in place instead of rebuilding the state.
 */
class UpdateActivity : Activity() {

    private enum class State { CHECKING, UP_TO_DATE, AVAILABLE, DOWNLOADING, PERMISSION, ERROR }

    private lateinit var stage: FrameLayout
    private var state: State = State.CHECKING
    private var available: Update.CheckResult.Available? = null
    private var downloadedApk: File? = null
    private var downloading = false
    private var gen = 0
    private var dlBar: ProgressBar? = null
    private var dlLabel: LinearLayout? = null
    @Volatile private var closed = false

    companion object {
        /** Open the screen fresh (it runs its own check). */
        fun open(act: Activity) {
            act.startActivity(Intent(act, UpdateActivity::class.java))
        }

        /** Open the screen with a check result already in hand (auto-check path). */
        fun intentFor(act: Activity, r: Update.CheckResult.Available): Intent {
            val i = Intent(act, UpdateActivity::class.java)
            i.putExtra("avail", true)
            i.putExtra("vname", r.versionName)
            i.putExtra("vcode", r.versionCode)
            i.putExtra("notes", r.notes)
            i.putExtra("size", r.sizeBytes)
            return i
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        buildUi()
        val ex = intent
        if (ex != null && ex.getBooleanExtra("avail", false)) {
            showAvailable(
                Update.CheckResult.Available(
                    ex.getStringExtra("vname") ?: "",
                    ex.getIntExtra("vcode", 0),
                    ex.getStringExtra("notes") ?: "",
                    ex.getLongExtra("size", -1L)
                )
            )
        } else {
            runCheck()
        }
    }

    override fun onDestroy() {
        closed = true
        super.onDestroy()
    }

    // ================= layout =================
    private fun buildUi() {
        val sc = ScrollView(this)
        sc.setBackgroundColor(Ui.BG)
        val col = Ui.col(this)
        col.setPadding(Ui.dp(this, 22), Ui.dp(this, 30), Ui.dp(this, 22), Ui.dp(this, 22))
        sc.addView(col)
        setContentView(sc)

        // header: the brand badge — same gradient mark as the launcher icon
        val badgeRow = Ui.row(this)
        badgeRow.gravity = Gravity.CENTER
        badgeRow.addView(Ui.brandBadge(this, 76))
        col.addView(badgeRow)
        val name = Ui.text(this, "Updates", 24f, Ui.TEXT, true)
        name.gravity = Gravity.CENTER
        name.setPadding(0, Ui.dp(this, 12), 0, 0)
        col.addView(name)
        val sub = Ui.muted(this, getString(R.string.app_name) + " · Your version: " + Update.currentVersionName(this), 14f)
        sub.gravity = Gravity.CENTER
        col.addView(sub)
        col.addView(Ui.spacer(this, 24))

        stage = FrameLayout(this)
        stage.layoutParams = Ui.matchWrap()
        col.addView(stage)
    }

    /** The one and only way state changes: swap the stage's whole content. */
    private fun setStage(s: State, content: View) {
        state = s
        dlBar = null
        dlLabel = null
        stage.removeAllViews()
        stage.addView(content)
    }

    /** A fresh vertical column for a state, with consistent spacing. */
    private fun stateCol(): LinearLayout {
        val c = Ui.col(this)
        c.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT)
        return c
    }

    // ================= states =================
    private fun runCheck() {
        downloadedApk = null   // a fresh check supersedes any earlier download
        val g = ++gen
        showChecking()
        Update.checkNow(this) { r ->
            if (g != gen || closed || isFinishing) return@checkNow
            when (r) {
                is Update.CheckResult.Available -> showAvailable(r)
                Update.CheckResult.UpToDate -> showUpToDate()
                Update.CheckResult.Failed -> showError()
            }
        }
    }

    private fun showChecking() {
        val c = stateCol()
        val pb = ProgressBar(this)
        pb.indeterminateTintList = ColorStateList.valueOf(Ui.ACCENT)
        val pbRow = Ui.row(this)
        pbRow.gravity = Gravity.CENTER
        pbRow.addView(pb)
        c.addView(pbRow)
        val t = Ui.text(this, "Checking for updates…", 16f, Ui.TEXT, true)
        t.gravity = Gravity.CENTER
        t.setPadding(0, Ui.dp(this, 12), 0, 0)
        c.addView(t)
        c.addView(Ui.spacer(this, 16))
        c.addView(Ui.ghostButton(this, "Close") { finish() })
        setStage(State.CHECKING, c)
    }

    private fun showUpToDate() {
        val c = stateCol()
        val row = Ui.row(this)
        row.gravity = Gravity.CENTER
        val badge = FrameLayout(this)
        badge.background = Ui.circle(Ui.ACCENT)
        val ic = Ui.icon(this, R.drawable.ic_check, Color.WHITE, 30)
        ic.layoutParams = FrameLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30), Gravity.CENTER)
        badge.addView(ic)
        row.addView(badge, LinearLayout.LayoutParams(Ui.dp(this, 56), Ui.dp(this, 56)))
        c.addView(row)
        val t = Ui.text(this, "You're up to date", 18f, Ui.TEXT, true)
        t.gravity = Gravity.CENTER
        t.setPadding(0, Ui.dp(this, 12), 0, 0)
        c.addView(t)
        val s = Ui.muted(this, "You have the latest version.", 14f)
        s.gravity = Gravity.CENTER
        c.addView(s)
        c.addView(Ui.spacer(this, 16))
        c.addView(Ui.ghostButton(this, "Check again") { runCheck() })
        c.addView(Ui.button(this, "Close") { finish() })
        setStage(State.UP_TO_DATE, c)
    }

    private fun showAvailable(r: Update.CheckResult.Available) {
        available = r
        val c = stateCol()
        c.addView(Ui.text(this, "Version " + r.versionName + " is ready", 19f, Ui.TEXT, true))
        if (r.sizeBytes > 0) {
            val sz = Ui.muted(this, "Download size: " + String.format(Locale.US, "%.1f MB", r.sizeBytes / 1048576.0), 13.5f)
            sz.setPadding(0, Ui.dp(this, 4), 0, 0)
            c.addView(sz)
        }
        if (r.notes.isNotBlank()) {
            val sec = Ui.text(this, "What's new", 16f, Ui.TEXT, true)
            sec.setPadding(0, Ui.dp(this, 14), 0, Ui.dp(this, 6))
            c.addView(sec)
            for (line in r.notes.lines()) {
                val s = line.trim().removePrefix("-").trim()
                if (s.isEmpty()) continue
                val brow = Ui.row(this)
                brow.gravity = Gravity.TOP
                val b = Ui.text(this, "•", 15f, Ui.ACCENT, true)
                b.setPadding(0, 0, Ui.dp(this, 8), 0)
                brow.addView(b)
                brow.addView(Ui.text(this, s, 14.5f, Ui.TEXT), Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
                brow.setPadding(0, Ui.dp(this, 2), 0, Ui.dp(this, 2))
                c.addView(brow)
            }
        }
        c.addView(Ui.spacer(this, 16))
        c.addView(Ui.button(this, "Update now") { startDownloadOrInstall() })
        c.addView(Ui.ghostButton(this, "Later") { finish() })
        setStage(State.AVAILABLE, c)
    }

    private fun showDownloading() {
        val c = stateCol()
        val labelBox = Ui.col(this)
        labelBox.addView(Ui.text(this, "Downloading…", 16f, Ui.TEXT, true))
        c.addView(labelBox)
        val pb = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal)
        pb.max = 100
        pb.isIndeterminate = true
        pb.progressTintList = ColorStateList.valueOf(Ui.ACCENT)
        pb.indeterminateTintList = ColorStateList.valueOf(Ui.ACCENT)
        pb.layoutParams = Ui.matchWrap(Ui.dp(this, 14), Ui.dp(this, 6))
        c.addView(pb)
        c.addView(Ui.muted(this, "The install screen opens when the download finishes.", 13.5f))
        c.addView(Ui.spacer(this, 16))
        c.addView(Ui.ghostButton(this, "Close") { finish() })
        setStage(State.DOWNLOADING, c)
        dlBar = pb
        dlLabel = labelBox
    }

    /** Progress arrives often — update the existing views, never rebuild the state. */
    private fun updateDownloading(pct: Int) {
        if (state != State.DOWNLOADING) return
        val pb = dlBar ?: return
        val box = dlLabel ?: return
        pb.isIndeterminate = pct < 0
        if (pct >= 0) pb.progress = pct
        box.removeAllViews()
        box.addView(Ui.text(this, if (pct >= 0) "Downloading… $pct%" else "Downloading…", 16f, Ui.TEXT, true))
    }

    private fun showPermissionNote() {
        val c = stateCol()
        c.addView(Ui.text(this, "One more step", 17f, Ui.TEXT, true))
        val body = Ui.text(this, "Android needs you to allow installs from this app. Allow it on the Settings screen that just opened, come back, and tap \"Update now\" again — the download is already here.", 14.5f, Ui.MUTED)
        body.setPadding(0, Ui.dp(this, 6), 0, 0)
        c.addView(body)
        c.addView(Ui.spacer(this, 16))
        c.addView(Ui.button(this, "Update now") { startDownloadOrInstall() })
        c.addView(Ui.ghostButton(this, "Later") { finish() })
        setStage(State.PERMISSION, c)
    }

    private fun showError() {
        val c = stateCol()
        c.addView(Ui.text(this, "Couldn't check — no connection. Try again.", 15.5f, Ui.TEXT))
        c.addView(Ui.spacer(this, 16))
        c.addView(Ui.button(this, "Try again") { runCheck() })
        c.addView(Ui.ghostButton(this, "Close") { finish() })
        setStage(State.ERROR, c)
    }

    // ================= download + install =================
    private fun startDownloadOrInstall() {
        val f = downloadedApk
        if (f != null && f.exists()) {
            doInstall(f)
        } else if (!downloading) {
            downloading = true
            showDownloading()
            Update.download(this,
                onProgress = { pct -> if (!closed && !isFinishing) updateDownloading(pct) },
                onDone = { file ->
                    downloading = false
                    if (!closed && !isFinishing) {
                        if (file != null) {
                            downloadedApk = file
                            doInstall(file)
                        } else {
                            showError()
                        }
                    }
                })
        }
    }

    private fun doInstall(f: File) {
        if (Update.install(this, f)) {
            finish()
        } else {
            showPermissionNote()
        }
    }
}
