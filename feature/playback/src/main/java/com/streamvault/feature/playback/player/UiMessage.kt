package com.streamvault.feature.playback.player

import android.content.Context
import androidx.annotation.StringRes

/**
 * A user-visible message that is resolved to the current language only at the edge that has a
 * [Context]. Pure playback logic returns this instead of English text, so it stays testable and
 * localized. [raw] carries text that already is final (for example a provider-supplied message).
 */
internal class UiMessage private constructor(
    @StringRes val res: Int,
    val args: List<Any>,
    val raw: String?
) {
    /** Nested [UiMessage] arguments are resolved first, so a message can embed another localized text. */
    fun resolve(context: Context): String {
        raw?.let { return it }
        if (args.isEmpty()) return context.getString(res)
        return context.getString(res, *args.map { if (it is UiMessage) it.resolve(context) else it }.toTypedArray())
    }

    override fun equals(other: Any?): Boolean =
        other is UiMessage && res == other.res && args == other.args && raw == other.raw

    override fun hashCode(): Int = 31 * (31 * res + args.hashCode()) + (raw?.hashCode() ?: 0)

    override fun toString(): String = raw ?: "UiMessage(res=$res, args=$args)"

    companion object {
        fun of(@StringRes res: Int, vararg args: Any): UiMessage = UiMessage(res, args.toList(), null)
        fun raw(text: String): UiMessage = UiMessage(0, emptyList(), text)
    }
}
