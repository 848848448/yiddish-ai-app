package com.yiddishai.app

import android.content.Context
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

/**
 * The Yiddish AI design system v2 — one place for the whole look, the
 * dispatch-app pattern: pure framework views + GradientDrawable shapes,
 * no extra dependencies. The look targets a top-tier 2026 AI chat app:
 * a soft warm-neutral backdrop, surface-white assistant bubbles with a
 * soft shadow, deep-green user bubbles with white text, a floating
 * composer pill, and a gradient brand mark. The palette follows the
 * system night mode; call [init] before building any UI.
 * All screens are RTL; helpers here are direction-agnostic.
 */
object Ui {
    // ---- palette (resolved after init) ----
    var dark: Boolean = false
        private set

    fun init(ctx: Context) {
        val mode = ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK
        dark = mode == Configuration.UI_MODE_NIGHT_YES
    }

    val ACCENT = Color.rgb(0, 168, 132)        // #00A884 — primary / mic / send
    val ACCENT_DARK = Color.rgb(0, 128, 102)
    val BRAND_DEEP = Color.rgb(7, 94, 84)      // #075E54 — user bubble, gradient anchor
    val BRAND_GRAD_TOP = Color.rgb(0, 191, 165)   // #00BFA5
    val BRAND_GRAD_BOT = Color.rgb(0, 105, 92)    // #00695C
    val RECORD_RED = Color.rgb(229, 72, 77)
    val ON_ACCENT = Color.WHITE

    val BG: Int get() = if (dark) Color.rgb(10, 15, 19) else Color.rgb(246, 244, 240)          // soft warm gray / near-black
    val BAR: Int get() = if (dark) Color.rgb(19, 26, 31) else Color.WHITE                      // top bar
    val SURFACE: Int get() = if (dark) Color.rgb(29, 38, 44) else Color.WHITE                  // assistant bubble / cards / chips
    val USER_BUBBLE: Int get() = if (dark) Color.rgb(0, 92, 75) else BRAND_DEEP                // deep green, white text
    val USER_TEXT: Int = Color.WHITE
    val FIELD: Int get() = if (dark) Color.rgb(29, 38, 44) else Color.WHITE                    // composer pill
    val TEXT: Int get() = if (dark) Color.rgb(235, 238, 240) else Color.rgb(23, 28, 32)
    val MUTED: Int get() = if (dark) Color.rgb(140, 152, 160) else Color.rgb(105, 116, 122)
    val STROKE: Int get() = if (dark) Color.rgb(45, 57, 65) else Color.rgb(224, 219, 211)
    val ERROR_TEXT: Int get() = if (dark) Color.rgb(255, 138, 142) else Color.rgb(176, 42, 47)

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

    /** Chat bubble: 18dp corners, with the small 5dp tail corner on the speaker's side at the bottom. */
    fun bubbleShape(ctx: Context, fill: Int, mine: Boolean): GradientDrawable {
        val g = GradientDrawable()
        g.shape = GradientDrawable.RECTANGLE
        g.setColor(fill)
        val big = dp(ctx, 18).toFloat()
        val small = dp(ctx, 5).toFloat()
        // cornerRadii order: TL, TR, BR, BL (x,y pairs). In this RTL app the
        // user's bubble hugs the right edge, the assistant's the left edge.
        g.cornerRadii = if (mine)
            floatArrayOf(big, big, big, big, small, small, big, big)   // small = bottom-right
        else
            floatArrayOf(big, big, big, big, big, big, small, small)   // small = bottom-left
        return g
    }

    // ---- brand ----
    /**
     * The app mark: a rounded square with the brand gradient and the
     * white speech-bubble glyph (the launcher foreground), used in the
     * top bar, the empty state and the updates screen so all three match
     * the launcher icon.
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
        elev(ctx, f, 2)
        return f
    }

    // ---- text ----
    fun text(ctx: Context, s: String, sizeSp: Float = 15f, color: Int = TEXT, bold: Boolean = false): TextView {
        val t = TextView(ctx)
        t.text = s
        t.textSize = sizeSp
        t.setTextColor(color)
        if (bold) t.setTypeface(null, Typeface.BOLD)
        t.setLineSpacing(0f, 1.2f)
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

    /** A calm rounded card with consistent padding; add children to it. */
    fun card(ctx: Context): LinearLayout {
        val c = col(ctx)
        c.background = rounded(ctx, SURFACE, 14, STROKE)
        c.setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
        c.layoutParams = matchWrap(0, dp(ctx, 10))
        return c
    }

    // ---- controls ----
    fun button(ctx: Context, label: String, bg: Int = ACCENT, onClick: () -> Unit): Button {
        val b = Button(ctx)
        b.text = label
        b.textSize = 15f
        b.setTypeface(null, Typeface.BOLD)
        b.setTextColor(Color.WHITE)
        b.isAllCaps = false
        b.background = rounded(ctx, bg, 12)
        b.minHeight = dp(ctx, 52)
        b.setPadding(dp(ctx, 16), 0, dp(ctx, 16), 0)
        b.layoutParams = matchWrap(dp(ctx, 5), dp(ctx, 5))
        b.setOnClickListener { onClick() }
        return b
    }
    fun ghostButton(ctx: Context, label: String, onClick: () -> Unit): Button {
        val b = button(ctx, label, SURFACE) { onClick() }
        b.background = rounded(ctx, SURFACE, 12, STROKE)
        b.setTextColor(TEXT)
        return b
    }

    /** A tappable example-question pill for the empty state. */
    fun chip(ctx: Context, label: String, onClick: () -> Unit): TextView {
        val t = text(ctx, label, 15f, TEXT)
        t.background = rounded(ctx, SURFACE, 22, STROKE)
        t.setPadding(dp(ctx, 18), dp(ctx, 12), dp(ctx, 18), dp(ctx, 12))
        t.gravity = Gravity.CENTER
        t.maxWidth = (ctx.resources.displayMetrics.widthPixels * 0.86).toInt()
        elev(ctx, t, 1)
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
}
