package app.naviamp.ui

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.FocusInteraction
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.library_letter_index
import app.naviamp.ui.generated.resources.library_letter_index_symbols
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

internal const val NaviampLibraryLetterRailTestTag = "library-letter-rail"

/** The quick index groups: numbers and symbols first, then A–Z. */
internal val NaviampLibraryLetters: List<Char> = listOf('#') + ('A'..'Z')

/** How long a scrub or arrow key rests on a letter before the library jumps to it. */
internal const val NaviampLibraryLetterSettleMillis = 140L

/** How long the rail keeps reporting a chosen letter while the list catches up with the jump. */
private const val LetterHoldMillis = 1_500L

/** The letter under [y] in a rail [height] tall that shows every letter at an equal height. */
internal fun naviampLibraryLetterAt(y: Float, height: Int): Char {
    if (height <= 0) return NaviampLibraryLetters.first()
    val index = (y / height * NaviampLibraryLetters.size).toInt()
    return NaviampLibraryLetters[index.coerceIn(0, NaviampLibraryLetters.lastIndex)]
}

/**
 * Chooses quick-index letters for taps, scrubbing, keys and accessibility services. A letter that
 * is only passed over while scrubbing is never requested, so a drag across the rail does not start
 * a library load for every letter on the way.
 */
internal class NaviampLibraryLetterRailState(
    private val scope: CoroutineScope,
    private val settleMillis: Long = NaviampLibraryLetterSettleMillis,
) {
    /** The letter the user chose, until the list shows it. */
    var chosen by mutableStateOf<Char?>(null)
        private set
    var onJump: (Char) -> Unit = {}
    var listLetter: () -> Char = { NaviampLibraryLetters.first() }
    private var job: Job? = null
    private var waiting: Char? = null

    /**
     * A chosen letter the library has no group for, kept as the keyboard and accessibility cursor
     * while the list stays where that jump left it ([cursorListLetter]). Without it, stepping
     * back from C past a missing B would land on C again and never reach A.
     */
    private var cursor by mutableStateOf<Char?>(null)
    private var cursorListLetter: Char? = null

    val letter: Char get() = chosen ?: cursor?.takeIf { listLetter() == cursorListLetter } ?: listLetter()

    /** Requests [letter] now, or once the pointer or key has rested on it when [settle] is set. */
    fun choose(letter: Char, settle: Boolean = false) {
        if (settle && chosen == letter) return
        start(letter, if (settle) settleMillis else 0L, stepping = false)
    }

    /** Requests a letter that was still settling, when the scrub ends on it. */
    fun commit() {
        waiting?.let { start(it, 0L, stepping = false) }
    }

    /** Drops a letter that was still settling when the scrub is cancelled: no jump is requested. */
    fun cancel() {
        if (waiting == null) return
        job?.cancel()
        job = null
        waiting = null
        chosen = null
    }

    /** Moves [steps] letters from the current one; false at either end of the index. */
    fun step(steps: Int): Boolean {
        val current = NaviampLibraryLetters.indexOf(letter)
        val target = (current + steps).coerceIn(0, NaviampLibraryLetters.lastIndex)
        if (target == current) return false
        val next = NaviampLibraryLetters[target]
        if (chosen != next) start(next, settleMillis, stepping = true)
        return true
    }

    /** [stepping] marks a keyboard or accessibility step, whose place survives a missing letter. */
    private fun start(letter: Char, wait: Long, stepping: Boolean) {
        job?.cancel()
        cursor = null
        chosen = letter
        waiting = letter
        if (wait == 0L) deliver(letter)
        job = scope.launch {
            if (wait > 0L) {
                delay(wait)
                deliver(letter)
            }
            withTimeoutOrNull(LetterHoldMillis) { snapshotFlow { listLetter() }.first { it == letter } }
            val landedOn = listLetter()
            if (stepping && landedOn != letter) {
                cursor = letter
                cursorListLetter = landedOn
            }
            chosen = null
        }
    }

    private fun deliver(letter: Char) {
        waiting = null
        onJump(letter)
    }
}

/**
 * The Library quick index. It keeps its compact letters, and is one adjustable control for
 * accessibility services and the keyboard: its letters are too short to be separate targets.
 * Touch can tap a letter or scrub along the rail.
 */
@Composable
internal fun NaviampLibraryLetterRail(
    colors: NaviampColors,
    /** The index letter of the first row the list shows. */
    listLetter: () -> Char,
    onJumpToLetter: (Char) -> Unit,
    modifier: Modifier = Modifier,
) {
    val scope = rememberCoroutineScope()
    val state = remember(scope) { NaviampLibraryLetterRailState(scope) }
    SideEffect {
        state.onJump = onJumpToLetter
        state.listLetter = listLetter
    }
    val letters = NaviampLibraryLetters
    val letter = state.chosen ?: listLetter()
    val index = letters.indexOf(letter).coerceAtLeast(0)
    val label = stringResource(Res.string.library_letter_index)
    val symbols = stringResource(Res.string.library_letter_index_symbols)
    val scroll = rememberScrollState()
    // Scrubbing needs every letter on screen; a rail too short for that scrolls instead.
    val fits = scroll.maxValue == 0
    var focused by remember { mutableStateOf(false) }
    val interactions = remember { letters.map { MutableInteractionSource() } }
    // The focused rail marks its current letter the way a focused letter was marked before.
    LaunchedEffect(focused, index) {
        if (!focused) return@LaunchedEffect
        if (scroll.maxValue in 1 until Int.MAX_VALUE) scroll.scrollTo(index * scroll.maxValue / letters.lastIndex)
        val focus = FocusInteraction.Focus()
        interactions[index].emit(focus)
        try {
            awaitCancellation()
        } finally {
            withContext(NonCancellable) { interactions[index].emit(FocusInteraction.Unfocus(focus)) }
        }
    }
    // The outer box is the one control accessibility services and the keyboard see; the scrolling
    // letters inside it are only drawn and touched.
    Box(
        modifier = modifier
            .width(NaviampMinimumTouchTarget)
            .onFocusChanged { focused = it.isFocused }
            .onKeyEvent { event ->
                if (event.type != KeyEventType.KeyDown) return@onKeyEvent false
                when (event.key) {
                    Key.DirectionUp -> state.step(-1)
                    Key.DirectionDown -> state.step(1)
                    Key.PageUp -> state.step(-5)
                    Key.PageDown -> state.step(5)
                    Key.MoveHome -> state.step(-letters.size)
                    Key.MoveEnd -> state.step(letters.size)
                    Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar -> {
                        state.choose(state.letter)
                        true
                    }
                    else -> false
                }
            }
            .focusable()
            .clearAndSetSemantics {
                testTag = NaviampLibraryLetterRailTestTag
                contentDescription = label
                stateDescription = if (letter == '#') symbols else letter.toString()
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = index.toFloat(),
                    range = 0f..letters.lastIndex.toFloat(),
                    steps = letters.size - 2,
                )
                setProgress { target ->
                    if (!target.isFinite()) return@setProgress false
                    state.choose(letters[target.roundToInt().coerceIn(0, letters.lastIndex)])
                    true
                }
            },
    ) {
        Column(
            verticalArrangement = Arrangement.spacedBy(2.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(scroll)
                .pointerInput(fits) {
                    if (!fits) return@pointerInput
                    detectVerticalDragGestures(
                        onDragStart = { state.choose(naviampLibraryLetterAt(it.y, size.height), settle = true) },
                        onDragEnd = state::commit,
                        onDragCancel = state::cancel,
                    ) { change, _ ->
                        change.consume()
                        state.choose(naviampLibraryLetterAt(change.position.y, size.height), settle = true)
                    }
                }
                .padding(start = NaviampMinimumTouchTarget - LetterColumnWidth),
        ) {
            letters.forEachIndexed { position, railLetter ->
                Text(
                    text = railLetter.toString(),
                    color = colors.secondaryText,
                    fontSize = 10.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth()
                        // The rail is the single focus stop; arrow keys move between its letters.
                        .focusProperties { canFocus = false }
                        .clickable(interactions[position], LocalIndication.current) { state.choose(railLetter) }
                        .padding(vertical = 2.dp),
                )
            }
        }
    }
}

private val LetterColumnWidth = 36.dp
