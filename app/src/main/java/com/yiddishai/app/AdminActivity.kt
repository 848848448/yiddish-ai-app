package com.yiddishai.app

import android.app.Activity
import android.os.Bundle
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/**
 * The Admin screen, opened from Settings → Admin — the owner's
 * view of his server, in the same grouped-card language as the
 * other system screens:
 *
 *  - a Server card: on open it asks /api/stats — a plain database
 *    read on the server (no AI), so it answers even while the
 *    brain's free daily budget is used up — and shows Online plus
 *    the two counts: how many correction pairs the learning fixer
 *    has learned, and how many facts the memory holds;
 *  - a Learned corrections card: every pair from /api/fixes
 *    (what the hearer wrote → the Yiddish it should be), each
 *    with a delete button for a pair that was taught wrong.
 *
 * Nothing here calls /api/chat: this screen must work exactly
 * when the brain cannot.
 */
class AdminActivity : Activity() {

    private lateinit var statsBox: LinearLayout
    private lateinit var fixesBox: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        buildUi()
        loadStats()
        loadFixes()
    }

    private fun buildUi() {
        val sc = ScrollView(this)
        sc.setBackgroundColor(Ui.BG)
        val col = Ui.col(this)
        col.setPadding(Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20))
        sc.addView(col)
        setContentView(sc)

        val title = Ui.text(this, "Admin", 21f, Ui.TEXT, true)
        col.addView(title)
        col.addView(Ui.spacer(this, 4))
        col.addView(Ui.muted(this, "Your server, and what the voice fixer has learned.", 13.5f))
        col.addView(Ui.spacer(this, 18))

        val st = Ui.sectionTitle(this, "Server")
        col.addView(st, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT, mB = Ui.dp(this, 8)))
        statsBox = Ui.col(this)
        col.addView(statsBox)
        col.addView(Ui.spacer(this, 8))

        val ft = Ui.sectionTitle(this, "Learned corrections")
        col.addView(ft, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT, mB = Ui.dp(this, 8)))
        fixesBox = Ui.col(this)
        col.addView(fixesBox)
        col.addView(Ui.spacer(this, 6))

        col.addView(Ui.muted(this, "The brain's free daily limit resets at 7:00 PM.", 12.5f))
        col.addView(Ui.spacer(this, 10))
        col.addView(Ui.ghostButton(this, "Done") { finish() })
    }

    // ================= server status =================

    private fun loadStats() {
        if (!::statsBox.isInitialized) return
        statsBox.removeAllViews()
        val loading = Ui.listCard(this)
        val lr = Ui.row(this)
        lr.setPadding(Ui.dp(this, 14), Ui.dp(this, 11), Ui.dp(this, 14), Ui.dp(this, 11))
        lr.addView(Ui.muted(this, "Loading…", 14f))
        loading.addView(lr)
        statsBox.addView(loading)
        Api.stats { s ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                paintStats(s)
            }
        }
    }

    private fun paintStats(s: Api.Stats?) {
        if (!::statsBox.isInitialized) return
        statsBox.removeAllViews()
        val card = Ui.listCard(this)
        if (s == null) {
            val r = Ui.row(this)
            r.setPadding(Ui.dp(this, 14), Ui.dp(this, 11), Ui.dp(this, 14), Ui.dp(this, 11))
            r.addView(statusDot(Ui.ERROR_TEXT))
            val t = Ui.text(this, "Server: Unreachable", 15.5f, Ui.TEXT)
            t.setPadding(Ui.dp(this, 10), 0, 0, 0)
            r.addView(t)
            card.addView(r)
            val retryWrap = Ui.col(this)
            retryWrap.setPadding(Ui.dp(this, 14), Ui.dp(this, 2), Ui.dp(this, 14), Ui.dp(this, 4))
            retryWrap.addView(Ui.ghostButton(this, "Try again") { loadStats() })
            card.addView(retryWrap)
            statsBox.addView(card)
            return
        }
        val r = Ui.row(this)
        r.setPadding(Ui.dp(this, 14), Ui.dp(this, 11), Ui.dp(this, 14), Ui.dp(this, 11))
        r.addView(statusDot(Ui.ACCENT))
        val t = Ui.text(this, "Server: Online", 15.5f, Ui.TEXT, true)
        t.setPadding(Ui.dp(this, 10), 0, 0, 0)
        r.addView(t)
        card.addView(r)
        card.addView(Ui.rowDivider(this))
        card.addView(Ui.settingsRow(this, R.drawable.ic_check, "Learned corrections",
            value = s.fixes.toString()))
        card.addView(Ui.rowDivider(this))
        card.addView(Ui.settingsRow(this, R.drawable.ic_memory, "Remembered facts",
            value = s.memory.toString()))
        statsBox.addView(card)
    }

    /** A small filled circle in the status colour. */
    private fun statusDot(color: Int): android.view.View {
        val v = android.view.View(this)
        v.background = Ui.circle(color)
        v.layoutParams = LinearLayout.LayoutParams(Ui.dp(this, 10), Ui.dp(this, 10))
        return v
    }

    // ================= learned corrections =================

    private fun loadFixes() {
        if (!::fixesBox.isInitialized) return
        fixesBox.removeAllViews()
        fixesBox.addView(Ui.muted(this, "Loading…", 14f))
        Api.fixesList { fixes ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                paintFixes(fixes)
            }
        }
    }

    private fun paintFixes(fixes: List<Api.FixPair>?) {
        if (!::fixesBox.isInitialized) return
        fixesBox.removeAllViews()
        if (fixes == null) {
            fixesBox.addView(Ui.muted(this, "Could not load corrections.", 14f))
            val retry = Ui.text(this, "Try again", 14.5f, Ui.ACCENT, true)
            retry.setPadding(0, Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 4))
            retry.isClickable = true
            retry.setOnClickListener { loadFixes() }
            fixesBox.addView(retry)
            return
        }
        if (fixes.isEmpty()) {
            fixesBox.addView(Ui.muted(this, "No corrections yet.", 14f))
            return
        }
        val card = Ui.listCard(this)
        fixes.forEachIndexed { i, f ->
            if (i > 0) card.addView(Ui.rowDivider(this, 16))
            val row = Ui.row(this)
            row.gravity = Gravity.TOP
            row.setPadding(Ui.dp(this, 16), Ui.dp(this, 11), Ui.dp(this, 6), Ui.dp(this, 11))
            row.layoutParams = Ui.matchWrap()
            val texts = Ui.col(this)
            texts.addView(Ui.muted(this, f.heard, 12.5f))
            texts.addView(Ui.text(this, f.meant, 15.5f, Ui.TEXT))
            row.addView(texts, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
            val del = Ui.iconBtn(this, R.drawable.ic_delete, Ui.ERROR_TEXT, 20, 44) {
                Api.fixesDelete(f.id) { ok ->
                    runOnUiThread {
                        if (isFinishing) return@runOnUiThread
                        if (ok) loadFixes()
                        else Toast.makeText(this, "Could not delete that", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            del.contentDescription = "Forget this correction"
            row.addView(del)
            card.addView(row)
        }
        fixesBox.addView(card)
    }
}
