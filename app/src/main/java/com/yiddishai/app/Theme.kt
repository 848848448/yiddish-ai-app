package com.yiddishai.app

import android.content.Context
import android.content.res.Configuration

/**
 * The owner's appearance choices (Settings → Appearance), resolved
 * in one place. The preferences themselves live in [Store] (keys
 * "theme" and "text_size"); this object turns them into the two
 * answers the UI needs — dark or not, and the answer-text scale —
 * and the labels the Settings dialogs show. [Ui.init] consults it
 * at every Activity start, so a choice made in Settings applies on
 * the next screen, and on the chat screen when it resumes.
 */
object Theme {

    const val SYSTEM = "system"
    const val LIGHT = "light"
    const val DARK = "dark"

    const val SMALL = "small"
    const val MEDIUM = "medium"
    const val LARGE = "large"

    /** Dark right now? The saved theme wins; SYSTEM follows the phone's night mode. */
    fun isDark(ctx: Context): Boolean = when (Store.themePref(ctx)) {
        LIGHT -> false
        DARK -> true
        else -> (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    /** The answer/user text scale for the saved size: 0.9 / 1.0 / 1.12. */
    fun textScale(ctx: Context): Float = when (Store.textSizePref(ctx)) {
        SMALL -> 0.9f
        LARGE -> 1.12f
        else -> 1.0f
    }

    fun themeLabel(pref: String): String = when (pref) {
        LIGHT -> "Light"
        DARK -> "Dark"
        else -> "System"
    }

    fun sizeLabel(pref: String): String = when (pref) {
        SMALL -> "Small"
        LARGE -> "Large"
        else -> "Medium"
    }
}
