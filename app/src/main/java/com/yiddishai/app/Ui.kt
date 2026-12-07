package com.yiddishai.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat

/**
 * The Yiddish AI design system v3 — one place for the whole look, the
 * dispatch-app pattern: pure framework views + GradientDrawable shapes,
 * no extra dependencies. The look models today's ChatGPT mobile app:
 * a clean white background (near-black in dark mode), flat and light,
 * no heavy shadows, generous whitespace, assistant answers as plain
 * text with a small brand mark, the user's words in a light gray
 * rounded bubble on the right, and one floating composer pill.
 * The interface is English, LTR. The palette follows the system night
 * mode; call [init] before building any UI.
 */
object Ui {
    // ---- palette (resolved after init) ----
    var dark: Boolean = false
        private set

    fun init(ctx: Context) {
        val mode = ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        dark = mode == Configuration.UI_MODE_NIGHT_YES
    }

    val ACCENT = Color.rgb(0, 168, 132)        // #00A884 — brand green (check mark, links)
    val BRAND_DEEP = Color.rgb(7, 94, 84)      // #075E54 — gradient anchor
    val BRAND_GRAD_TOP = Color.rgb(0, 191, 165)   // #00BFA5
    val BRAND_GRAD_BOT = Color.rgb(0, 105, 92)    // #00695C
    val RECORD_RED = Color.rgb(229, 72, 77)
    val ON_ACCENT = Color.WHITE

    val BG: Int get() = if (dark) Color.rgb(13, 13, 13) else Color.WHITE                       // #0D0D0D / white
    val BAR: Int get() = BG                                                                      // top bar = background, flat
    val SURFACE: Int get() = if (dark) Color.rgb(27, 27, 27) else Color.WHITE                    // cards
    val DRAWER_BG: Int get() = if (dark) Color.rgb(23, 23, 23) else Color.rgb(249, 249, 249)     // side drawer
    val PILL: Int get() = if (dark) Color.rgb(47, 47, 47) else Color.rgb(244, 244, 244)          // composer pill / selected row
    val USER_BUBBLE: Int get() = PILL                                                            // light gray bubble
    val FIELD: Int get() = PILL                                                                  // legacy alias
    val TEXT: Int get() = if (dark) Color.rgb(236, 236, 236) else Color.rgb(13, 13, 13)
    val USER_TEXT: Int get() = TEXT
    val MUTED: Int get() = if (dark) Color.rgb(155, 155, 160) else Color.rgb(107, 107, 112)
    val STROKE: Int get() = if (dark) Color.rgb(44, 44, 44) else Color.rgb(231, 231, 231)
    val SEND_BG: Int get() = if (dark) Color.WHITE else Color.rgb(13, 13, 13)                    // ChatGPT send disc
    val SEND_FG: Int get() = if (dark) Color.rgb(13, 13, 13) else Color.WHITE
    val ERROR_TEXT: Int get() = if (dark) Color.rgb(255, 130, 135) else Color.rgb(190, 40, 45)
    val CODE_PANEL: Int get() = if (dark) Color.rgb(34, 34, 36) else Color.rgb(23, 23, 23)
    val CODE_TEXT: Int = Color.rgb(238, 238, 238)
    val CODE_MUTED: Int = Color.rgb(170, 170, 175)
    val CODE_STROKE: Int get() = if (dark) Color.rgb(58, 58, 60) else Color.rgb(48, 48, 48)
    val INLINE_CODE_BG: Int get() = if (dark) Color.rgb(38, 38, 38) else Color.rgb(238, 238, 238)

    fun dp(ctx: Context, v: Int): Int = (v * ctx.resources.displayMetrics.density).toInt()

    fun elev(ctx: Context, v: View, dpVal: Int) {
        v.elevation = dp(ctx, dpVal).toFloat()
    }

    // ---- shapes ----
    fun rounded(ctx: Context, fill: Int, radiusDp: Int = 14, stroke: Int = 0): GradientDrawable {
        val g = GradientDrawable()
        g.shape = GradientDrawable.RECTANGLE
        g.setColor(fill)
        g.cornerRadius = dp(ctx, radiusDp).toFloat()
        if (stroke != 0) g.setStroke(dp(ctx, 1), stroke)
        return g
    }
    fun circle(fill: Int): GradientDrawable {
        val g = GradientDrawable()
        g.shape = GradientDrawable.OVAL
        g.setColor(fill)
        return g
    }
    /** The brand gradient (bright teal-green → deep green), diagonal. */
    fun brandGradient(ctx: Context, radiusDp: Int): GradientDrawable {
        val g = GradientDrawable()
        g.shape = GradientDrawable.RECTANGLE
        g.setColors(intArrayOf(BRAND_GRAD_TOP, BRAND_GRAD_BOT))
        g.orientation = GradientDrawable.Orientation.TL_BR
        g.cornerRadius = dp(ctx, radiusDp).toFloat()
        return g
    }

    /** The user's bubble: soft 20dp corners all round, flat. */
    fun bubbleShape(ctx: Context, fill: Int, mine: Boolean): GradientDrawable {
        val g = GradientDrawable()
        g.shape = GradientDrawable.RECTANGLE
        g.setColor(fill)
        g.cornerRadius = dp(ctx, 20).toFloat()
        return g
    }

    // ---- brand ----
    /**
     * The app mark: a rounded square with the brand gradient and the
     * white speech-bubble glyph (the launcher foreground), used next to
     * assistant answers, in the empty state and on the system screens,
     * so everything matches the launcher icon.
     */
    fun brandBadge(ctx: Context, sizeDp: Int): FrameLayout {
        val f = FrameLayout(ctx)
        f.background = brandGradient(ctx, sizeDp * 30 / 100)
        val iv = ImageView(ctx)
        iv.setImageResource(R.drawable.ic_launcher_foreground)
        val pad = dp(ctx, sizeDp * 15 / 100)
        iv.setPadding(pad, pad, pad, pad)
        iv.layoutParams = FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT)
        f.addView(iv)
        f.layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        return f
    }

    // ---- text ----
    fun text(ctx: Context, s: String, sizeSp: Float = 16f, color: Int = TEXT, bold: Boolean = false): TextView {
        val t = TextView(ctx)
        t.text = s
        t.textSize = sizeSp
        t.setTextColor(color)
        if (bold) t.setTypeface(null, Typeface.BOLD)
        t.setLineSpacing(0f, 1.35f)
        return t
    }
    fun muted(ctx: Context, s: String, sizeSp: Float = 13f): TextView = text(ctx, s, sizeSp, MUTED)

    // ---- layout helpers ----
    fun col(ctx: Context): LinearLayout {
        val l = LinearLayout(ctx)
        l.orientation = LinearLayout.VERTICAL
        return l
    }
    fun row(ctx: Context): LinearLayout {
        val l = LinearLayout(ctx)
        l.orientation = LinearLayout.HORIZONTAL
        l.gravity = Gravity.CENTER_VERTICAL
        return l
    }
    fun lp(w: Int, h: Int, mL: Int = 0, mT: Int = 0, mR: Int = 0, mB: Int = 0, weight: Float = 0f): LinearLayout.LayoutParams {
        val p = if (weight > 0f) LinearLayout.LayoutParams(0, h, weight) else LinearLayout.LayoutParams(w, h)
        p.setMargins(mL, mT, mR, mB)
        return p
    }
    fun matchWrap(mT: Int = 0, mB: Int = 0): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply { setMargins(0, mT, 0, mB) }
    fun spacer(ctx: Context, hDp: Int): View {
        val v = View(ctx)
        v.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(ctx, hDp))
        return v
    }
    /** Invisible weighted filler that pushes a bubble to its side of the row. */
    fun filler(ctx: Context): View {
        val v = View(ctx)
        v.layoutParams = LinearLayout.LayoutParams(0, 1, 1f)
        return v
    }
    /** A 1px hairline divider in the stroke colour. */
    fun hairline(ctx: Context): View {
        val v = View(ctx)
        v.setBackgroundColor(STROKE)
        v.layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1)
        return v
    }

    /** A calm rounded card with consistent padding; add children to it. */
    fun card(ctx: Context): LinearLayout {
        val c = col(ctx)
        c.background = rounded(ctx, SURFACE, 16, STROKE)
        c.setPadding(dp(ctx, 16), dp(ctx, 14), dp(ctx, 16), dp(ctx, 14))
        c.layoutParams = matchWrap(0, dp(ctx, 10))
        return c
    }

    // ---- controls ----
    fun button(ctx: Context, label: String, bg: Int = SEND_BG, fg: Int = SEND_FG, onClick: () -> Unit): Button {
        val b = Button(ctx)
        b.text = label
        b.textSize = 15f
        b.setTypeface(null, Typeface.BOLD)
        b.setTextColor(fg)
        b.isAllCaps = false
        b.background = rounded(ctx, bg, 24)
        b.minHeight = dp(ctx, 50)
        b.setPadding(dp(ctx, 18), 0, dp(ctx, 18), 0)
        b.layoutParams = matchWrap(dp(ctx, 5), dp(ctx, 5))
        b.setOnClickListener { onClick() }
        return b
    }
    fun ghostButton(ctx: Context, label: String, onClick: () -> Unit): Button {
        val b = button(ctx, label, SURFACE, TEXT) { onClick() }
        b.background = rounded(ctx, SURFACE, 24, STROKE)
        return b
    }

    /** A tappable suggestion pill for the empty state. */
    fun chip(ctx: Context, label: String, onClick: () -> Unit): TextView {
        val t = text(ctx, label, 14.5f, TEXT)
        t.background = rounded(ctx, SURFACE, 20, STROKE)
        t.setPadding(dp(ctx, 16), dp(ctx, 11), dp(ctx, 16), dp(ctx, 11))
        t.gravity = Gravity.CENTER
        t.maxWidth = (ctx.resources.displayMetrics.widthPixels * 0.88).toInt()
        t.setOnClickListener { onClick() }
        return t
    }

    /** Bundled vector icon, tinted. */
    fun icon(ctx: Context, res: Int, color: Int, sizeDp: Int = 24): ImageView {
        val iv = ImageView(ctx)
        iv.setImageResource(res)
        iv.setColorFilter(color)
        iv.layoutParams = ViewGroup.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        return iv
    }

    private fun rippleBg(ctx: Context, borderless: Boolean): Drawable? {
        val tv = TypedValue()
        val attr = if (borderless) android.R.attr.selectableItemBackgroundBorderless
                   else android.R.attr.selectableItemBackground
        return if (ctx.theme.resolveAttribute(attr, tv, true)) ContextCompat.getDrawable(ctx, tv.resourceId) else null
    }

    /** A round icon button with the platform ripple and a full touch target. */
    fun iconBtn(ctx: Context, res: Int, color: Int, iconDp: Int = 24, btnDp: Int = 48, onClick: () -> Unit): FrameLayout {
        val f = FrameLayout(ctx)
        f.background = rippleBg(ctx, true)
        val iv = icon(ctx, res, color, iconDp)
        iv.layoutParams = FrameLayout.LayoutParams(dp(ctx, iconDp), dp(ctx, iconDp), Gravity.CENTER)
        f.addView(iv)
        f.isClickable = true
        f.setOnClickListener { onClick() }
        f.layoutParams = ViewGroup.LayoutParams(dp(ctx, btnDp), dp(ctx, btnDp))
        return f
    }

    /** A small quiet icon button for the per-answer actions (copy / share / regenerate). */
    fun actionBtn(ctx: Context, res: Int, desc: String, onClick: () -> Unit): FrameLayout {
        val f = iconBtn(ctx, res, MUTED, 19, 40) { onClick() }
        f.contentDescription = desc
        return f
    }
}
