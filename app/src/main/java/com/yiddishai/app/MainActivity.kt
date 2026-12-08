package com.yiddishai.app

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Outline
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Yiddish AI — one chat screen, English UI, LTR, in the style of
 * today's AI apps. Type a question, speak it, or attach a photo or
 * a document: the worker hears (Whisper), sees (the vision model),
 * reads documents (text directly, PDF pages through the vision
 * model), thinks (the big free model) and answers in Yiddish —
 * streamed in word by word, and speakable aloud with the phone's
 * own voice. Conversations are saved automatically (see [Store])
 * and reopen from the side drawer; every turn — typed, spoken,
 * photo or document — carries the conversation history, so the AI
 * remembers what was said. A voice message that was heard wrong
 * can be taught better: long-press it and choose "Fix what I said"
 * (the server's learning fixer remembers the correction). A typed
 * message can be edited the same way (long-press → Edit), which
 * restarts the chat from that message. Asking for a reminder in
 * plain words ("דערמאָן מיך…") also sets a real reminder on the
 * phone, next to the chat answer. Saying "געדענק אַז…" in a chat
 * saves a fact to the cross-chat memory on the server (the Memory
 * screen in the drawer lists and deletes those facts). The drawer
 * also opens our own Dictionary — every word ever looked up, kept
 * on the server — and the empty state carries its Word of the Day
 * card when the day's entry exists. The drawer
 * manages the chats themselves too: a search field filters them,
 * and a long-press renames, pins, shares or deletes one. The
 * gallery can send up to three photos in one turn — each is read,
 * and one answer covers them all. Assistant answers render
 * through [RichText]: prose, bold, lists and fenced code panels
 * with their own Copy buttons, including while an answer is
 * streaming. Errors surface as one short clean line — never raw
 * error text; when the backend's free daily budget is used up,
 * that line says so plainly instead. The look itself is the
 * owner's: the theme and answer text size he picks in Settings
 * (see [Theme]) re-resolve here on resume, so they apply without
 * an app restart.
 */
class MainActivity : Activity() {

    private lateinit var scroll: ScrollView
    private lateinit var messagesBox: LinearLayout
    private lateinit var input: EditText
    private lateinit var attachBtn: FrameLayout
    private lateinit var micBtn: FrameLayout
    private lateinit var micIcon: ImageView
    private lateinit var sendBtn: FrameLayout
    private lateinit var stopBtn: FrameLayout
    private lateinit var recRow: LinearLayout
    private lateinit var recDot: View
    private lateinit var recTime: TextView
    private lateinit var drawer: LinearLayout
    private lateinit var drawerList: LinearLayout
    private lateinit var scrim: View
    private var emptyState: LinearLayout? = null

    /**
     * The Word of the Day entry, fetched once for the empty state
     * and cached here so re-renders show the card at once without
     * refetching. Null until a fetch lands — and stays null when
     * the fetch fails (the day's word not yet generated), in which
     * case the empty state simply has no card.
     */
    private var wotdEntry: Api.WordEntry? = null
    private var wotdFetching = false

    /** The drawer's search text; refreshDrawerList filters by it (title or any message). */
    private var drawerQuery = ""

    private lateinit var convs: MutableList<Store.Conversation>
    private lateinit var current: Store.Conversation
    private var storeGen = 0

    private var loading = false
    private var generation = 0
    private var handle: Api.Handle? = null
    private var thinkingRow: View? = null
    private var errorRow: View? = null
    private var lastAssistantRow: View? = null
    private var regenBtn: View? = null
    private var continueBtn: View? = null
    private var drawerOpen = false

    // ---- streaming state: the live answer row being filled word by word ----
    private var liveRow: View? = null
    private var liveBody: LinearLayout? = null
    private var liveCol: LinearLayout? = null
    private val streamText = StringBuilder()
    private var streamDirty = false

    private val streamTick = object : Runnable {
        override fun run() {
            val body = liveBody
            if (body != null && streamDirty) {
                RichText.renderInto(body, streamText.toString(), final = false)
                streamDirty = false
                scrollDown()
            }
            if (liveBody != null) handler.postDelayed(this, 60)
        }
    }

    // ---- speaking state: which answer is being read aloud right now ----
    private var speakingMsg: Store.Msg? = null
    private var speakingIv: ImageView? = null

    private var pendingCameraFile: File? = null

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

    // ---- typing indicator: three dots that grow, inside the thinking row ----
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
        Speaker.init(this)
        Speaker.onFinished = { id ->
            runOnUiThread {
                val m = speakingMsg
                if (m != null && speakId(m) == id) clearSpeakingUi()
            }
        }
        Speaker.onUnavailable = {
            runOnUiThread {
                if (speakingMsg != null) {
                    clearSpeakingUi()
                    Toast.makeText(this, "Voice is not available on this phone", Toast.LENGTH_SHORT).show()
                }
            }
        }
        convs = Store.load(this)
        storeGen = Store.dataGen(this)
        val savedId = Store.currentId(this)
        current = convs.firstOrNull { it.id == savedId }
            ?: convs.firstOrNull()
            ?: freshConversation()
        buildUi()
        renderConversation()
        refreshDrawerList()
        Update.check(this)
    }

    override fun onResume() {
        super.onResume()
        // Appearance may have changed in Settings (theme, text
        // size): if the freshly resolved look differs from the one
        // this screen was built with, re-resolve and rebuild, so
        // the choice applies without an app restart.
        if (Theme.isDark(this) != Ui.dark || Theme.textScale(this) != Ui.textScale) {
            Ui.init(this)
            buildUi()
            renderConversation()
            refreshDrawerList()
            refreshComposer()
        }
        // Settings may have cleared all conversations behind our back.
        if (Store.dataGen(this) != storeGen) {
            storeGen = Store.dataGen(this)
            cancelInFlight()
            convs = Store.load(this)
            current = convs.firstOrNull() ?: freshConversation()
            renderConversation()
            refreshDrawerList()
            refreshComposer()
        }
    }

    override fun onDestroy() {
        handler.removeCallbacks(typingTick)
        handler.removeCallbacks(streamTick)
        handle?.cancel()
        Speaker.shutdown()
        if (recording) {
            recording = false
            handler.removeCallbacks(tick)
            recorder.discard()
        }
        super.onDestroy()
    }

    override fun onBackPressed() {
        if (drawerOpen) closeDrawer() else super.onBackPressed()
    }

    private fun freshConversation(): Store.Conversation =
        Store.Conversation(System.currentTimeMillis(), "", mutableListOf(), System.currentTimeMillis())

    // ================= layout =================
    private fun buildUi() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            window.statusBarColor = Ui.BAR
            window.navigationBarColor = Ui.BG
        }
        val root = FrameLayout(this)
        root.setBackgroundColor(Ui.BG)
        setContentView(root)

        val main = Ui.col(this)
        main.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        root.addView(main)

        // ---- top bar: menu, name, new chat — flat, like today's AI apps ----
        val header = Ui.row(this)
        header.setPadding(Ui.dp(this, 4), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6))
        header.layoutParams = Ui.matchWrap()
        header.addView(Ui.iconBtn(this, R.drawable.ic_menu, Ui.TEXT, 24, 48) { openDrawer() })
        val title = Ui.text(this, getString(R.string.app_name), 17f, Ui.TEXT, true)
        header.addView(title, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, mL = Ui.dp(this, 2), weight = 1f))
        header.addView(Ui.iconBtn(this, R.drawable.ic_new_chat, Ui.TEXT, 23, 48) { newChat() })
        main.addView(header)

        // ---- messages ----
        scroll = ScrollView(this)
        scroll.setBackgroundColor(Ui.BG)
        scroll.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        messagesBox = Ui.col(this)
        messagesBox.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 16))
        scroll.addView(messagesBox)
        main.addView(scroll)

        // ---- composer zone ----
        val zone = Ui.col(this)
        zone.setPadding(Ui.dp(this, 12), Ui.dp(this, 4), Ui.dp(this, 12), Ui.dp(this, 12))
        zone.layoutParams = Ui.matchWrap()
        main.addView(zone)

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
        val recWord = Ui.text(this, "Listening…", 15f, Ui.TEXT, true)
        recWord.setPadding(Ui.dp(this, 10), 0, 0, 0)
        recRow.addView(recWord)
        recRow.addView(Ui.filler(this))
        recRow.addView(Ui.muted(this, "Tap the mic again to send", 12.5f))
        recRow.visibility = View.GONE
        zone.addView(recRow)

        // the composer: ONE floating pill — attach, field, mic, send, stop
        val pill = Ui.row(this)
        pill.gravity = Gravity.BOTTOM
        pill.background = Ui.rounded(this, Ui.PILL, 26)
        Ui.elev(this, pill, 3)   // a soft shadow lifts the pill off the background
        pill.setPadding(Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6), Ui.dp(this, 6))
        pill.layoutParams = Ui.matchWrap()
        zone.addView(pill)

        attachBtn = FrameLayout(this)
        val attachIcon = Ui.icon(this, R.drawable.ic_attach, Ui.TEXT, 23)
        attachIcon.layoutParams = FrameLayout.LayoutParams(Ui.dp(this, 23), Ui.dp(this, 23), Gravity.CENTER)
        attachBtn.addView(attachIcon)
        attachBtn.setOnClickListener { onAttachTap() }
        pill.addView(attachBtn, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)))

        input = EditText(this)
        input.hint = "Ask anything…"
        input.textSize = 16f
        input.setTextColor(Ui.TEXT)
        input.setHintTextColor(Ui.MUTED)
        input.background = null
        input.setPadding(Ui.dp(this, 10), Ui.dp(this, 9), Ui.dp(this, 4), Ui.dp(this, 9))
        input.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        input.maxLines = 4
        input.imeOptions = EditorInfo.IME_ACTION_SEND
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_SEND) { sendText(); true } else false
        }
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) { refreshComposer() }
        })
        pill.addView(input, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))

        micBtn = FrameLayout(this)
        micIcon = Ui.icon(this, R.drawable.ic_mic, Ui.TEXT, 24)
        micIcon.layoutParams = FrameLayout.LayoutParams(Ui.dp(this, 24), Ui.dp(this, 24), Gravity.CENTER)
        micBtn.addView(micIcon)
        micBtn.setOnClickListener { onMicTap() }
        pill.addView(micBtn, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)))

        sendBtn = FrameLayout(this)
        sendBtn.background = Ui.circle(Ui.SEND_BG)
        val sendIcon = Ui.icon(this, R.drawable.ic_arrow_up, Ui.SEND_FG, 20)
        sendIcon.layoutParams = FrameLayout.LayoutParams(Ui.dp(this, 20), Ui.dp(this, 20), Gravity.CENTER)
        sendBtn.addView(sendIcon)
        sendBtn.setOnClickListener { sendText() }
        sendBtn.visibility = View.GONE
        pill.addView(sendBtn, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)))

        stopBtn = FrameLayout(this)
        stopBtn.background = Ui.circle(Ui.SEND_BG)
        val stopIcon = Ui.icon(this, R.drawable.ic_stop, Ui.SEND_FG, 17)
        stopIcon.layoutParams = FrameLayout.LayoutParams(Ui.dp(this, 17), Ui.dp(this, 17), Gravity.CENTER)
        stopBtn.addView(stopIcon)
        stopBtn.setOnClickListener { stopInFlight() }
        stopBtn.visibility = View.GONE
        pill.addView(stopBtn, LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)))

        buildDrawer(root)
    }

    // ================= drawer =================
    private fun buildDrawer(root: FrameLayout) {
        scrim = View(this)
        scrim.setBackgroundColor(Color.argb(110, 0, 0, 0))
        scrim.alpha = 0f
        scrim.visibility = View.GONE
        scrim.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        scrim.setOnClickListener { closeDrawer() }
        root.addView(scrim)

        drawer = Ui.col(this)
        drawer.setBackgroundColor(Ui.DRAWER_BG)
        val dw = minOf(Ui.dp(this, 300), (resources.displayMetrics.widthPixels * 0.85).toInt())
        drawer.layoutParams = FrameLayout.LayoutParams(dw, FrameLayout.LayoutParams.MATCH_PARENT, Gravity.START)
        drawer.setPadding(0, 0, 0, Ui.dp(this, 10))

        // ---- brand header: the deep-green gradient, the mark in a
        // soft white circle, the name and a one-line promise ----
        val dh = Ui.col(this)
        dh.background = Ui.brandGradient(this, 0)
        dh.setPadding(Ui.dp(this, 18), Ui.dp(this, 20), Ui.dp(this, 18), Ui.dp(this, 16))
        val dhRow = Ui.row(this)
        val dhBadge = FrameLayout(this)
        dhBadge.background = Ui.circle(Color.argb(51, 255, 255, 255))
        val dhIcon = ImageView(this)
        dhIcon.setImageResource(R.drawable.ic_launcher_foreground)
        val dhPad = Ui.dp(this, 7)
        dhIcon.setPadding(dhPad, dhPad, dhPad, dhPad)
        dhIcon.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        dhBadge.addView(dhIcon)
        dhRow.addView(dhBadge, LinearLayout.LayoutParams(Ui.dp(this, 42), Ui.dp(this, 42)))
        val dhTexts = Ui.col(this)
        dhTexts.setPadding(Ui.dp(this, 12), 0, 0, 0)
        dhTexts.addView(Ui.text(this, getString(R.string.app_name), 17.5f, Color.WHITE, true))
        dhTexts.addView(Ui.text(this, "Ask anything — answers in Yiddish", 12.5f, Color.argb(215, 255, 255, 255)))
        dhRow.addView(dhTexts)
        dh.addView(dhRow)
        drawer.addView(dh)

        val ncWrap = Ui.col(this)
        ncWrap.setPadding(Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 12), Ui.dp(this, 8))
        val nc = Ui.row(this)
        nc.background = Ui.rounded(this, Ui.PILL, 12)
        nc.setPadding(Ui.dp(this, 12), Ui.dp(this, 11), Ui.dp(this, 12), Ui.dp(this, 11))
        nc.addView(Ui.icon(this, R.drawable.ic_new_chat, Ui.TEXT, 20))
        val nct = Ui.text(this, "New chat", 15f, Ui.TEXT, true)
        nct.setPadding(Ui.dp(this, 10), 0, 0, 0)
        nc.addView(nct)
        nc.isClickable = true
        nc.setOnClickListener { newChat() }
        ncWrap.addView(nc)
        drawer.addView(ncWrap)

        // ---- search: filters the chat list as he types ----
        val searchWrap = Ui.col(this)
        searchWrap.setPadding(Ui.dp(this, 12), 0, Ui.dp(this, 12), Ui.dp(this, 8))
        val search = EditText(this)
        search.hint = "Search chats"
        search.textSize = 15f
        search.setTextColor(Ui.TEXT)
        search.setHintTextColor(Ui.MUTED)
        search.background = Ui.rounded(this, Ui.PILL, 12)
        search.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 12), Ui.dp(this, 10))
        search.inputType = InputType.TYPE_CLASS_TEXT
        search.maxLines = 1
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
            override fun afterTextChanged(s: Editable?) {
                drawerQuery = s?.toString() ?: ""
                refreshDrawerList()
            }
        })
        searchWrap.addView(search)
        drawer.addView(searchWrap)

        val dScroll = ScrollView(this)
        dScroll.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f)
        drawerList = Ui.col(this)
        drawerList.setPadding(Ui.dp(this, 8), Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 6))
        dScroll.addView(drawerList)
        drawer.addView(dScroll)

        val divWrap = Ui.col(this)
        divWrap.setPadding(Ui.dp(this, 16), Ui.dp(this, 4), Ui.dp(this, 16), Ui.dp(this, 4))
        divWrap.addView(Ui.hairline(this))
        drawer.addView(divWrap)

        val dc = Ui.row(this)
        dc.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 6))
        dc.addView(Ui.icon(this, R.drawable.ic_book, Ui.TEXT, 21))
        val dct = Ui.text(this, "Dictionary", 15f, Ui.TEXT)
        dct.setPadding(Ui.dp(this, 10), 0, 0, 0)
        dc.addView(dct)
        dc.isClickable = true
        dc.setOnClickListener {
            closeDrawer()
            startActivity(Intent(this, DictionaryActivity::class.java))
        }
        drawer.addView(dc)
        drawer.addView(drawerDivider())

        val mm = Ui.row(this)
        mm.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 6))
        mm.addView(Ui.icon(this, R.drawable.ic_memory, Ui.TEXT, 21))
        val mmt = Ui.text(this, "Memory", 15f, Ui.TEXT)
        mmt.setPadding(Ui.dp(this, 10), 0, 0, 0)
        mm.addView(mmt)
        mm.isClickable = true
        mm.setOnClickListener {
            closeDrawer()
            startActivity(Intent(this, MemoryActivity::class.java))
        }
        drawer.addView(mm)
        drawer.addView(drawerDivider())

        val rm = Ui.row(this)
        rm.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 6))
        rm.addView(Ui.icon(this, R.drawable.ic_alarm, Ui.TEXT, 21))
        val rmt = Ui.text(this, "Reminders", 15f, Ui.TEXT)
        rmt.setPadding(Ui.dp(this, 10), 0, 0, 0)
        rm.addView(rmt)
        rm.isClickable = true
        rm.setOnClickListener {
            closeDrawer()
            startActivity(Intent(this, RemindersActivity::class.java))
        }
        drawer.addView(rm)
        drawer.addView(drawerDivider())

        val st = Ui.row(this)
        st.setPadding(Ui.dp(this, 16), Ui.dp(this, 12), Ui.dp(this, 16), Ui.dp(this, 6))
        st.addView(Ui.icon(this, R.drawable.ic_settings, Ui.TEXT, 21))
        val stt = Ui.text(this, "Settings", 15f, Ui.TEXT)
        stt.setPadding(Ui.dp(this, 10), 0, 0, 0)
        st.addView(stt)
        st.isClickable = true
        st.setOnClickListener {
            closeDrawer()
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        drawer.addView(st)

        drawer.visibility = View.INVISIBLE
        root.addView(drawer)
        drawer.post { if (!drawerOpen) drawer.translationX = -drawer.width.toFloat() }
    }

    /** A hairline between the drawer's pinned rows, indented to where the rows' text starts. */
    private fun drawerDivider(): LinearLayout {
        val wrap = Ui.col(this)
        wrap.setPadding(Ui.dp(this, 47), Ui.dp(this, 2), Ui.dp(this, 16), Ui.dp(this, 2))
        wrap.addView(Ui.hairline(this))
        return wrap
    }

    private fun openDrawer() {
        if (drawerOpen) return
        drawerOpen = true
        refreshDrawerList()
        scrim.visibility = View.VISIBLE
        drawer.visibility = View.VISIBLE
        scrim.animate().alpha(1f).setDuration(200).start()
        drawer.animate().translationX(0f).setDuration(240).start()
    }

    private fun closeDrawer() {
        if (!drawerOpen) return
        drawerOpen = false
        scrim.animate().alpha(0f).setDuration(180).start()
        drawer.animate().translationX(-drawer.width.toFloat()).setDuration(220)
            .withEndAction {
                if (!drawerOpen) {
                    drawer.visibility = View.INVISIBLE
                    scrim.visibility = View.GONE
                }
            }.start()
    }

    private fun refreshDrawerList() {
        if (!::drawerList.isInitialized) return
        drawerList.removeAllViews()
        if (convs.isEmpty()) {
            val t = Ui.muted(this, "No conversations yet", 13.5f)
            t.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), 0, 0)
            drawerList.addView(t)
            return
        }
        // The search text filters by title or any message; pinned
        // chats float above the rest (the sort is stable, so each
        // group stays newest-first, the order [convs] already keeps).
        val q = drawerQuery.trim()
        val visible = convs.filter { c ->
            q.isEmpty() || c.title.contains(q, ignoreCase = true) ||
                c.messages.any { it.text.contains(q, ignoreCase = true) }
        }.sortedByDescending { it.pinned }
        if (visible.isEmpty()) {
            val t = Ui.muted(this, "No chats match your search", 13.5f)
            t.setPadding(Ui.dp(this, 10), Ui.dp(this, 8), 0, 0)
            drawerList.addView(t)
            return
        }
        for (c in visible) {
            val row = Ui.row(this)
            row.setPadding(Ui.dp(this, 12), Ui.dp(this, 11), Ui.dp(this, 12), Ui.dp(this, 11))
            if (c === current) row.background = Ui.rounded(this, Ui.PILL, 10)
            row.layoutParams = Ui.matchWrap(0, Ui.dp(this, 2))
            if (c.pinned) {
                val pin = Ui.icon(this, R.drawable.ic_pin, Ui.MUTED, 14)
                pin.setPadding(0, 0, Ui.dp(this, 7), 0)
                row.addView(pin)
            }
            val t = Ui.text(this, c.title.ifBlank { "New chat" }, 15f, Ui.TEXT)
            t.maxLines = 1
            t.ellipsize = TextUtils.TruncateAt.END
            row.addView(t, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
            row.isClickable = true
            row.setOnClickListener { openConversation(c) }
            row.setOnLongClickListener { showConversationMenu(c); true }
            drawerList.addView(row)
        }
    }

    /**
     * Long-press on a drawer chat: Rename (a name he sets himself is
     * never auto-derived again — see Store.Conversation.customTitle),
     * Pin/Unpin (pinned chats sort above the rest), Share (the whole
     * chat as plain text) and Delete (with its confirmation).
     */
    private fun showConversationMenu(c: Store.Conversation) {
        val items = arrayOf(
            "Rename",
            if (c.pinned) "Unpin" else "Pin to top",
            "Share",
            "Delete"
        )
        AlertDialog.Builder(this)
            .setTitle(c.title.ifBlank { "New chat" })
            .setItems(items) { _, which ->
                when (which) {
                    0 -> showRenameDialog(c)
                    1 -> {
                        c.pinned = !c.pinned
                        Store.save(this, convs)
                        refreshDrawerList()
                    }
                    2 -> shareText(conversationTranscript(c))
                    else -> confirmDelete(c)
                }
            }
            .show()
    }

    /** The rename dialog: the current title, ready to change. An empty save hands the title back to the automatic first-message rule. */
    private fun showRenameDialog(c: Store.Conversation) {
        val box = Ui.col(this)
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), 0)
        val field = EditText(this)
        field.setText(c.title)
        field.textSize = 16f
        field.setTextColor(Ui.TEXT)
        field.setHintTextColor(Ui.MUTED)
        field.hint = "Conversation name"
        field.background = null
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        field.maxLines = 1
        field.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6))
        box.addView(field, Ui.matchWrap())
        AlertDialog.Builder(this)
            .setTitle("Rename conversation")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val name = field.text.toString().trim()
                c.title = name
                c.customTitle = name.isNotBlank()
                Store.save(this, convs)
                refreshDrawerList()
            }
            .setNegativeButton("Cancel", null)
            .show()
        field.setSelection(field.text.length)
    }

    /** The whole chat as plain text for the share sheet: "You:" / "Yiddish AI:" turns, code blocks kept as their text. */
    private fun conversationTranscript(c: Store.Conversation): String {
        val sb = StringBuilder()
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
        return sb.toString().trim()
    }

    // ================= conversations =================
    private fun persist() {
        current.updatedAt = System.currentTimeMillis()
        if (!convs.contains(current)) convs.add(current)
        convs.sortByDescending { it.updatedAt }
        Store.save(this, convs)
        Store.setCurrentId(this, current.id)
        refreshDrawerList()
    }

    private fun renderConversation() {
        messagesBox.removeAllViews()
        emptyState = null
        thinkingRow = null
        errorRow = null
        lastAssistantRow = null
        regenBtn = null
        continueBtn = null
        typingTv = null
        handler.removeCallbacks(typingTick)
        liveRow = null
        liveBody = null
        liveCol = null
        streamText.setLength(0)
        streamDirty = false
        handler.removeCallbacks(streamTick)
        if (current.messages.isEmpty()) {
            buildEmptyState()
            return
        }
        val lastAssistantIdx = current.messages.indexOfLast { it.role == "assistant" }
        current.messages.forEachIndexed { i, m ->
            if (m.role == "user") addUserRow(m)
            else addAssistantRow(m, withRegen = i == lastAssistantIdx)
        }
        scrollDown()
    }

    private fun newChat() {
        cancelInFlight()
        discardRecording()
        current = freshConversation()
        Store.setCurrentId(this, -1L)
        renderConversation()
        refreshDrawerList()
        refreshComposer()
        closeDrawer()
    }

    private fun openConversation(c: Store.Conversation) {
        if (c === current) { closeDrawer(); return }
        cancelInFlight()
        discardRecording()
        current = c
        Store.setCurrentId(this, c.id)
        renderConversation()
        refreshDrawerList()
        refreshComposer()
        closeDrawer()
    }

    private fun confirmDelete(c: Store.Conversation) {
        AlertDialog.Builder(this)
            .setTitle(c.title.ifBlank { "New chat" })
            .setMessage("Delete this conversation?")
            .setPositiveButton("Delete") { _, _ -> deleteConversation(c) }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun deleteConversation(c: Store.Conversation) {
        convs.remove(c)
        Store.save(this, convs)
        if (c === current) {
            cancelInFlight()
            val next = convs.firstOrNull()
            if (next != null) {
                current = next
                Store.setCurrentId(this, next.id)
            } else {
                current = freshConversation()
                Store.setCurrentId(this, -1L)
            }
            renderConversation()
            refreshComposer()
        }
        refreshDrawerList()
        Toast.makeText(this, "Conversation deleted", Toast.LENGTH_SHORT).show()
    }

    // ================= empty state =================
    private fun buildEmptyState() {
        val box = Ui.col(this)
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.setPadding(Ui.dp(this, 16), Ui.dp(this, 36), Ui.dp(this, 16), 0)
        box.layoutParams = Ui.matchWrap()
        box.addView(Ui.brandCircle(this, 88))
        box.addView(Ui.spacer(this, 20))
        val head = Ui.text(this, "What can I help with?", 24f, Ui.TEXT, true)
        head.gravity = Gravity.CENTER
        box.addView(head)
        val sub = Ui.muted(this, "Type a question, tap the mic and speak, or attach a photo or a document. I answer in Yiddish.", 14f)
        sub.gravity = Gravity.CENTER
        sub.setPadding(Ui.dp(this, 8), Ui.dp(this, 8), Ui.dp(this, 8), 0)
        box.addView(sub)
        box.addView(Ui.spacer(this, 26))
        for (q in EXAMPLES) {
            val chip = Ui.chip(this, q) { sendUser(q) }
            box.addView(chip, Ui.lp(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT, mB = Ui.dp(this, 10)))
        }
        // The Word of the Day card, under the chips — only once an
        // entry exists; while the fetch is out (or has failed)
        // there is simply nothing here, exactly as before.
        val wotd = wotdEntry
        if (wotd != null) box.addView(buildWotdCard(wotd)) else fetchWordOfDay(box)
        messagesBox.addView(box)
        emptyState = box
    }

    /**
     * Fetch the Word of the Day for this empty state, once per
     * show; the entry is cached in [wotdEntry], so a rebuilt empty
     * state paints the card at once. Every failure is silent: no
     * card, no placeholder, no error — the empty state just stays
     * what it was.
     */
    private fun fetchWordOfDay(box: LinearLayout) {
        if (wotdFetching || wotdEntry != null) return
        wotdFetching = true
        Api.wordOfDay { entry ->
            runOnUiThread {
                wotdFetching = false
                if (entry == null || isFinishing) return@runOnUiThread
                wotdEntry = entry
                // Paint it only if this empty state is still the
                // one on screen — a chat may have started since.
                if (emptyState === box) box.addView(buildWotdCard(entry))
            }
        }
    }

    /**
     * The Word of the Day card: the small label, the word, its
     * English translation and the example sentence. A tap opens
     * the Dictionary screen on this word's full entry.
     */
    private fun buildWotdCard(entry: Api.WordEntry): View {
        val wrap = Ui.col(this)
        wrap.layoutParams = Ui.matchWrap()
        wrap.addView(Ui.spacer(this, 16))
        val card = Ui.card(this)
        card.addView(Ui.text(this, "WORD OF THE DAY", 12f, Ui.ACCENT, true))
        card.addView(Ui.spacer(this, 6))
        card.addView(Ui.text(this, entry.word, 22f, Ui.TEXT, true))
        if (entry.english.isNotBlank()) {
            card.addView(Ui.muted(this, entry.english, 14f))
        }
        if (entry.example.isNotBlank()) {
            card.addView(Ui.spacer(this, 8))
            card.addView(Ui.text(this, entry.example, 15f, Ui.TEXT))
        }
        card.isClickable = true
        card.setOnClickListener {
            val i = Intent(this, DictionaryActivity::class.java)
            i.putExtra("word", entry.word)
            startActivity(i)
        }
        wrap.addView(card)
        return wrap
    }

    private fun hideEmptyState() {
        val box = emptyState ?: return
        emptyState = null
        messagesBox.removeView(box)
    }

    // ================= message rows =================
    private fun buildUserRow(msg: Store.Msg): View {
        if (msg.photo != null) return buildPhotoUserRow(msg)
        if (msg.doc != null) return buildDocUserRow(msg)
        val row = Ui.row(this)
        row.layoutParams = Ui.matchWrap(0, Ui.dp(this, 8))
        val tv = Ui.text(this, msg.text, 16f * Ui.textScale, Ui.USER_TEXT)
        tv.background = Ui.bubbleShape(this, Ui.USER_BUBBLE, true)
        Ui.elev(this, tv, 1)   // a very subtle shadow under the bubble
        tv.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10))
        tv.maxWidth = (resources.displayMetrics.widthPixels * 0.85).toInt()
        tv.setOnLongClickListener { onUserLongPress(msg); true }
        row.addView(Ui.filler(this))
        row.addView(tv)
        return row
    }

    /** One rounded photo thumbnail (tap for full screen), shared by the single- and multi-photo rows. */
    private fun photoThumbView(path: String, bmp: android.graphics.Bitmap, sizeDp: Int): ImageView {
        val iv = ImageView(this)
        val size = Ui.dp(this, sizeDp)
        iv.layoutParams = LinearLayout.LayoutParams(size, size)
        iv.scaleType = ImageView.ScaleType.CENTER_CROP
        iv.setImageBitmap(bmp)
        iv.clipToOutline = true
        iv.outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, outline: Outline) {
                outline.setRoundRect(0, 0, v.width, v.height, Ui.dp(this@MainActivity, 16).toFloat())
            }
        }
        iv.isClickable = true
        iv.setOnClickListener { showFullPhoto(path) }
        return iv
    }

    /**
     * A photo turn: the photo (rounded thumbnail, tap for full
     * screen) with the typed question under it. A multi-photo turn
     * shows its photos as a row of smaller thumbnails instead —
     * each still opens full screen on its own.
     */
    private fun buildPhotoUserRow(msg: Store.Msg): View {
        val paths = msg.photoPaths()
        val row = Ui.row(this)
        row.layoutParams = Ui.matchWrap(0, Ui.dp(this, 8))
        val col = Ui.col(this)
        col.gravity = Gravity.END
        if (paths.size > 1) {
            val strip = Ui.row(this)
            var shown = 0
            for (p in paths) {
                val bmp = Photos.thumbnail(p, 360) ?: continue
                val iv = photoThumbView(p, bmp, 84)
                if (shown > 0) {
                    val lp = iv.layoutParams as LinearLayout.LayoutParams
                    lp.marginStart = Ui.dp(this, 6)
                    iv.layoutParams = lp
                }
                strip.addView(iv)
                shown++
            }
            if (shown > 0) col.addView(strip)
            else col.addView(photoPlaceholder())
        } else {
            val path = paths.firstOrNull() ?: ""
            val bmp = Photos.thumbnail(path, 540)
            if (bmp != null) {
                col.addView(photoThumbView(path, bmp, 180))
            } else {
                col.addView(photoPlaceholder())
            }
        }
        if (msg.text.isNotBlank()) {
            val tv = Ui.text(this, msg.text, 16f * Ui.textScale, Ui.USER_TEXT)
            tv.background = Ui.bubbleShape(this, Ui.USER_BUBBLE, true)
            Ui.elev(this, tv, 1)   // a very subtle shadow under the bubble
            tv.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10))
            tv.maxWidth = (resources.displayMetrics.widthPixels * 0.85).toInt()
            tv.setOnLongClickListener { onUserLongPress(msg); true }
            col.addView(tv, Ui.matchWrap(Ui.dp(this, 6), 0))
        }
        row.addView(Ui.filler(this))
        row.addView(col)
        return row
    }

    /** The calm stand-in when a stored photo file is gone. */
    private fun photoPlaceholder(): TextView {
        val ph = Ui.text(this, "Photo", 14f, Ui.MUTED)
        ph.gravity = Gravity.CENTER
        ph.background = Ui.rounded(this, Ui.PILL, 16)
        ph.layoutParams = LinearLayout.LayoutParams(Ui.dp(this, 180), Ui.dp(this, 120))
        return ph
    }

    /** A document turn: a file chip (icon + name + kind line) with the typed question under it — the photo row's layout. */
    private fun buildDocUserRow(msg: Store.Msg): View {
        val row = Ui.row(this)
        row.layoutParams = Ui.matchWrap(0, Ui.dp(this, 8))
        val col = Ui.col(this)
        col.gravity = Gravity.END
        val chip = Ui.row(this)
        chip.background = Ui.rounded(this, Ui.PILL, 16)
        chip.setPadding(Ui.dp(this, 12), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10))
        chip.addView(Ui.icon(this, R.drawable.ic_doc, Ui.ACCENT, 30))
        val texts = Ui.col(this)
        texts.setPadding(Ui.dp(this, 10), 0, 0, 0)
        val nameTv = Ui.text(this, msg.docName.ifBlank { "Document" }, 15f, Ui.TEXT, true)
        nameTv.maxLines = 1
        nameTv.ellipsize = TextUtils.TruncateAt.END
        nameTv.maxWidth = Ui.dp(this, 210)
        texts.addView(nameTv)
        texts.addView(Ui.muted(this, docSubtitle(msg), 12.5f))
        chip.addView(texts)
        col.addView(chip)
        if (msg.text.isNotBlank()) {
            val tv = Ui.text(this, msg.text, 16f * Ui.textScale, Ui.USER_TEXT)
            tv.background = Ui.bubbleShape(this, Ui.USER_BUBBLE, true)
            Ui.elev(this, tv, 1)   // a very subtle shadow under the bubble
            tv.setPadding(Ui.dp(this, 14), Ui.dp(this, 10), Ui.dp(this, 14), Ui.dp(this, 10))
            tv.maxWidth = (resources.displayMetrics.widthPixels * 0.85).toInt()
            tv.setOnLongClickListener { onUserLongPress(msg); true }
            col.addView(tv, Ui.matchWrap(Ui.dp(this, 6), 0))
        }
        row.addView(Ui.filler(this))
        row.addView(col)
        return row
    }

    /** The chip's second line: "PDF · N pages" for a PDF (the count reads from the stored file), "Text document" otherwise. */
    private fun docSubtitle(msg: Store.Msg): String {
        if (Docs.isPdf(msg.docName)) {
            val n = msg.doc?.let { Docs.pageCount(File(it)) } ?: 0
            return if (n > 0) "PDF · $n page" + (if (n == 1) "" else "s") else "PDF"
        }
        return "Text document"
    }

    private fun showFullPhoto(path: String) {
        val bmp = Photos.fullBitmap(path) ?: return
        val dlg = Dialog(this)
        val iv = ImageView(this)
        iv.setImageBitmap(bmp)
        iv.scaleType = ImageView.ScaleType.FIT_CENTER
        iv.setBackgroundColor(Color.BLACK)
        iv.setOnClickListener { dlg.dismiss() }
        dlg.setContentView(iv)
        dlg.window?.setLayout(
            android.view.WindowManager.LayoutParams.MATCH_PARENT,
            android.view.WindowManager.LayoutParams.MATCH_PARENT
        )
        dlg.show()
    }

    private fun addUserRow(msg: Store.Msg) {
        hideEmptyState()
        messagesBox.addView(buildUserRow(msg))
    }

    /** The assistant's shell: small brand mark + a content column. Answers are plain text, ChatGPT-style. */
    private fun assistantShell(): Pair<LinearLayout, LinearLayout> {
        val row = Ui.row(this)
        row.gravity = Gravity.TOP
        row.layoutParams = Ui.matchWrap(0, Ui.dp(this, 8))
        row.addView(Ui.brandBadge(this, 26))
        val col = Ui.col(this)
        col.setPadding(Ui.dp(this, 10), Ui.dp(this, 1), 0, 0)
        row.addView(col, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
        return Pair(row, col)
    }

    private fun addAssistantRow(msg: Store.Msg, withRegen: Boolean) {
        hideEmptyState()
        val (row, col) = assistantShell()
        val body = RichText.render(this, msg.text, final = true)
        setAnswerLongPress(body, msg.text)
        col.addView(body)
        attachAnswerActions(col, msg, withRegen)
        messagesBox.addView(row)
        lastAssistantRow = row
    }

    /** Long-press anywhere in a rendered answer copies the raw answer, except on a code Copy control. */
    private fun setAnswerLongPress(view: View, raw: String) {
        if (view.tag == RichText.COPY_TAG) return
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) setAnswerLongPress(view.getChildAt(i), raw)
            return
        }
        view.setOnLongClickListener { copyText(raw); true }
    }

    /** Copy · Share · Speak (· Regenerate · Continue on the latest answer) under an answer. */
    private fun attachAnswerActions(col: LinearLayout, msg: Store.Msg, withRegen: Boolean) {
        val actions = Ui.row(this)
        actions.addView(Ui.actionBtn(this, R.drawable.ic_copy, "Copy") { copyText(msg.text) })
        actions.addView(Ui.actionBtn(this, R.drawable.ic_share, "Share") { shareText(msg.text) })
        actions.addView(buildSpeakBtn(msg))
        if (withRegen) {
            val rb = Ui.actionBtn(this, R.drawable.ic_refresh, "Regenerate") { regenerate() }
            actions.addView(rb)
            regenBtn = rb
            val cb = Ui.actionBtn(this, R.drawable.ic_play, "Continue") { continueAnswer() }
            actions.addView(cb)
            continueBtn = cb
        }
        col.addView(actions)
    }

    private fun addThinkingRow(): LinearLayout {
        hideEmptyState()
        val (row, col) = assistantShell()
        val tv = Ui.text(this, TYPING_FRAMES[0], 16f, Ui.MUTED)
        col.addView(tv)
        messagesBox.addView(row)
        typingTv = tv
        typingFrame = 0
        handler.removeCallbacks(typingTick)
        handler.postDelayed(typingTick, 420)
        thinkingRow = row
        scrollDown()
        return row
    }

    private fun removeThinking(row: View) {
        if (typingTv != null) {
            typingTv = null
            handler.removeCallbacks(typingTick)
        }
        messagesBox.removeView(row)
        if (thinkingRow === row) thinkingRow = null
    }

    private fun addErrorRow() {
        hideEmptyState()
        val (row, col) = assistantShell()
        // The backend's free daily budget ran out: say that plainly
        // (and offer no retry — retrying cannot help until it resets).
        if (Api.consumeDailyLimit()) {
            col.addView(Ui.text(this, DAILY_LIMIT_LINE, 16f, Ui.ERROR_TEXT))
            messagesBox.addView(row)
            errorRow = row
            scrollDown()
            return
        }
        col.addView(Ui.text(this, ERROR_LINE, 16f, Ui.ERROR_TEXT))
        val retry = Ui.text(this, "Try again", 14.5f, Ui.ACCENT, true)
        retry.setPadding(0, Ui.dp(this, 6), Ui.dp(this, 8), Ui.dp(this, 4))
        retry.isClickable = true
        retry.setOnClickListener { retryAfterError() }
        col.addView(retry)
        messagesBox.addView(row)
        errorRow = row
    }

    /** A plain assistant-style note that is NOT saved (e.g. the mic-permission explanation). */
    private fun addNoticeRow(text: String) {
        hideEmptyState()
        val (row, col) = assistantShell()
        col.addView(Ui.text(this, text, 16f, Ui.TEXT))
        messagesBox.addView(row)
        scrollDown()
    }

    /** Only the latest answer keeps Regenerate/Continue — strip them from the previous one. */
    private fun stripRegen() {
        val rb = regenBtn
        regenBtn = null
        if (rb != null) (rb.parent as? ViewGroup)?.removeView(rb)
        val cb = continueBtn
        continueBtn = null
        if (cb != null) (cb.parent as? ViewGroup)?.removeView(cb)
    }

    private fun scrollDown() {
        scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }
    }

    // ================= speaking =================
    private fun speakId(msg: Store.Msg): String = "a" + System.identityHashCode(msg)

    private fun buildSpeakBtn(msg: Store.Msg): FrameLayout {
        val isSpeaking = speakingMsg === msg
        lateinit var btn: FrameLayout
        btn = Ui.actionBtn(this, if (isSpeaking) R.drawable.ic_stop else R.drawable.ic_speaker, "Speak") {
            toggleSpeak(msg, btn)
        }
        if (isSpeaking) speakingIv = btn.getChildAt(0) as? ImageView
        return btn
    }

    private fun toggleSpeak(msg: Store.Msg, btn: FrameLayout) {
        if (speakingMsg === msg) {
            Speaker.stop()   // Speaker.onFinished flips the icon back
            return
        }
        val toSpeak = RichText.speakableText(msg.text)
        if (toSpeak.isBlank()) return   // code-only answers have nothing to read aloud
        if (!Speaker.speak(speakId(msg), toSpeak)) {
            Toast.makeText(this, "Voice is not available on this phone", Toast.LENGTH_SHORT).show()
            return
        }
        clearSpeakingUi()
        speakingMsg = msg
        speakingIv = btn.getChildAt(0) as? ImageView
        speakingIv?.setImageResource(R.drawable.ic_stop)
    }

    private fun clearSpeakingUi() {
        speakingIv?.setImageResource(R.drawable.ic_speaker)
        speakingIv = null
        speakingMsg = null
    }

    /** Before an auto-spoken answer's action row is built: prime its Speak button to show Stop. */
    private fun primeAutoSpeak(msg: Store.Msg) {
        if (Store.speakAuto(this) && RichText.speakableText(msg.text).isNotBlank()) {
            clearSpeakingUi()
            speakingMsg = msg
        }
    }

    /** After the action row exists: start the primed auto-speak, or quietly give up. */
    private fun runAutoSpeak(msg: Store.Msg) {
        if (speakingMsg !== msg) return
        val toSpeak = RichText.speakableText(msg.text)
        if (toSpeak.isBlank()) {
            clearSpeakingUi()
            return
        }
        if (!Speaker.speak(speakId(msg), toSpeak)) clearSpeakingUi()
    }

    // ================= answer actions =================
    private fun copyText(s: String) {
        val cm = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("Yiddish AI", s))
        Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
    }

    private fun shareText(s: String) {
        val i = Intent(Intent.ACTION_SEND)
        i.type = "text/plain"
        i.putExtra(Intent.EXTRA_TEXT, s)
        startActivity(Intent.createChooser(i, "Share"))
    }

    /**
     * Long-press on one of the user's own messages:
     *  - a voice message (one that still carries the hearer's raw
     *    words) offers Copy and "Fix what I said", the learning-fixer
     *    correction flow;
     *  - a typed message offers Copy and Edit — Edit restarts the
     *    chat from that message with new words;
     *  - a photo/document message is Copy only.
     * While an answer is in flight only Copy is offered: both the
     * fix's regenerate step and Edit's truncate-and-resend need the
     * answer machinery idle.
     */
    private fun onUserLongPress(msg: Store.Msg) {
        when {
            msg.raw.isNotBlank() -> {
                if (loading) { copyText(msg.text); return }
                AlertDialog.Builder(this)
                    .setItems(arrayOf("Copy", "Fix what I said")) { _, which ->
                        if (which == 0) copyText(msg.text) else showFixDialog(msg)
                    }
                    .show()
            }
            msg.photo != null || msg.doc != null -> copyText(msg.text)
            loading -> copyText(msg.text)
            else -> AlertDialog.Builder(this)
                .setItems(arrayOf("Copy", "Edit")) { _, which ->
                    if (which == 0) copyText(msg.text) else showEditDialog(msg)
                }
                .show()
        }
    }

    /** The edit dialog: the message's own words, ready to change. */
    private fun showEditDialog(msg: Store.Msg) {
        val conv = current
        val box = Ui.col(this)
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), 0)
        val field = EditText(this)
        field.setText(msg.text)
        field.textSize = 16f
        field.setTextColor(Ui.TEXT)
        field.setHintTextColor(Ui.MUTED)
        field.background = null
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        field.maxLines = 4
        field.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6))
        box.addView(field, Ui.matchWrap())
        AlertDialog.Builder(this)
            .setTitle("Edit message")
            .setView(box)
            .setPositiveButton("Save") { _, _ -> applyEdit(conv, msg, field.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .show()
        field.setSelection(field.text.length)
    }

    /**
     * Edit, applied: the edited message and everything after it is
     * dropped, then the new words go in as a fresh send through the
     * normal path (answer, reminder check and all). When the edited
     * message was the one the conversation title came from, the
     * title is reset so the fresh send re-titles the chat.
     */
    private fun applyEdit(conv: Store.Conversation, msg: Store.Msg, edited: String) {
        if (edited.isBlank() || loading) return
        val idx = conv.messages.indexOfFirst { it === msg }
        if (idx < 0) return
        while (conv.messages.size > idx) conv.messages.removeAt(conv.messages.size - 1)
        if (!conv.customTitle && conv.title == msg.text.take(40)) conv.title = ""
        if (conv === current) {
            persist()
            renderConversation()
            sendUser(edited)
        }
    }

    /** The correction dialog: what the hearer wrote, and the fixed text to teach it. */
    private fun showFixDialog(msg: Store.Msg) {
        val conv = current
        val box = Ui.col(this)
        box.setPadding(Ui.dp(this, 20), Ui.dp(this, 10), Ui.dp(this, 20), 0)
        box.addView(Ui.muted(this, "Heard as: " + msg.raw, 13.5f))
        val field = EditText(this)
        field.setText(msg.text)
        field.textSize = 16f
        field.setTextColor(Ui.TEXT)
        field.setHintTextColor(Ui.MUTED)
        field.background = null
        field.inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        field.maxLines = 4
        field.setPadding(0, Ui.dp(this, 10), 0, Ui.dp(this, 6))
        box.addView(field, Ui.matchWrap())
        AlertDialog.Builder(this)
            .setTitle("Fix what I said")
            .setView(box)
            .setPositiveButton("Save") { _, _ -> saveFix(conv, msg, field.text.toString().trim()) }
            .setNegativeButton("Cancel", null)
            .show()
        field.setSelection(field.text.length)
    }

    /**
     * Save one correction: the server learns the pair first; only on
     * its confirmation does anything change here. On success the
     * message's text becomes the corrected text (its raw words stay,
     * so it can be fixed again), and when it is the last exchange the
     * answer is regenerated for the corrected text — an older message
     * is only re-labelled, because regenerating it would rewrite
     * everything that was said after it.
     */
    private fun saveFix(conv: Store.Conversation, msg: Store.Msg, edited: String) {
        if (edited.isBlank()) return
        Api.fix(msg.raw, edited) { ok ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (!ok) {
                    Toast.makeText(this, "Could not save the fix", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                Toast.makeText(this, "Saved — I'll get it right next time", Toast.LENGTH_SHORT).show()
                if (edited == msg.text) return@runOnUiThread   // the pair is taught; nothing on screen changes
                // The message lives in its own conversation, which may
                // no longer be the one on screen if the user switched
                // chats while the save was in flight.
                val idx = conv.messages.indexOfFirst { it === msg }
                if (idx < 0) return@runOnUiThread
                conv.messages[idx] = msg.copy(text = edited)
                if (!conv.customTitle && conv.title == msg.text.take(40)) conv.title = edited.take(40)
                if (conv === current) persist() else Store.save(this, convs)
                if (conv !== current) return@runOnUiThread
                renderConversation()
                val lastUserIdx = current.messages.indexOfLast { it.role == "user" }
                if (idx == lastUserIdx && !loading) {
                    if (current.messages.lastOrNull()?.role == "assistant") regenerate()
                    else startAnswer()
                }
            }
        }
    }

    /** Resend the last user message, replacing its answer. */
    private fun regenerate() {
        if (loading) return
        if (current.messages.lastOrNull()?.role != "assistant") return
        current.messages.removeAt(current.messages.size - 1)
        persist()
        lastAssistantRow?.let { messagesBox.removeView(it) }
        lastAssistantRow = null
        regenBtn = null
        continueBtn = null
        startAnswer()
    }

    /**
     * Continue: a normal fresh send of the fixed "go on from where
     * you stopped" line — the new answer streams in as a continuation
     * of the cut-off one, with the whole chat as its context.
     */
    private fun continueAnswer() {
        if (loading || recording) return
        sendUser(CONTINUE_TEXT)
    }

    private fun retryAfterError() {
        if (loading) return
        errorRow?.let { messagesBox.removeView(it) }
        errorRow = null
        startAnswer()
    }

    // ================= flows =================
    private fun sendUser(text: String) {
        if (loading || recording) return
        errorRow?.let { messagesBox.removeView(it) }
        errorRow = null
        val m = Store.Msg("user", text)
        current.messages.add(m)
        if (current.title.isBlank()) current.title = text.take(40)
        persist()
        addUserRow(m)
        scrollDown()
        maybeCreateReminder(text)
        maybeRemember(text)
        startAnswer()
    }

    /**
     * Reminders from chat: on a FRESH send (typed, spoken, or an
     * edit-resend — never on regenerate), a message that asks for a
     * reminder in plain words also goes to /api/remind, in parallel
     * with the answer. When the server reads a reminder out of it,
     * it is created on the phone through the Reminders machinery
     * and confirmed with a toast; a time already past is reported
     * and skipped, and no reminder found (or any failure) stays
     * silent — the chat answer itself acknowledges the request.
     */
    private fun maybeCreateReminder(text: String) {
        if (!text.contains("דערמאָן") && !text.contains("דערמאן") &&
            !text.contains("remind", ignoreCase = true)) return
        Api.remind(text) { hit ->
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (hit == null) return@runOnUiThread
                if (hit.atMillis <= System.currentTimeMillis()) {
                    Toast.makeText(this, "That time already passed", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                Reminders.add(this, hit.text, hit.atMillis)
                val whenText = SimpleDateFormat("EEE, MMM d · h:mm a", Locale.US).format(hit.atMillis)
                Toast.makeText(this, "Reminder set for $whenText", Toast.LENGTH_LONG).show()
            }
        }
    }

    /**
     * Memory from chat: on a FRESH send (the exact discipline of
     * [maybeCreateReminder] — never on regenerate), a message that
     * asks to remember something ("געדענק אַז…") also goes to
     * /api/remember, in parallel with the answer. When the server
     * pulls a clean fact out of it, the fact is saved to the
     * cross-chat memory and confirmed with a toast; no fact found
     * (or any failure) stays silent — the chat answer itself
     * acknowledges the request in words.
     */
    private fun maybeRemember(text: String) {
        if (!text.contains("געדענק") && !text.contains("remember", ignoreCase = true)) return
        Api.remember(text) { fact ->
            if (fact.isNullOrBlank()) return@remember
            Api.memoryAdd(fact) { ok ->
                runOnUiThread {
                    if (isFinishing) return@runOnUiThread
                    if (ok) Toast.makeText(this, "I'll remember that", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun startAnswer() {
        val idx = current.messages.indexOfLast { it.role == "user" }
        if (idx < 0) return
        val lastUser = current.messages[idx]
        val history = current.messages.subList(0, idx).toList()
        errorRow?.let { messagesBox.removeView(it) }
        errorRow = null
        Speaker.stop()
        val photoCount = lastUser.photoPaths().size
        when {
            photoCount > 1 -> startPhotosAnswer(lastUser, history)
            photoCount == 1 -> startSeeAnswer(lastUser, history)
            lastUser.doc != null -> startDocAnswer(lastUser, history)
            else -> startChatAnswer(lastUser, history)
        }
    }

    /** A typed/spoken question: the answer streams into a live row, word by word. */
    private fun startChatAnswer(lastUser: Store.Msg, history: List<Store.Msg>) {
        val thinking = addThinkingRow()
        loading = true
        refreshComposer()
        val gen = ++generation
        val h = Api.Handle()
        handle = h
        streamText.setLength(0)
        streamDirty = false
        Api.chatStream(lastUser.text, history, h,
            onText = { full ->
                runOnUiThread {
                    if (gen != generation || isFinishing) return@runOnUiThread
                    if (liveBody == null) {
                        removeThinking(thinking)
                        beginLiveRow()
                    }
                    streamText.setLength(0)
                    streamText.append(full)
                    streamDirty = true
                }
            },
            onDone = { finalText ->
                runOnUiThread {
                    if (gen != generation || isFinishing) return@runOnUiThread
                    loading = false
                    handle = null
                    finishStream(finalText, thinking)
                }
            })
    }

    private fun beginLiveRow() {
        val (row, col) = assistantShell()
        val body = Ui.col(this)
        body.layoutParams = Ui.matchWrap()
        col.addView(body)
        messagesBox.addView(row)
        liveRow = row
        liveBody = body
        liveCol = col
        handler.removeCallbacks(streamTick)
        handler.post(streamTick)
        scrollDown()
    }

    private fun finishStream(finalText: String?, thinking: View) {
        handler.removeCallbacks(streamTick)
        removeThinking(thinking)   // no-op when the live row already replaced it
        val text = finalText?.takeIf { it.isNotBlank() }
            ?: streamText.toString().takeIf { it.isNotBlank() }
        val row = liveRow
        val body = liveBody
        val col = liveCol
        liveRow = null
        liveBody = null
        liveCol = null
        streamText.setLength(0)
        streamDirty = false
        if (text != null && row != null && body != null && col != null) {
            RichText.renderInto(body, text, final = true)
            setAnswerLongPress(body, text)
            val m = Store.Msg("assistant", text)
            current.messages.add(m)
            persist()
            stripRegen()
            primeAutoSpeak(m)
            attachAnswerActions(col, m, withRegen = true)
            lastAssistantRow = row
            runAutoSpeak(m)
        } else {
            if (row != null) messagesBox.removeView(row)
            addErrorRow()
        }
        refreshComposer()
        scrollDown()
    }

    /** A photo question: /api/see is not streamed — thinking dots, then the whole answer. */
    private fun startSeeAnswer(lastUser: Store.Msg, history: List<Store.Msg>) {
        val path = lastUser.photo ?: return
        val thinking = addThinkingRow()
        loading = true
        refreshComposer()
        val gen = ++generation
        val h = Api.Handle()
        handle = h
        thread {
            val bytes = try { File(path).readBytes() } catch (e: Exception) { null }
            runOnUiThread {
                if (gen != generation || isFinishing) return@runOnUiThread
                if (bytes == null) {
                    loading = false
                    handle = null
                    removeThinking(thinking)
                    addErrorRow()
                    refreshComposer()
                    return@runOnUiThread
                }
                Api.see(bytes, lastUser.text, history, h) { ans ->
                    runOnUiThread {
                        if (gen != generation || isFinishing) return@runOnUiThread
                        loading = false
                        handle = null
                        removeThinking(thinking)
                        if (ans != null) {
                            val m = Store.Msg("assistant", ans)
                            current.messages.add(m)
                            persist()
                            stripRegen()
                            primeAutoSpeak(m)
                            addAssistantRow(m, withRegen = true)
                            runAutoSpeak(m)
                        } else {
                            addErrorRow()
                        }
                        refreshComposer()
                        scrollDown()
                    }
                }
            }
        }
    }

    /**
     * A document question: like a photo question, /api/doc is not
     * streamed — thinking dots, then the whole answer. The document
     * text is prepared from the stored file every time (so
     * Regenerate re-runs the same pipeline): a text file is decoded
     * and sent as-is; a PDF is rendered page by page (up to 3), each
     * page is read by the vision model via /api/see, and the
     * combined page text goes to /api/doc with the question, so the
     * answer covers the whole document at once.
     */
    private fun startDocAnswer(lastUser: Store.Msg, history: List<Store.Msg>) {
        val path = lastUser.doc ?: return
        val thinking = addThinkingRow()
        loading = true
        refreshComposer()
        val gen = ++generation
        val h = Api.Handle()
        handle = h
        val file = File(path)
        if (Docs.isPdf(lastUser.docName)) {
            thread {
                val pages = Docs.pdfPageJpegs(file)
                runOnUiThread {
                    if (gen != generation || isFinishing) return@runOnUiThread
                    if (pages.isEmpty()) { failTextAnswer(thinking); return@runOnUiThread }
                    Api.readPages(pages, h) { combined ->
                        runOnUiThread {
                            if (gen != generation || isFinishing) return@runOnUiThread
                            if (combined.isNullOrBlank()) { failTextAnswer(thinking); return@runOnUiThread }
                            Api.doc(combined, lastUser.text, history, h) { ans ->
                                runOnUiThread {
                                    if (gen != generation || isFinishing) return@runOnUiThread
                                    finishTextAnswer(thinking, ans)
                                }
                            }
                        }
                    }
                }
            }
        } else {
            thread {
                val text = Docs.decodeText(file)
                runOnUiThread {
                    if (gen != generation || isFinishing) return@runOnUiThread
                    if (text == null) { failTextAnswer(thinking); return@runOnUiThread }
                    Api.doc(text, lastUser.text, history, h) { ans ->
                        runOnUiThread {
                            if (gen != generation || isFinishing) return@runOnUiThread
                            finishTextAnswer(thinking, ans)
                        }
                    }
                }
            }
        }
    }

    /**
     * A multi-photo question: the PDF pipeline, reused whole. Each
     * stored photo (already a downscaled JPEG on disk) is read by
     * the vision model via /api/see — [Api.readPages] collects the
     * readings — and the combined text goes to /api/doc with the
     * question, so ONE answer covers all the photos together.
     * Not streamed, like the other document-style flows.
     */
    private fun startPhotosAnswer(lastUser: Store.Msg, history: List<Store.Msg>) {
        val paths = lastUser.photoPaths()
        val thinking = addThinkingRow()
        loading = true
        refreshComposer()
        val gen = ++generation
        val h = Api.Handle()
        handle = h
        thread {
            val jpegs = paths.mapNotNull { p ->
                try { File(p).readBytes() } catch (e: Exception) { null }
            }
            runOnUiThread {
                if (gen != generation || isFinishing) return@runOnUiThread
                if (jpegs.isEmpty()) { failTextAnswer(thinking); return@runOnUiThread }
                Api.readPages(jpegs, h) { combined ->
                    runOnUiThread {
                        if (gen != generation || isFinishing) return@runOnUiThread
                        if (combined.isNullOrBlank()) { failTextAnswer(thinking); return@runOnUiThread }
                        Api.doc(combined, lastUser.text, history, h) { ans ->
                            runOnUiThread {
                                if (gen != generation || isFinishing) return@runOnUiThread
                                finishTextAnswer(thinking, ans)
                            }
                        }
                    }
                }
            }
        }
    }

    private fun failTextAnswer(thinking: View) {
        loading = false
        handle = null
        removeThinking(thinking)
        addErrorRow()
        refreshComposer()
    }

    private fun finishTextAnswer(thinking: View, ans: String?) {
        loading = false
        handle = null
        removeThinking(thinking)
        if (ans != null) {
            val m = Store.Msg("assistant", ans)
            current.messages.add(m)
            persist()
            stripRegen()
            primeAutoSpeak(m)
            addAssistantRow(m, withRegen = true)
            runAutoSpeak(m)
        } else {
            addErrorRow()
        }
        refreshComposer()
        scrollDown()
    }

    /**
     * The Stop button: kill the request; the generation counter drops
     * any late callback. A half-streamed answer is kept as a finished
     * answer — what already arrived is real.
     */
    private fun stopInFlight() {
        if (!loading) return
        generation++
        handle?.cancel()
        handle = null
        loading = false
        handler.removeCallbacks(streamTick)
        thinkingRow?.let { removeThinking(it) }
        val row = liveRow
        val body = liveBody
        val col = liveCol
        liveRow = null
        liveBody = null
        liveCol = null
        val partial = streamText.toString()
        streamText.setLength(0)
        streamDirty = false
        if (row != null && body != null && col != null && partial.isNotBlank()) {
            RichText.renderInto(body, partial, final = true)
            setAnswerLongPress(body, partial)
            val m = Store.Msg("assistant", partial)
            current.messages.add(m)
            persist()
            stripRegen()
            attachAnswerActions(col, m, withRegen = true)
            lastAssistantRow = row
        } else if (row != null) {
            messagesBox.removeView(row)
        }
        refreshComposer()
    }

    /** Switching chats / starting fresh: silently drop whatever is in flight. */
    private fun cancelInFlight() {
        generation++
        handle?.cancel()
        handle = null
        Speaker.stop()
        handler.removeCallbacks(streamTick)
        liveRow = null
        liveBody = null
        liveCol = null
        streamText.setLength(0)
        streamDirty = false
        if (loading) {
            loading = false
            thinkingRow?.let { removeThinking(it) }
        }
    }

    private fun sendText() {
        if (loading) return
        val msg = input.text.toString().trim()
        if (msg.isEmpty()) return
        input.text.clear()
        sendUser(msg)
    }

    private fun refreshComposer() {
        if (!::micBtn.isInitialized) return
        if (::attachBtn.isInitialized) {
            attachBtn.visibility = if (loading || recording) View.GONE else View.VISIBLE
        }
        when {
            loading -> {
                stopBtn.visibility = View.VISIBLE
                sendBtn.visibility = View.GONE
                micBtn.visibility = View.GONE
            }
            recording -> {
                micBtn.visibility = View.VISIBLE
                sendBtn.visibility = View.GONE
                stopBtn.visibility = View.GONE
            }
            input.text.toString().isNotBlank() -> {
                sendBtn.visibility = View.VISIBLE
                micBtn.visibility = View.GONE
                stopBtn.visibility = View.GONE
            }
            else -> {
                micBtn.visibility = View.VISIBLE
                sendBtn.visibility = View.GONE
                stopBtn.visibility = View.GONE
            }
        }
    }

    // ================= attachments =================
    private fun onAttachTap() {
        if (loading || recording) return
        AlertDialog.Builder(this)
            .setItems(arrayOf("Take a photo", "Choose from gallery", "Document")) { _, which ->
                when (which) {
                    0 -> takePhoto()
                    1 -> pickFromGallery()
                    else -> pickDocument()
                }
            }
            .show()
    }

    private fun takePhoto() {
        val f = File(Photos.dir(this), "capture_" + System.currentTimeMillis() + ".jpg")
        pendingCameraFile = f
        val uri = FileProvider.getUriForFile(this, packageName + ".files", f)
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE)
        intent.putExtra(MediaStore.EXTRA_OUTPUT, uri)
        intent.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        try {
            for (ri in packageManager.queryIntentActivities(intent, 0)) {
                try {
                    grantUriPermission(ri.activityInfo.packageName, uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                } catch (e: Exception) { /* that camera app will rely on the intent flags */ }
            }
            startActivityForResult(intent, REQ_CAMERA)
        } catch (e: Exception) {
            pendingCameraFile = null
            Toast.makeText(this, "No camera app available", Toast.LENGTH_SHORT).show()
        }
    }

    private fun pickFromGallery() {
        val intent = Intent(Intent.ACTION_GET_CONTENT)
        intent.type = "image/*"
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)   // up to 3 photos in one turn
        try {
            startActivityForResult(Intent.createChooser(intent, "Choose photos"), REQ_GALLERY)
        } catch (e: Exception) {
            Toast.makeText(this, "No gallery app available", Toast.LENGTH_SHORT).show()
        }
    }

    /** The document picker, restricted to the four readable types (text, markdown, CSV, PDF). */
    private fun pickDocument() {
        val intent = Intent(Intent.ACTION_GET_CONTENT)
        intent.type = "*/*"
        intent.putExtra(Intent.EXTRA_MIME_TYPES, arrayOf("text/plain", "text/markdown", "text/csv", "application/pdf"))
        intent.addCategory(Intent.CATEGORY_OPENABLE)
        try {
            startActivityForResult(Intent.createChooser(intent, "Choose a document"), REQ_DOC)
        } catch (e: Exception) {
            Toast.makeText(this, "No file app available", Toast.LENGTH_SHORT).show()
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) {
            if (requestCode == REQ_CAMERA) pendingCameraFile = null
            return
        }
        when (requestCode) {
            REQ_CAMERA -> {
                val src = pendingCameraFile
                pendingCameraFile = null
                if (src != null) importAndSendPhoto { Photos.importFromFile(this, src) }
            }
            REQ_GALLERY -> {
                // One pick, or several (clipData) — capped at 3 per turn.
                val uris = mutableListOf<Uri>()
                val clip = data?.clipData
                if (clip != null) {
                    for (i in 0 until minOf(clip.itemCount, MAX_PHOTOS)) {
                        clip.getItemAt(i).uri?.let { uris.add(it) }
                    }
                } else {
                    data?.data?.let { uris.add(it) }
                }
                if (uris.isNotEmpty()) importAndSendPhotos(uris)
            }
            REQ_DOC -> {
                val uri = data?.data ?: return
                importAndSendDoc(uri)
            }
        }
    }

    /** Downscale + save off the UI thread, then send the photo as a user turn. */
    private fun importAndSendPhoto(importer: () -> File?) {
        val question = input.text.toString().trim()
        input.text.clear()
        refreshComposer()
        thread {
            val f = importer()
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (f == null) {
                    Toast.makeText(this, "That photo could not be read", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                sendPhoto(f, question)
            }
        }
    }

    private fun sendPhoto(f: File, question: String) {
        if (loading || recording) {
            Toast.makeText(this, "Please wait for the current answer first", Toast.LENGTH_SHORT).show()
            return
        }
        errorRow?.let { messagesBox.removeView(it) }
        errorRow = null
        val m = Store.Msg("user", question, f.absolutePath)
        current.messages.add(m)
        if (current.title.isBlank()) {
            current.title = if (question.isNotBlank()) question.take(40) else "Photo"
        }
        persist()
        addUserRow(m)
        scrollDown()
        startAnswer()
    }

    /**
     * Gallery picks (one or several): import each off the UI
     * thread (a pick that fails to import is simply left out),
     * then send what survived — one file through the classic
     * single-photo path, several as one multi-photo turn.
     */
    private fun importAndSendPhotos(uris: List<Uri>) {
        val question = input.text.toString().trim()
        input.text.clear()
        refreshComposer()
        thread {
            val files = uris.mapNotNull { Photos.importFromUri(this, it) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (files.isEmpty()) {
                    Toast.makeText(this, "That photo could not be read", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                if (files.size == 1) sendPhoto(files[0], question) else sendPhotos(files, question)
            }
        }
    }

    /** Several photos as ONE user turn: all paths ride on the message; one answer covers them all. */
    private fun sendPhotos(files: List<File>, question: String) {
        if (loading || recording) {
            Toast.makeText(this, "Please wait for the current answer first", Toast.LENGTH_SHORT).show()
            return
        }
        errorRow?.let { messagesBox.removeView(it) }
        errorRow = null
        val paths = files.map { it.absolutePath }
        val m = Store.Msg("user", question, photo = paths.first(), photos = paths)
        current.messages.add(m)
        if (current.title.isBlank()) {
            current.title = if (question.isNotBlank()) question.take(40) else "Photos"
        }
        persist()
        addUserRow(m)
        scrollDown()
        startAnswer()
    }

    /** Copy the picked document into docs/ off the UI thread, then send it as a user turn. */
    private fun importAndSendDoc(uri: Uri) {
        val question = input.text.toString().trim()
        input.text.clear()
        refreshComposer()
        thread {
            val name = docDisplayName(uri)
            val f = Docs.importFromUri(this, uri, name)
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                if (f == null) {
                    Toast.makeText(this, "That file could not be read", Toast.LENGTH_SHORT).show()
                    return@runOnUiThread
                }
                sendDoc(f, name, question)
            }
        }
    }

    /**
     * The picked file's display name, with the extension completed
     * from the picker's MIME type when the name itself has none of
     * the readable ones — the stored name is what later tells a PDF
     * from a text file.
     */
    private fun docDisplayName(uri: Uri): String {
        var name = ""
        try {
            contentResolver.query(uri, null, null, null, null)?.use { cur ->
                val idx = cur.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0 && cur.moveToFirst()) name = cur.getString(idx) ?: ""
            }
        } catch (e: Exception) { /* fall through to the path segment */ }
        if (name.isBlank()) name = uri.lastPathSegment?.substringAfterLast('/') ?: "document"
        if (!Docs.isPdf(name) && !Docs.isText(name)) {
            name += when (contentResolver.getType(uri)) {
                "application/pdf" -> ".pdf"
                "text/csv" -> ".csv"
                "text/markdown" -> ".md"
                else -> ".txt"
            }
        }
        return name
    }

    private fun sendDoc(f: File, name: String, question: String) {
        if (loading || recording) {
            Toast.makeText(this, "Please wait for the current answer first", Toast.LENGTH_SHORT).show()
            return
        }
        errorRow?.let { messagesBox.removeView(it) }
        errorRow = null
        val m = Store.Msg("user", question, doc = f.absolutePath, docName = name)
        current.messages.add(m)
        if (current.title.isBlank()) {
            current.title = if (question.isNotBlank()) question.take(40) else name.take(40)
        }
        persist()
        addUserRow(m)
        scrollDown()
        startAnswer()
    }

    // ================= voice =================
    private fun onMicTap() {
        if (loading) return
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
                addNoticeRow("I need microphone permission to hear you. Open Settings and allow the microphone for this app.")
            }
        }
    }

    private fun startRecording() {
        recorder.onMaxReached = { runOnUiThread { if (recording) stopAndSend() } }
        if (!recorder.start()) {
            addErrorRow()
            return
        }
        recording = true
        paintRecording(true)
        handler.post(tick)
    }

    private fun discardRecording() {
        if (!recording) return
        recording = false
        handler.removeCallbacks(tick)
        recorder.discard()
        paintRecording(false)
    }

    /**
     * Voice turn, two steps: /api/listen transcribes the recording
     * (the server's learning fixer already corrected the hearer's raw
     * words into Yiddish; both forms come back — the raw words are
     * saved on the message so a wrong fix can be taught better), the
     * heard words become a normal user message, and /api/chat answers
     * it WITH the conversation history — so spoken turns remember the
     * chat exactly like typed ones.
     */
    private fun stopAndSend() {
        if (!recording) return
        recording = false
        handler.removeCallbacks(tick)
        paintRecording(false)
        val f = recorder.stop()
        if (f == null) { addErrorRow(); return }
        val bytes = try { f.readBytes() } catch (e: Exception) { null }
        if (bytes == null) { addErrorRow(); return }
        val thinking = addThinkingRow()
        loading = true
        refreshComposer()
        val gen = ++generation
        val h = Api.Handle()
        handle = h
        Api.listen(bytes, h) { heard, raw ->
            runOnUiThread {
                if (gen != generation || isFinishing) return@runOnUiThread
                loading = false
                handle = null
                removeThinking(thinking)
                if (heard.isNullOrBlank()) {
                    addErrorRow()
                    refreshComposer()
                    return@runOnUiThread
                }
                val m = Store.Msg("user", heard, raw = raw ?: "")
                current.messages.add(m)
                if (current.title.isBlank()) current.title = heard.take(40)
                persist()
                addUserRow(m)
                scrollDown()
                maybeCreateReminder(heard)
                maybeRemember(heard)
                startAnswer()
            }
        }
    }

    private fun paintRecording(on: Boolean) {
        recRow.visibility = if (on) View.VISIBLE else View.GONE
        if (on) {
            micBtn.background = Ui.circle(Ui.RECORD_RED)
            micIcon.setImageResource(R.drawable.ic_stop)
            micIcon.setColorFilter(Color.WHITE)
            recTime.text = "0:00"
            pulseOn = true
            recDot.alpha = 1f
        } else {
            micBtn.background = null
            micIcon.setImageResource(R.drawable.ic_mic)
            micIcon.setColorFilter(Ui.TEXT)
        }
        refreshComposer()
    }

    companion object {
        private const val REQ_MIC = 41
        private const val REQ_CAMERA = 42
        private const val REQ_GALLERY = 43
        private const val REQ_DOC = 44
        private const val MAX_PHOTOS = 3
        private const val ERROR_LINE = "Something went wrong. Try again."
        private const val DAILY_LIMIT_LINE =
            "The free daily limit is used up — the brain rests until 7:00 PM, then it works again on its own."
        private const val CONTINUE_TEXT = "האַלט אָן וווּ דו האָסט אָפּגעשטעלט און גיי ווײַטער"
        private val TYPING_FRAMES = arrayOf("●", "● ●", "● ● ●")
        private val EXAMPLES = listOf(
            "Write a letter to my boss asking to be paid",
            "What's the weather tomorrow?",
            "Translate this to English"
        )
    }
}
