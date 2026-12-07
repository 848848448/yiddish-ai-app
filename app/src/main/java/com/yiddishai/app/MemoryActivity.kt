package com.yiddishai.app

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

/**
 * The Memory screen, opened from the drawer's Memory row: what the
 * AI remembers about the owner across chats. The facts live on the
 * server (see [Api.memoryList] / [Api.memoryAdd] /
 * [Api.memoryDelete]) — this screen is only list + add form: an
 * add row at the top (type a fact, tap Add — it is saved verbatim),
 * then the facts, newest first, each with a delete button. The
 * chat itself can add facts too ("געדענק אַז…" — MainActivity sends
 * those through /api/remember first); they show up here on the
 * next open or refresh.
 */
class MemoryActivity : Activity() {

    private lateinit var listBox: LinearLayout
    private lateinit var input: EditText

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        buildUi()
        refreshList()
    }

    private fun buildUi() {
        val sc = ScrollView(this)
        sc.setBackgroundColor(Ui.BG)
        val col = Ui.col(this)
        col.setPadding(Ui.dp(this, 22), Ui.dp(this, 26), Ui.dp(this, 22), Ui.dp(this, 22))
        sc.addView(col)
        setContentView(sc)

        val title = Ui.text(this, "Memory", 21f, Ui.TEXT, true)
        col.addView(title)
        col.addView(Ui.spacer(this, 4))
        col.addView(Ui.muted(this,
            "What Yiddish AI remembers about you — it uses these in every chat.",
            13.5f))
        col.addView(Ui.spacer(this, 18))

        // ---- add row: a fact, typed plainly, saved verbatim ----
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Remember something", 16f, Ui.TEXT, true))
        card.addView(Ui.spacer(this, 10))
        input = EditText(this)
        input.hint = "Type a fact about you…"
        input.textSize = 16f
        input.setTextColor(Ui.TEXT)
        input.setHintTextColor(Ui.MUTED)
        input.background = Ui.rounded(this, Ui.PILL, 12)
        input.setPadding(Ui.dp(this, 12), Ui.dp(this, 11), Ui.dp(this, 12), Ui.dp(this, 11))
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        card.addView(input)
        card.addView(Ui.button(this, "Add") {
            val fact = input.text.toString().trim()
            if (fact.isEmpty()) {
                Toast.makeText(this, "Write the fact first", Toast.LENGTH_SHORT).show()
                return@button
            }
            Api.memoryAdd(fact) { ok ->
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (ok) {
                        input.text.clear()
                        refreshList()
                    } else {
                        Toast.makeText(this, "Could not save that", Toast.LENGTH_SHORT).show()
                    }
                }
            }
        })
        col.addView(card)
        col.addView(Ui.spacer(this, 6))

        listBox = Ui.col(this)
        col.addView(listBox)

        col.addView(Ui.ghostButton(this, "Done") { finish() })
    }

    /** Reload the list from the server; a loading line stands in until it lands. */
    private fun refreshList() {
        if (!::listBox.isInitialized) return
        listBox.removeAllViews()
        listBox.addView(Ui.muted(this, "Loading…", 14f))
        Api.memoryList { facts ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                paintList(facts)
            }
        }
    }

    private fun paintList(facts: List<Api.MemoryFact>?) {
        if (!::listBox.isInitialized) return
        listBox.removeAllViews()
        if (facts == null) {
            listBox.addView(Ui.muted(this, "Could not load memory.", 14f))
            val retry = Ui.text(this, "Try again", 14.5f, Ui.ACCENT, true)
            retry.setPadding(0, Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 4))
            retry.isClickable = true
            retry.setOnClickListener { refreshList() }
            listBox.addView(retry)
            return
        }
        if (facts.isEmpty()) {
            listBox.addView(Ui.muted(this, "Nothing remembered yet.", 14f))
            return
        }
        for (f in facts) {
            val row = Ui.row(this)
            row.background = Ui.rounded(this, Ui.SURFACE, 14, Ui.STROKE)
            row.setPadding(Ui.dp(this, 14), Ui.dp(this, 11), Ui.dp(this, 6), Ui.dp(this, 11))
            row.layoutParams = Ui.matchWrap(0, Ui.dp(this, 8))
            val tv: TextView = Ui.text(this, f.text, 15.5f, Ui.TEXT)
            row.addView(tv, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
            val del = Ui.iconBtn(this, R.drawable.ic_delete, Ui.ERROR_TEXT, 20, 44) {
                Api.memoryDelete(f.id) { ok ->
                    runOnUiThread {
                        if (isFinishing) return@runOnUiThread
                        if (ok) refreshList()
                        else Toast.makeText(this, "Could not delete that", Toast.LENGTH_SHORT).show()
                    }
                }
            }
            del.contentDescription = "Forget this"
            row.addView(del)
            listBox.addView(row)
        }
    }
}
