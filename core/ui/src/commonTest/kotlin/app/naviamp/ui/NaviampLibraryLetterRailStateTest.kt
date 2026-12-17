package app.naviamp.ui

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class NaviampLibraryLetterRailStateTest {
    @Test
    fun theIndexStartsWithNumbersAndSymbolsThenTheAlphabet() {
        assertEquals(27, NaviampLibraryLetters.size)
        assertEquals('#', NaviampLibraryLetters.first())
        assertEquals('Z', NaviampLibraryLetters.last())
    }

    @Test
    fun aPositionOnTheRailMapsToItsLetter() {
        assertEquals('#', naviampLibraryLetterAt(0f, 540))
        assertEquals('A', naviampLibraryLetterAt(20f, 540))
        assertEquals('M', naviampLibraryLetterAt(13.5f * 20f, 540))
        assertEquals('Z', naviampLibraryLetterAt(539f, 540))
        // A drag that leaves the rail stays on the nearest end.
        assertEquals('#', naviampLibraryLetterAt(-40f, 540))
        assertEquals('Z', naviampLibraryLetterAt(900f, 540))
        assertEquals('#', naviampLibraryLetterAt(10f, 0))
    }

    @Test
    fun aChosenLetterIsRequestedAtOnce() = runTest {
        val jumps = mutableListOf<Char>()
        val state = NaviampLibraryLetterRailState(backgroundScope, settleMillis = 100).apply { onJump = { jumps += it } }
        state.choose('M')
        assertEquals(listOf('M'), jumps)
        assertEquals('M', state.letter)
    }

    @Test
    fun scrubbingRequestsOnlyTheLetterItRestsOn() = runTest {
        val jumps = mutableListOf<Char>()
        val state = NaviampLibraryLetterRailState(backgroundScope, settleMillis = 100).apply { onJump = { jumps += it } }
        "BCDEF".forEach { letter ->
            state.choose(letter, settle = true)
            advanceTimeBy(30)
        }
        assertEquals(emptyList(), jumps)
        assertEquals('F', state.letter)
        advanceTimeBy(100)
        runCurrent()
        assertEquals(listOf('F'), jumps)
        // Staying on the letter does not ask for it again.
        state.choose('F', settle = true)
        advanceTimeBy(200)
        assertEquals(listOf('F'), jumps)
    }

    @Test
    fun liftingTheFingerRequestsTheLetterWithoutWaiting() = runTest {
        val jumps = mutableListOf<Char>()
        val state = NaviampLibraryLetterRailState(backgroundScope, settleMillis = 100).apply { onJump = { jumps += it } }
        state.choose('Q', settle = true)
        state.commit()
        assertEquals(listOf('Q'), jumps)
        state.commit()
        advanceTimeBy(500)
        assertEquals(listOf('Q'), jumps)
    }

    @Test
    fun stepsMoveFromTheLetterTheListShowsAndStopAtTheEnds() = runTest {
        val jumps = mutableListOf<Char>()
        var listLetter = 'C'
        val state = NaviampLibraryLetterRailState(backgroundScope, settleMillis = 100).apply {
            onJump = { jumps += it }
            this.listLetter = { listLetter }
        }
        assertEquals('C', state.letter)
        assertTrue(state.step(1))
        assertTrue(state.step(1))
        assertEquals('E', state.letter)
        advanceTimeBy(101)
        assertEquals(listOf('E'), jumps)
        assertTrue(state.step(-NaviampLibraryLetters.size))
        assertEquals('#', state.letter)
        assertFalse(state.step(-1))
        assertTrue(state.step(NaviampLibraryLetters.size))
        assertEquals('Z', state.letter)
        assertFalse(state.step(1))
    }

    @Test
    fun theRailFollowsTheListAgainOnceTheJumpHasHadTimeToLand() = runTest {
        var listLetter = 'C'
        val state = NaviampLibraryLetterRailState(backgroundScope, settleMillis = 100).apply { this.listLetter = { listLetter } }
        state.choose('T')
        assertEquals('T', state.chosen)
        // The library has nothing under T, so the list lands on the next letter it has.
        listLetter = 'W'
        advanceTimeBy(2_000)
        runCurrent()
        assertNull(state.chosen)
        assertEquals('W', state.letter)
    }

    /** With A and C but no B, two backward steps reach A even with a pause longer than the hold. */
    @Test
    fun stepsKeepTheirPlaceAcrossAMissingLetter() = runTest {
        val jumps = mutableListOf<Char>()
        var listLetter = 'C'
        val state = NaviampLibraryLetterRailState(backgroundScope, settleMillis = 100).apply {
            onJump = { letter -> jumps += letter; listLetter = if (letter <= 'A') 'A' else 'C' }
            this.listLetter = { listLetter }
        }
        assertTrue(state.step(-1))
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals(listOf('B'), jumps)
        assertEquals('C', listLetter, "the list lands on C, the first group at or after B")
        assertEquals('B', state.letter, "the cursor stays on B")
        assertTrue(state.step(-1))
        advanceTimeBy(101)
        runCurrent()
        assertEquals(listOf('B', 'A'), jumps)
    }

    /** Once the list moves for another reason, the rail follows it again. */
    @Test
    fun theCursorIsDroppedWhenTheListMovesOnItsOwn() = runTest {
        var listLetter = 'C'
        val state = NaviampLibraryLetterRailState(backgroundScope, settleMillis = 100).apply { this.listLetter = { listLetter } }
        state.step(-1)
        advanceTimeBy(5_000)
        runCurrent()
        assertEquals('B', state.letter)
        listLetter = 'K'
        assertEquals('K', state.letter)
    }

    @Test
    fun aCancelledScrubRequestsNothing() = runTest {
        val jumps = mutableListOf<Char>()
        val state = NaviampLibraryLetterRailState(backgroundScope, settleMillis = 100).apply { onJump = { jumps += it } }
        "KLM".forEach { state.choose(it, settle = true); advanceTimeBy(30) }
        state.cancel()
        advanceTimeBy(1_000)
        runCurrent()
        assertEquals(emptyList(), jumps)
        assertNull(state.chosen)
        // A cancel after the letter was already requested changes nothing.
        state.choose('Q')
        state.cancel()
        assertEquals(listOf('Q'), jumps)
        assertEquals('Q', state.chosen)
    }
}
