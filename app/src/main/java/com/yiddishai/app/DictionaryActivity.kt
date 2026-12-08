package com.yiddishai.app

import android.app.Activity
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast

/**
 * The Dictionary screen, opened from the drawer's Dictionary row
 * (and from the chat's Word of the Day card, which hands it a word
 * through the "word" intent extra): our own Yiddish dictionary,
 * kept on the server (see [Api.word] / [Api.wordsList]).
 *
 * A word is asked of the brain exactly once; the entry — the
 * Yiddish meaning, the English translation, an example sentence
 * and similar words — is then served from the collection forever,
 * so the dictionary grows with every lookup and known words open
 * instantly and free. The top card is the lookup: type a word,
 * tap Look up (or the keyboard's search key), and the entry card
 * lands under it; similar words are chips that look themselves
 * up. Below, "In our dictionary" lists everything collected so
 * far — a tap looks the word up again, straight from the shelf.
 * A first-ever lookup can still fail on the brain's free daily
 * budget; that failure shows the same plain limit line the chat
 * shows, never raw error text.
 */
class DictionaryActivity : Activity() {

    private lateinit var scroll: ScrollView
    private lateinit var input: EditText
    private lateinit var entryBox: LinearLayout
    private lateinit var listBox: LinearLayout
    private var handle: Api.Handle? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        buildUi()
        refreshWords()
        // The Word of the Day card hands its word over: pre-fill
        // the field and look it up at once.
        val extra = intent?.getStringExtra("word")?.trim().orEmpty()
        if (extra.isNotEmpty()) {
            input.setText(extra)
            lookup(extra)
        }
    }

    override fun onDestroy() {
        handle?.cancel()
        super.onDestroy()
    }

    private fun buildUi() {
        val sc = ScrollView(this)
        sc.setBackgroundColor(Ui.BG)
        val col = Ui.col(this)
        col.setPadding(Ui.dp(this, 16), Ui.dp(this, 20), Ui.dp(this, 16), Ui.dp(this, 20))
        sc.addView(col)
        setContentView(sc)
        scroll = sc

        val title = Ui.text(this, "Dictionary", 21f, Ui.TEXT, true)
        col.addView(title)
        col.addView(Ui.spacer(this, 4))
        col.addView(Ui.muted(this,
            "Our own Yiddish dictionary — every word is looked up once, then kept here forever.",
            13.5f))
        col.addView(Ui.spacer(this, 18))

        // ---- lookup card: a word in, its entry out ----
        val card = Ui.card(this)
        card.addView(Ui.text(this, "Look up a word", 16f, Ui.TEXT, true))
        card.addView(Ui.spacer(this, 10))
        input = EditText(this)
        input.hint = "Type a Yiddish word"
        input.textSize = 16f
        input.setTextColor(Ui.TEXT)
        input.setHintTextColor(Ui.MUTED)
        input.background = Ui.rounded(this, Ui.PILL, 12)
        input.setPadding(Ui.dp(this, 12), Ui.dp(this, 11), Ui.dp(this, 12), Ui.dp(this, 11))
        input.inputType = InputType.TYPE_CLASS_TEXT
        input.maxLines = 1
        input.imeOptions = EditorInfo.IME_ACTION_SEARCH
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE) {
                submitInput()
                true
            } else false
        }
        card.addView(input)
        card.addView(Ui.button(this, "Look up") { submitInput() })
        col.addView(card)
        col.addView(Ui.spacer(this, 8))

        entryBox = Ui.col(this)
        col.addView(entryBox)

        val dt = Ui.sectionTitle(this, "In our dictionary")
        col.addView(dt, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT, mB = Ui.dp(this, 8)))
        listBox = Ui.col(this)
        col.addView(listBox)

        col.addView(Ui.ghostButton(this, "Done") { finish() })
    }

    /** The field's word, looked up; an empty field just says so. */
    private fun submitInput() {
        val w = input.text.toString().trim()
        if (w.isEmpty()) {
            Toast.makeText(this, "Type a word first", Toast.LENGTH_SHORT).show()
            return
        }
        lookup(w)
    }

    /**
     * Run one lookup: a loading line stands in the entry box until
     * the entry lands. A new lookup cancels the one before it, so
     * a slow answer can never land on top of a newer word.
     */
    private fun lookup(w: String) {
        val word = w.trim()
        if (word.isEmpty()) return
        handle?.cancel()
        val h = Api.Handle()
        handle = h
        entryBox.removeAllViews()
        entryBox.addView(Ui.muted(this, "Loading…", 14f))
        entryBox.addView(Ui.spacer(this, 8))
        Api.word(word, h) { entry ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                paintEntry(entry, word)
                // A fresh word joins the collection — show it below.
                if (entry != null) refreshWords()
            }
        }
    }

    private fun paintEntry(entry: Api.WordEntry?, word: String) {
        if (!::entryBox.isInitialized) return
        entryBox.removeAllViews()
        if (entry == null) {
            // The brain's free daily budget ran out: the same plain
            // line the chat shows. (A word already in the dictionary
            // still opens — only a brand-new one has to wait for
            // the reset.)
            if (Api.consumeDailyLimit()) {
                val t = Ui.text(this, DAILY_LIMIT_LINE, 15.5f, Ui.ERROR_TEXT)
                entryBox.addView(t)
                entryBox.addView(Ui.spacer(this, 14))
                return
            }
            entryBox.addView(Ui.muted(this, "Could not look that up. Try again.", 14f))
            val retry = Ui.text(this, "Try again", 14.5f, Ui.ACCENT, true)
            retry.setPadding(0, Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 4))
            retry.isClickable = true
            retry.setOnClickListener { lookup(word) }
            entryBox.addView(retry)
            entryBox.addView(Ui.spacer(this, 8))
            return
        }
        val card = Ui.card(this)
        card.addView(Ui.text(this, entry.word, 24f, Ui.TEXT, true))
        card.addView(Ui.spacer(this, 10))
        card.addView(entryLabel("Meaning"))
        card.addView(Ui.text(this, entry.meaning, 16f, Ui.TEXT))
        if (entry.english.isNotBlank()) {
            card.addView(Ui.spacer(this, 12))
            card.addView(entryLabel("English"))
            card.addView(Ui.text(this, entry.english, 16f, Ui.TEXT))
        }
        if (entry.example.isNotBlank()) {
            card.addView(Ui.spacer(this, 12))
            card.addView(entryLabel("Example"))
            card.addView(Ui.text(this, entry.example, 16f, Ui.TEXT))
        }
        if (entry.similar.isNotEmpty()) {
            card.addView(Ui.spacer(this, 14))
            card.addView(entryLabel("Similar words"))
            card.addView(Ui.spacer(this, 8))
            for (s in entry.similar) {
                val chip = Ui.chip(this, s) { pickWord(s) }
                val lp = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
                lp.setMargins(0, 0, 0, Ui.dp(this, 8))
                card.addView(chip, lp)
            }
        }
        entryBox.addView(card)
        entryBox.addView(Ui.spacer(this, 8))
    }

    /** A small muted bold label inside the entry card. */
    private fun entryLabel(s: String) = Ui.text(this, s, 12.5f, Ui.MUTED, true)

    /** A chip / list tap: the word goes into the field, the lookup runs, and the screen returns to the top where the entry lands. */
    private fun pickWord(w: String) {
        input.setText(w)
        lookup(w)
        scroll.fullScroll(View.FOCUS_UP)
    }

    // ================= the collected words =================

    /** Reload the collection from the server; a loading line stands in until it lands. */
    private fun refreshWords() {
        if (!::listBox.isInitialized) return
        listBox.removeAllViews()
        listBox.addView(Ui.muted(this, "Loading…", 14f))
        Api.wordsList { words ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                paintWords(words)
            }
        }
    }

    private fun paintWords(words: List<Api.WordRef>?) {
        if (!::listBox.isInitialized) return
        listBox.removeAllViews()
        if (words == null) {
            listBox.addView(Ui.muted(this, "Could not load the dictionary.", 14f))
            val retry = Ui.text(this, "Try again", 14.5f, Ui.ACCENT, true)
            retry.setPadding(0, Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 4))
            retry.isClickable = true
            retry.setOnClickListener { refreshWords() }
            listBox.addView(retry)
            return
        }
        if (words.isEmpty()) {
            listBox.addView(Ui.muted(this, "No words yet — look one up!", 14f))
            return
        }
        // The collected words as ONE grouped card, a hairline between them.
        val card = Ui.listCard(this)
        words.forEachIndexed { i, wr ->
            if (i > 0) card.addView(Ui.rowDivider(this, 16))
            val row = Ui.row(this)
            row.setPadding(Ui.dp(this, 16), Ui.dp(this, 11), Ui.dp(this, 16), Ui.dp(this, 11))
            row.layoutParams = Ui.matchWrap()
            val wv = Ui.text(this, wr.word, 15.5f, Ui.TEXT)
            row.addView(wv, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
            if (wr.english.isNotBlank()) {
                row.addView(Ui.text(this, wr.english, 13.5f, Ui.MUTED))
            }
            row.isClickable = true
            row.setOnClickListener { pickWord(wr.word) }
            card.addView(row)
        }
        listBox.addView(card)
    }

    companion object {
        // The chat's own daily-limit line (MainActivity's), word for word.
        private const val DAILY_LIMIT_LINE =
            "The free daily limit is used up — the brain rests until 7:00 PM, then it works again on its own."
    }
}
