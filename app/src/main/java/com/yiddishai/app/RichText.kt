package com.yiddishai.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.text.Spannable
import android.text.SpannableStringBuilder
import android.text.style.BackgroundColorSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Hand-rolled rich rendering for assistant answers.
 *
 * The parser is deliberately small and forgiving: fenced code becomes
 * a panel of its own, ordinary text becomes paragraphs with **bold**
 * and inline `code`, and simple bullet/numbered lines become tidy
 * list rows. Anything unrecognized is shown as plain text. An
 * unterminated fence is treated as code-in-progress, which lets the
 * same renderer repaint a streaming answer as its code panel forms.
 *
 * This class knows nothing about conversations or networking. Its
 * only side effect is the code panel's Copy button, which copies
 * exactly that block's code and says "Code copied". Body, list and
 * code sizes all follow the owner's text-size preference through
 * [Ui.textScale].
 */
object RichText {

    /** Tag on a code panel's Copy control; callers use it to leave that subtree alone. */
    const val COPY_TAG = "rich-code-copy"

    private val LIST_RE = Regex("^\\s*(?:([-•*])\\s+|(\\d{1,3})[.)]\\s+)(.*)$")

    private sealed class Block {
        data class Text(val lines: List<String>) : Block()
        data class Code(val language: String, val code: String, val closed: Boolean) : Block()
    }

    /** Build a fresh vertical block stack for [raw]. */
    fun render(ctx: Context, raw: String, final: Boolean): LinearLayout {
        val root = Ui.col(ctx)
        root.layoutParams = Ui.matchWrap()
        renderInto(root, raw, final)
        return root
    }

    /**
     * Replace [container]'s children with the blocks parsed from
     * [raw]. Streaming calls this with final=false (no code Copy
     * buttons); the finished message calls it with final=true.
     */
    fun renderInto(container: LinearLayout, raw: String, final: Boolean) {
        val ctx = container.context
        container.removeAllViews()
        container.orientation = LinearLayout.VERTICAL

        for (block in parse(raw)) {
            when (block) {
                is Block.Text -> container.addView(textBlock(ctx, block.lines))
                is Block.Code -> container.addView(codePanel(ctx, block, final))
            }
        }
    }

    /**
     * The words TTS may read: fenced code blocks are removed whole
     * (including an unterminated one), inline code spans are removed,
     * and remaining markdown markers are stripped. A code-only answer
     * therefore returns blank and callers can stay silent.
     */
    fun speakableText(raw: String): String {
        val out = StringBuilder()
        for (block in parse(raw)) {
            if (block !is Block.Text) continue
            for (line in block.lines) {
                val list = LIST_RE.matchEntire(line)
                val plain = (list?.groupValues?.get(3) ?: line)
                    .replace(Regex("`[^`]*`"), "")
                    .replace("**", "")
                    .replace("`", "")
                    .trim()
                if (plain.isNotEmpty()) {
                    if (out.isNotEmpty()) out.append(' ')
                    out.append(plain)
                }
            }
        }
        return out.toString().replace(Regex("\\s+"), " ").trim()
    }

    // ================= parsing =================

    private fun parse(raw: String): List<Block> {
        val blocks = mutableListOf<Block>()
        val text = mutableListOf<String>()
        var inCode = false
        var language = "code"
        val code = mutableListOf<String>()

        fun flushText() {
            if (text.any { it.isNotBlank() }) blocks.add(Block.Text(text.toList()))
            text.clear()
        }

        fun flushCode(closed: Boolean) {
            blocks.add(Block.Code(language, code.joinToString("\n").trimEnd('\n', '\r'), closed))
            code.clear()
        }

        for (line in raw.replace("\r\n", "\n").replace('\r', '\n').split("\n")) {
            val trimmed = line.trim()
            if (!inCode && trimmed.startsWith("```")) {
                flushText()
                inCode = true
                language = trimmed.removePrefix("```").trim()
                    .split(Regex("\\s+")).firstOrNull()
                    ?.take(24)
                    ?.takeIf { it.isNotBlank() }
                    ?: "code"
            } else if (inCode && trimmed.startsWith("```")) {
                flushCode(closed = true)
                inCode = false
                language = "code"
            } else if (inCode) {
                code.add(line)
            } else {
                text.add(line)
            }
        }

        if (inCode) flushCode(closed = false) else flushText()
        return blocks
    }

    // ================= text blocks =================

    private fun textBlock(ctx: Context, lines: List<String>): LinearLayout {
        val col = Ui.col(ctx)
        col.layoutParams = Ui.matchWrap()
        val paragraph = mutableListOf<String>()

        fun flushParagraph() {
            if (paragraph.isEmpty()) return
            val tv = Ui.text(ctx, "", 16f * Ui.textScale, Ui.TEXT)
            tv.text = styled(paragraph.joinToString(" "))
            tv.layoutParams = Ui.matchWrap()
            col.addView(tv)
            paragraph.clear()
        }

        for (line in lines) {
            val list = LIST_RE.matchEntire(line)
            when {
                line.isBlank() -> {
                    flushParagraph()
                    col.addView(Ui.spacer(ctx, 7))
                }
                list != null -> {
                    flushParagraph()
                    col.addView(listRow(ctx, list))
                }
                else -> paragraph.add(line.trim())
            }
        }
        flushParagraph()
        return col
    }

    private fun listRow(ctx: Context, match: MatchResult): LinearLayout {
        val row = Ui.row(ctx)
        row.gravity = Gravity.TOP
        row.layoutParams = Ui.matchWrap(0, Ui.dp(ctx, 2))

        val number = match.groupValues[2]
        val markerText = if (number.isNotEmpty()) "$number." else "•"
        val marker = Ui.text(ctx, markerText, 16f * Ui.textScale, Ui.TEXT)
        marker.layoutParams = LinearLayout.LayoutParams(
            Ui.dp(ctx, if (number.isNotEmpty()) 32 else 22),
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        row.addView(marker)

        val content = Ui.text(ctx, "", 16f * Ui.textScale, Ui.TEXT)
        content.text = styled(match.groupValues[3].trim())
        row.addView(content, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))
        return row
    }

    /** Render **bold** and inline `code`; leave unmatched markers as ordinary text. */
    private fun styled(raw: String): CharSequence {
        val out = SpannableStringBuilder()
        var i = 0
        while (i < raw.length) {
            if (raw.startsWith("**", i)) {
                val end = raw.indexOf("**", i + 2)
                if (end > i + 2) {
                    appendStyled(out, raw.substring(i + 2, end), bold = true, code = false)
                    i = end + 2
                } else {
                    out.append("**")
                    i += 2
                }
                continue
            }
            if (raw[i] == '`') {
                val end = raw.indexOf('`', i + 1)
                if (end > i + 1) {
                    appendStyled(out, raw.substring(i + 1, end), bold = false, code = true)
                    i = end + 1
                } else {
                    out.append('`')
                    i++
                }
                continue
            }

            val nextBold = raw.indexOf("**", i)
            val nextCode = raw.indexOf('`', i)
            var next = listOf(nextBold, nextCode).filter { it >= 0 }.minOrNull() ?: raw.length
            if (next <= i) next = i + 1
            out.append(raw.substring(i, next))
            i = next
        }
        return out
    }

    private fun appendStyled(out: SpannableStringBuilder, text: String, bold: Boolean, code: Boolean) {
        val start = out.length
        out.append(text)
        val end = out.length
        if (bold) {
            out.setSpan(StyleSpan(Typeface.BOLD), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        if (code) {
            out.setSpan(TypefaceSpan("monospace"), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
            out.setSpan(BackgroundColorSpan(Ui.INLINE_CODE_BG), start, end, Spannable.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
    }

    // ================= code blocks =================

    private fun codePanel(ctx: Context, block: Block.Code, final: Boolean): LinearLayout {
        val panel = Ui.col(ctx)
        panel.background = Ui.rounded(ctx, Ui.CODE_PANEL, 14)
        panel.layoutParams = Ui.matchWrap(Ui.dp(ctx, 8), Ui.dp(ctx, 8))

        val header = Ui.row(ctx)
        header.gravity = Gravity.CENTER_VERTICAL
        header.setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 7), Ui.dp(ctx, 6), Ui.dp(ctx, 7))
        header.layoutParams = Ui.matchWrap()
        val lang = Ui.text(ctx, block.language, 12f, Ui.CODE_MUTED)
        header.addView(lang, Ui.lp(0, LinearLayout.LayoutParams.WRAP_CONTENT, weight = 1f))

        if (final) header.addView(copyButton(ctx, block.code))
        panel.addView(header)

        val hairline = View(ctx)
        hairline.setBackgroundColor(Ui.CODE_STROKE)
        hairline.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        panel.addView(hairline)

        val tv = TextView(ctx)
        tv.typeface = Typeface.MONOSPACE
        tv.textSize = 13.5f * Ui.textScale
        tv.setTextColor(Ui.CODE_TEXT)
        tv.setLineSpacing(0f, 1.3f)
        tv.setPadding(Ui.dp(ctx, 14), Ui.dp(ctx, 12), Ui.dp(ctx, 14), Ui.dp(ctx, 12))
        tv.text = block.code.ifEmpty { " " }
        tv.layoutParams = ViewGroup.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )

        val scroll = HorizontalScrollView(ctx)
        scroll.isHorizontalScrollBarEnabled = false
        scroll.layoutParams = Ui.matchWrap()
        scroll.addView(tv)
        panel.addView(scroll)
        return panel
    }

    private fun copyButton(ctx: Context, code: String): LinearLayout {
        val button = Ui.row(ctx)
        button.tag = COPY_TAG
        button.gravity = Gravity.CENTER
        button.setPadding(Ui.dp(ctx, 8), Ui.dp(ctx, 5), Ui.dp(ctx, 8), Ui.dp(ctx, 5))
        button.layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        button.isClickable = true
        button.addView(Ui.icon(ctx, R.drawable.ic_copy, Ui.CODE_MUTED, 15))
        val label = Ui.text(ctx, "Copy", 12.5f, Ui.CODE_MUTED)
        label.setPadding(Ui.dp(ctx, 5), 0, 0, 0)
        button.addView(label)
        button.setOnClickListener {
            val clipboard = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            clipboard?.setPrimaryClip(ClipData.newPlainText("Code", code))
            Toast.makeText(ctx, "Code copied", Toast.LENGTH_SHORT).show()
        }
        return button
    }
}
