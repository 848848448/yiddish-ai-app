package com.yiddishai.app

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.content.ContextCompat
import java.util.Locale

/**
 * Yiddish AI — one chat screen, RTL Yiddish. Type a question or tap
 * the big mic button and speak: the worker hears it (Whisper), thinks
 * (the big free model) and answers in Yiddish. The conversation lives
 * in memory for the session. Errors surface as one short clean Yiddish
 * line — never raw error text.
 */
class MainActivity : Activity() {

    private lateinit var scroll: ScrollView
    private lateinit var messages: LinearLayout
    private lateinit var input: EditText
    private lateinit var micBtn: FrameLayout
    private lateinit var micIcon: ImageView
    private lateinit var recRow: LinearLayout
    private lateinit var recDot: View
    private lateinit var recTime: TextView
    private var emptyState: LinearLayout? = null

    private lateinit var recorder: Recorder
    private var recording = false
    private var pulseOn = true
    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            if (!recording) return
            val secs = ((SystemClock.elapsedRealtime() - recorder.startedAt) / 1000).toInt()
            recTime.text = String.format(Locale.US, "%d:%02d", secs / 60, secs % 60)
            pulseOn = !pulseOn
            recDot.alpha = if (pulseOn) 1f else 0.25f
            handler.postDelayed(this, 500)
        }
    }

    // ---- typing indicator: three dots that grow, inside the thinking bubble ----
    private var typingTv: TextView? = null
    private var typingFrame = 0
    private val typingTick = object : Runnable {
        override fun run() {
            val tv = typingTv ?: return
            typingFrame = (typingFrame + 1) % TYPING_FRAMES.size
            tv.text = TYPING_FRAMES[typingFrame]
            handler.postDelayed(this, 420)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        recorder = Recorder(this)
        buildUi()
        Update.check(this)
    }

    override fun onDestroy() {
        handler.removeCallbacks(typingTick)
        if (recording) {
            recording = false
            handler.removeCallbacks(tick)
            recorder.discard()
        }
        super.onDestroy()
    }

    // ================= layout =================
    private fun buildUi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.statusBarColor = Ui.BAR
            window.navigationBarColor = Ui.BG
        }
        val root = Ui.col(this)
        root.layoutDirection = View.LAYOUT_DIRECTION_RTL
        root.setBackgroundColor(Ui.BG)
        setContentView(root)

        // ---- top bar: brand badge + name, tasteful update icon ----
        val header = Ui.row(this)
        header.setBackgroundColor(Ui.BAR)
        header.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10))
        header.layoutParams = Ui.matchWrap()
        header.addView(Ui.brandBadge(this, 42))
        val titleBox = Ui.col(this)
        titleBox.setPadding(Ui.dp(this, 10), 0, 0, 0)
        titleBox.addView(Ui.text(this, getString(R.string.app_name), 18.5f, Ui.TEXT, true))
        titleBox.addView(Ui.muted(this, "רעד יידיש — איך פֿאַרשטיי אַלץ", 12f))
        header.addView(titleBox, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
        val upd = FrameLayout(this)
        val updDisc = View(this)
        updDisc.background = Ui.circle(Ui.FIELD)
        updDisc.layoutParams = FrameLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40), Gravity.CENTER)
        upd.addView(updDisc)
        val updIcon = Ui.icon(this, R.drawable.ic_update, Ui.MUTED, 22)
        updIcon.layoutParams = FrameLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22), Gravity.CENTER)
        upd.addView(updIcon)
        upd.setOnClickListener { UpdateActivity.open(this) }
        header.addView(upd, LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)))
        root.addView(header)
        val divider = View(this)
        divider.setBackgroundColor(Ui.STROKE)
        divider.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        root.addView(divider)

        // ---- messages ----
        scroll = ScrollView(this)
        scroll.setBackgroundColor(Ui.BG)
        scroll.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        messages = Ui.col(this)
        messages.layoutDirection = View.LAYOUT_DIRECTION_RTL
        messages.setPadding(Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 14), Ui.dp(this, 10))
        scroll.addView(messages)
        root.addView(scroll)
        buildEmptyState()

        // ---- composer zone ----
        val zone = Ui.col(this)
        zone.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 12))
        zone.layoutParams = Ui.matchWrap()
        root.addView(zone)

        // recording row (hidden until the mic is live): pulsing dot + timer + label
        recRow = Ui.row(this)
        recRow.setPadding(Ui.dp(this, 6), Ui.dp(this, 2), Ui.dp(this, 6), Ui.dp(this, 10))
        recRow.layoutParams = Ui.matchWrap()
        recDot = View(this)
        recDot.background = Ui.circle(Ui.RECORD_RED)
        recRow.addView(recDot, LinearLayout.LayoutParams(Ui.dp(this, 11), Ui.dp(this, 11)))
        recTime = Ui.text(this, "0:00", 15f, Ui.TEXT, true)
        recTime.setPadding(Ui.dp(this, 8), 0, 0, 0)
        recRow.addView(recTime)
        val recWord = Ui.text(this, "רעדט…", 15f, Ui.TEXT, true)
        recWord.setPadding(Ui.dp(this, 10), 0, 0, 0)
        recRow.addView(recWord)
        recRow.addView(Ui.filler(this))
        recRow.addView(Ui.muted(this, "טיפּ דעם מיקראָפאָן צו ענדיקן", 12.5f))
        recRow.visibility = View.GONE
        zone.addView(recRow)

        // the composer row: floating pill + the big mic beside it
        val bar = Ui.row(this)
        bar.gravity = Gravity.BOTTOM
        bar.layoutParams = Ui.matchWrap()
        zone.addView(bar)

        val pill = Ui.row(this)
        pill.gravity = Gravity.BOTTOM
        pill.background = Ui.rounded(this, Ui.FIELD, 26, Ui.STROKE)
        Ui.elev(this, pill, 3)
        pill.setPadding(Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4), Ui.dp(this, 4))
        bar.addView(pill, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))

        input = EditText(this)
        input.hint = "שרייב אַ פֿראַגע…"
        input.textSize = 16.5f
        input.setTextColor(Ui.TEXT)
        input.setHintTextColor(Ui.MUTED)
        input.background = null
        input.setPadding(Ui.dp(this, 12), Ui.dp(this, 9), Ui.dp(this, 4), Ui.dp(this, 9))
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.maxLines = 4
        input.imeOptions = EditorInfo.IME_ACTION_SEND
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { sendText(); true } else false
        }
        pill.addView(input, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))

        val sendBtn = FrameLayout(this)
        sendBtn.background = Ui.circle(Ui.ACCENT)
        Ui.elev(this, sendBtn, 2)
        val sendIcon = Ui.icon(this, R.drawable.ic_send, Ui.ON_ACCENT, 20)
        sendIcon.scaleX = -1f   // the paper plane points left in RTL
        sendIcon.layoutParams = FrameLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20), Gravity.CENTER)
        sendBtn.addView(sendIcon)
        sendBtn.setOnClickListener { sendText() }
        val sendLp = LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40))
        sendLp.setMargins(Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2), Ui.dp(this, 2))
        pill.addView(sendBtn, sendLp)

        // the heart of the app: one big mic button
        micBtn = FrameLayout(this)
        micBtn.background = Ui.circle(Ui.ACCENT)
        Ui.elev(this, micBtn, 4)
        micIcon = Ui.icon(this, R.drawable.ic_mic, Ui.ON_ACCENT, 28)
        micIcon.layoutParams = FrameLayout.LayoutParams(Ui.dp(this, 28), Ui.dp(this, 28), Gravity.CENTER)
        micBtn.addView(micIcon)
        micBtn.setOnClickListener { onMicTap() }
        val micLp = LinearLayout.LayoutParams(Ui.dp(this, 60), Ui.dp(this, 60))
        micLp.setMargins(Ui.dp(this, 10), 0, 0, 0)
        bar.addView(micBtn, micLp)
    }

    /** The welcome screen: brand mark, headline, and tappable example questions. */
    private fun buildEmptyState() {
        val box = Ui.col(this)
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.layoutDirection = View.LAYOUT_DIRECTION_RTL
        box.setPadding(Ui.dp(this, 8), Ui.dp(this, 30), Ui.dp(this, 8), 0)
        box.layoutParams = Ui.matchWrap()
        box.addView(Ui.brandBadge(this, 88))
        box.addView(Ui.spacer(this, 18))
        val head = Ui.text(this, "וואָס קען איך דיר העלפֿן?", 23f, Ui.TEXT, true)
        head.gravity = Gravity.CENTER
        box.addView(head)
        val sub = Ui.muted(this, "פרעג מיך עפּעס אויף יידיש — אָדער רעד אַרײַן מיטן מיקראָפאָן", 14f)
        sub.gravity = Gravity.CENTER
        sub.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), 0)
        box.addView(sub)
        box.addView(Ui.spacer(this, 24))
        for (q in EXAMPLES) {
            val chip = Ui.chip(this, q) { ask(q) }
            box.addView(chip, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, mB = Ui.dp(this, 10)))
        }
        messages.addView(box)
        emptyState = box
    }

    private fun hideEmptyState() {
        val box = emptyState ?: return
        emptyState = null
        messages.removeView(box)
    }

    // ================= bubbles =================
    private fun buildBubbleRow(text: String, mine: Boolean): Pair<LinearLayout, TextView> {
        val row = Ui.row(this)
        row.layoutParams = Ui.matchWrap(0, Ui.dp(this, 5))
        val tv = Ui.text(this, text, 16.5f, if (mine) Ui.USER_TEXT else Ui.TEXT)
        tv.background = Ui.bubbleShape(this, if (mine) Ui.USER_BUBBLE else Ui.SURFACE, mine)
        Ui.elev(this, tv, 1)
        tv.setPadding(Ui.dp(this, 14), Ui.dp(this, 11), Ui.dp(this, 14), Ui.dp(this, 11))
        tv.maxWidth = (resources.displayMetrics.widthPixels * 0.84).toInt()
        tv.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT)
        // In RTL the first child hugs the right edge: the user's bubble goes
        // first (right), the assistant's after a filler (left) — WhatsApp mirrored.
        if (mine) {
            row.addView(tv)
            row.addView(Ui.filler(this))
        } else {
            row.addView(Ui.filler(this))
            row.addView(tv)
        }
        return Pair(row, tv)
    }

    private fun addBubble(text: String, mine: Boolean): TextView {
        hideEmptyState()
        val (row, tv) = buildBubbleRow(text, mine)
        messages.addView(row)
        scrollDown()
        return tv
    }

    /** The user's spoken words belong BEFORE the thinking bubble they caused. */
    private fun insertUserBubbleBefore(anchor: TextView, text: String) {
        hideEmptyState()
        val anchorRow = anchor.parent as? View ?: return
        val idx = messages.indexOfChild(anchorRow)
        val (row, _) = buildBubbleRow(text, true)
        if (idx >= 0) messages.addView(row, idx) else messages.addView(row)
        scrollDown()
    }

    private fun addThinking(): TextView {
        val tv = addBubble(TYPING_FRAMES[0], false)
        tv.textSize = 17f
        tv.setTextColor(Ui.MUTED)
        typingTv = tv
        typingFrame = 0
        handler.removeCallbacks(typingTick)
        handler.postDelayed(typingTick, 420)
        return tv
    }

    private fun stopTyping(tv: TextView) {
        if (typingTv == tv) {
            typingTv = null
            handler.removeCallbacks(typingTick)
        }
        tv.textSize = 16.5f
    }

    private fun resolveBubble(tv: TextView, answer: String) {
        stopTyping(tv)
        tv.text = answer
        tv.setTextColor(Ui.TEXT)
        scrollDown()
    }

    private fun failBubble(tv: TextView) {
        stopTyping(tv)
        tv.text = ERROR_LINE
        tv.setTextColor(Ui.ERROR_TEXT)
        scrollDown()
    }

    private fun scrollDown() {
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    // ================= flows =================
    private fun ask(msg: String) {
        if (recording) return
        addBubble(msg, true)
        val thinking = addThinking()
        Api.chat(msg) { ans ->
            runOnUiThread { if (ans != null) resolveBubble(thinking, ans) else failBubble(thinking) }
        }
    }

    private fun sendText() {
        val msg = input.text.toString().trim()
        if (msg.isEmpty()) return
        input.text.clear()
        ask(msg)
    }

    private fun onMicTap() {
        if (recording) { stopAndSend(); return }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startRecording()
        } else {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQ_MIC)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_MIC) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                startRecording()
            } else {
                addBubble("איך דארף רשות פארן מיקראפאן, כדי צו הערן דיך. גיי צו סעטינגס און דערלויב דעם מיקראפאן פאר דער עפ.", false)
            }
        }
    }

    private fun startRecording() {
        recorder.onMaxReached = { runOnUiThread { if (recording) stopAndSend() } }
        if (!recorder.start()) {
            val tv = addThinking()
            failBubble(tv)
            return
        }
        recording = true
        paintRecording(true)
        handler.post(tick)
    }

    private fun stopAndSend() {
        if (!recording) return
        recording = false
        handler.removeCallbacks(tick)
        paintRecording(false)
        val f = recorder.stop()
        if (f == null) {
            val tv = addThinking()
            failBubble(tv)
            return
        }
        val thinking = addThinking()
        val bytes = try { f.readBytes() } catch (e: Exception) { null }
        if (bytes == null) { failBubble(thinking); return }
        Api.hear(bytes) { heard, answer ->
            runOnUiThread {
                when {
                    heard != null -> {
                        insertUserBubbleBefore(thinking, heard)
                        if (answer != null) resolveBubble(thinking, answer) else failBubble(thinking)
                    }
                    // The worker answers politely in Yiddish even when it
                    // heard nothing usable — show that, not the error line.
                    answer != null -> resolveBubble(thinking, answer)
                    else -> failBubble(thinking)
                }
            }
        }
    }

    private fun paintRecording(on: Boolean) {
        recRow.visibility = if (on) View.VISIBLE else View.GONE
        micBtn.background = Ui.circle(if (on) Ui.RECORD_RED else Ui.ACCENT)
        micIcon.setImageResource(if (on) R.drawable.ic_stop else R.drawable.ic_mic)
        if (on) {
            recTime.text = "0:00"
            pulseOn = true
            recDot.alpha = 1f
        }
    }

    companion object {
        private const val REQ_MIC = 41
        private const val ERROR_LINE = "עס האט נישט געארבעט. פרווו נאך א מאל."
        private val TYPING_FRAMES = arrayOf("●", "● ●", "● ● ●")
        private val EXAMPLES = listOf(
            "שרייב אַ בריוו צו מײַן באַלעבאָס",
            "וואָס איז די וועטער מאָרגן?",
            "איבערזעץ דאָס אויף ענגליש"
        )
    }
}
