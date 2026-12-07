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
 * די יידישע מוח — one chat screen, RTL Yiddish. Type a question or tap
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
    private lateinit var recBar: LinearLayout
    private lateinit var recLabel: TextView

    private lateinit var recorder: Recorder
    private var recording = false
    private val handler = Handler(Looper.getMainLooper())

    private val tick = object : Runnable {
        override fun run() {
            if (!recording) return
            val secs = ((SystemClock.elapsedRealtime() - recorder.startedAt) / 1000).toInt()
            recLabel.text = "● רעקאָרדירט… " + String.format(Locale.US, "%d:%02d", secs / 60, secs % 60)
            handler.postDelayed(this, 500)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        Ui.init(this)
        recorder = Recorder(this)
        buildUi()
        addBubble("שלום עליכם! איך בין די יידישע מוח. פרעג מיר עפעס אויף יידיש — שרייב עס, אדער דריק דעם גרויסן מיקראָפאָן־קנעפל און רעד אריין.", false)
        Update.check(this)
    }

    override fun onDestroy() {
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

        // ---- header ----
        val header = Ui.row(this)
        header.setBackgroundColor(Ui.BAR)
        header.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 12))
        header.layoutParams = Ui.matchWrap()
        val titleBox = Ui.col(this)
        val title = Ui.text(this, "די יידישע מוח", 20f, Ui.TEXT, true)
        titleBox.addView(title)
        titleBox.addView(Ui.muted(this, "רעד יידיש — איך פארשטיי אלעס", 12.5f))
        header.addView(titleBox, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
        val upd = FrameLayout(this)
        upd.background = Ui.circle(Ui.FIELD)
        val updIcon = Ui.icon(this, R.drawable.ic_update, Ui.MUTED, 24)
        updIcon.layoutParams = FrameLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24), Gravity.CENTER)
        upd.addView(updIcon)
        upd.setOnClickListener { UpdateActivity.open(this) }
        header.addView(upd, LinearLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44)))
        root.addView(header)

        // ---- messages ----
        scroll = ScrollView(this)
        scroll.setBackgroundColor(Ui.BG)
        scroll.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        messages = Ui.col(this)
        messages.layoutDirection = View.LAYOUT_DIRECTION_RTL
        messages.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12))
        scroll.addView(messages)
        root.addView(scroll)

        // ---- recording bar (hidden until the mic is live) ----
        recBar = Ui.row(this)
        recBar.setBackgroundColor(Ui.BAR)
        recBar.setPadding(Ui.dp(this, 16), Ui.dp(this, 8), Ui.dp(this, 16), Ui.dp(this, 8))
        recBar.layoutParams = Ui.matchWrap()
        val dot = View(this)
        dot.background = Ui.circle(Ui.RECORD_RED)
        recBar.addView(dot, LinearLayout.LayoutParams(Ui.dp(this, 12), Ui.dp(this, 12)))
        recLabel = Ui.text(this, "● רעקאָרדירט… 0:00", 15f, Ui.TEXT, true)
        recLabel.setPadding(Ui.dp(this, 10), 0, 0, 0)
        recBar.addView(recLabel, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
        recBar.addView(Ui.muted(this, "טיפּ נאָך אַ מאָל אויפֿן מיקראָפאָן צו ענדיקן", 12.5f))
        recBar.visibility = View.GONE
        root.addView(recBar)

        // ---- composer ----
        val bar = Ui.row(this)
        bar.setBackgroundColor(Ui.BAR)
        bar.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8))
        bar.layoutParams = Ui.matchWrap()

        input = EditText(this)
        input.hint = "שרייב א פראגע..."
        input.textSize = 16.5f
        input.setTextColor(Ui.TEXT)
        input.setHintTextColor(Ui.MUTED)
        input.background = Ui.rounded(this, Ui.FIELD, 24)
        input.setPadding(Ui.dp(this, 16), Ui.dp(this, 11), Ui.dp(this, 16), Ui.dp(this, 11))
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.maxLines = 4
        input.imeOptions = EditorInfo.IME_ACTION_SEND
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { sendText(); true } else false
        }
        bar.addView(input, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, mL = Ui.dp(this, 8), weight = 1f))

        val sendBtn = FrameLayout(this)
        sendBtn.background = Ui.circle(Ui.ACCENT)
        val sendIcon = Ui.icon(this, R.drawable.ic_send, Ui.ON_ACCENT, 22)
        sendIcon.scaleX = -1f   // the paper plane points left in RTL
        sendIcon.layoutParams = FrameLayout.LayoutParams(Ui.dp(this, 22), Ui.dp(this, 22), Gravity.CENTER)
        sendBtn.addView(sendIcon)
        sendBtn.setOnClickListener { sendText() }
        bar.addView(sendBtn, LinearLayout.LayoutParams(Ui.dp(this, 48), Ui.dp(this, 48)))

        // the heart of the app: one big mic button
        micBtn = FrameLayout(this)
        micBtn.background = Ui.circle(Ui.ACCENT)
        micIcon = Ui.icon(this, R.drawable.ic_mic, Ui.ON_ACCENT, 30)
        micIcon.layoutParams = FrameLayout.LayoutParams(Ui.dp(this, 30), Ui.dp(this, 30), Gravity.CENTER)
        micBtn.addView(micIcon)
        micBtn.setOnClickListener { onMicTap() }
        val micLp = LinearLayout.LayoutParams(Ui.dp(this, 64), Ui.dp(this, 64))
        micLp.setMargins(Ui.dp(this, 8), 0, 0, 0)
        bar.addView(micBtn, micLp)

        root.addView(bar)
    }

    // ================= bubbles =================
    private fun buildBubbleRow(text: String, mine: Boolean): Pair<LinearLayout, TextView> {
        val row = Ui.row(this)
        row.layoutParams = Ui.matchWrap(0, Ui.dp(this, 3))
        val tv = Ui.text(this, text, 16.5f, Ui.TEXT)
        tv.background = Ui.bubbleShape(this, if (mine) Ui.USER_BUBBLE else Ui.SURFACE, mine)
        tv.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10))
        tv.maxWidth = (resources.displayMetrics.widthPixels * 0.82).toInt()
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
        val (row, tv) = buildBubbleRow(text, mine)
        messages.addView(row)
        scrollDown()
        return tv
    }

    /** The user's spoken words belong BEFORE the thinking bubble they caused. */
    private fun insertUserBubbleBefore(anchor: TextView, text: String) {
        val anchorRow = anchor.parent as? View ?: return
        val idx = messages.indexOfChild(anchorRow)
        val (row, _) = buildBubbleRow(text, true)
        if (idx >= 0) messages.addView(row, idx) else messages.addView(row)
        scrollDown()
    }

    private fun addThinking(): TextView {
        val tv = addBubble(THINKING, false)
        tv.setTextColor(Ui.MUTED)
        return tv
    }

    private fun resolveBubble(tv: TextView, answer: String) {
        tv.text = answer
        tv.setTextColor(Ui.TEXT)
        scrollDown()
    }

    private fun failBubble(tv: TextView) {
        tv.text = ERROR_LINE
        tv.setTextColor(Ui.ERROR_TEXT)
        scrollDown()
    }

    private fun scrollDown() {
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    // ================= flows =================
    private fun sendText() {
        if (recording) return
        val msg = input.text.toString().trim()
        if (msg.isEmpty()) return
        input.text.clear()
        addBubble(msg, true)
        val thinking = addThinking()
        Api.chat(msg) { ans ->
            runOnUiThread { if (ans != null) resolveBubble(thinking, ans) else failBubble(thinking) }
        }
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
        recBar.visibility = if (on) View.VISIBLE else View.GONE
        micBtn.background = Ui.circle(if (on) Ui.RECORD_RED else Ui.ACCENT)
        micIcon.setImageResource(if (on) R.drawable.ic_stop else R.drawable.ic_mic)
        if (on) recLabel.text = "● רעקאָרדירט… 0:00"
    }

    companion object {
        private const val REQ_MIC = 41
        private const val THINKING = "טראַכט..."
        private const val ERROR_LINE = "עס האט נישט געארבעט. פרווו נאך א מאל."
    }
}
