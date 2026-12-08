package app.naviamp.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection

/**
 * Playback controls and the playback timeline (elapsed time, waveform, duration) run left to right
 * in every language, as media transport controls conventionally do. The waveform already draws and
 * seeks left to right, so its time labels and the previous/next buttons follow the same direction.
 */
@Composable
internal fun NaviampPlaybackDirection(content: @Composable () -> Unit) =
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr, content = content)

/**
 * Media text such as a title or artist name keeps its own reading order inside a right-to-left
 * interface: "9 Days" must not read "Days 9". A first-strong isolate lets the text choose its own
 * direction while the line stays aligned with the interface.
 */
@Composable
internal fun naviampMediaText(text: String): String = naviampMediaText(text, LocalLayoutDirection.current)

internal fun naviampMediaText(text: String, direction: LayoutDirection): String =
    if (direction == LayoutDirection.Rtl && text.isNotEmpty()) "⁨$text⁩" else text

/**
 * Lays out a list of artist credits in the direction its names read, the way the same credits
 * joined into one line of text are ordered: the first name's script decides, and names without
 * a directional letter keep the surrounding direction.
 */
@Composable
internal fun NaviampCreditsDirection(names: List<String>, content: @Composable () -> Unit) =
    CompositionLocalProvider(
        LocalLayoutDirection provides naviampCreditsDirection(names, LocalLayoutDirection.current),
        content = content,
    )

internal fun naviampCreditsDirection(names: List<String>, ambient: LayoutDirection): LayoutDirection =
    names.firstNotNullOfOrNull { name -> name.firstNotNullOfOrNull(Char::strongDirection) } ?: ambient

private fun Char.strongDirection(): LayoutDirection? = when {
    isRightToLeftLetter() -> LayoutDirection.Rtl
    isLetter() -> LayoutDirection.Ltr
    else -> null
}

/** Hebrew, Arabic, Syriac, Thaana, NKo, Samaritan, Mandaic and their presentation forms. */
private fun Char.isRightToLeftLetter(): Boolean =
    isLetter() && (this in '֐'..'ࣿ' || this in 'יִ'..'﷿' || this in 'ﹰ'..'﻾')
