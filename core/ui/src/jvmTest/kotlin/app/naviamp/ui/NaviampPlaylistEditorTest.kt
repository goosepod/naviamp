package app.naviamp.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.runComposeUiTest
import androidx.compose.ui.test.swipeRight
import app.naviamp.domain.settings.TrackSwipeAction
import app.naviamp.domain.settings.PlaylistEditSwipeActions
import app.naviamp.domain.settings.TrackSwipeSettings
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampPlaylistEditorTest {
    @Test
    fun playlistEditingSwipeContextOnlyOffersDraftEditingActions() {
        assertEquals(
            listOf(
                TrackSwipeAction.None,
                TrackSwipeAction.Remove,
                TrackSwipeAction.MoveUp,
                TrackSwipeAction.MoveDown,
                TrackSwipeAction.MoveToTop,
                TrackSwipeAction.MoveToBottom,
            ),
            PlaylistEditSwipeActions,
        )
    }

    @Test
    fun playlistEditingActionsReorderAndRemoveTracks() {
        val tracks = listOf("a", "b", "c", "d")

        assertEquals(listOf("c", "a", "b", "d"), applyPlaylistEditTrackAction(tracks, 2, TrackSwipeAction.MoveToTop))
        assertEquals(listOf("a", "c", "b", "d"), applyPlaylistEditTrackAction(tracks, 1, TrackSwipeAction.MoveDown))
        assertEquals(listOf("a", "c", "d"), applyPlaylistEditTrackAction(tracks, 1, TrackSwipeAction.Remove))
        assertEquals(listOf("a", "c", "d", "b"), applyPlaylistEditTrackAction(tracks, 1, TrackSwipeAction.MoveToBottom))
    }

    @Test
    fun aDraggedRowTravelsAsFarAsTheRowsMovedUnderIt() {
        // Nothing moved the rows apart from the scroll already counted in the drag offset.
        assertEquals(300f, playlistDragRowOffset(dragOffsetY = 300f, rowShiftPx = 0, dragStartRowShiftPx = 0))
        assertEquals(300f, playlistDragRowOffset(dragOffsetY = 300f, rowShiftPx = -500, dragStartRowShiftPx = -500))
        // Scrolling down a list taller than a layout moves its rows up by more than the scroll.
        assertEquals(360f, playlistDragRowOffset(dragOffsetY = 300f, rowShiftPx = -560, dragStartRowShiftPx = -500))
        assertEquals(240f, playlistDragRowOffset(dragOffsetY = 300f, rowShiftPx = -440, dragStartRowShiftPx = -500))
    }

    @Test
    fun dragPreviewMovesRowsAsideForTheDropGap() {
        assertEquals(3, playlistDragTargetIndex(fromIndex = 1, dragOffsetY = 90f, rowStepPx = 44f, lastIndex = 5))
        assertEquals(-44f, playlistDragGapOffset(rowIndex = 2, fromIndex = 1, targetIndex = 3, rowStepPx = 44f))
        assertEquals(-44f, playlistDragGapOffset(rowIndex = 3, fromIndex = 1, targetIndex = 3, rowStepPx = 44f))
        assertEquals(0f, playlistDragGapOffset(rowIndex = 4, fromIndex = 1, targetIndex = 3, rowStepPx = 44f))

        assertEquals(1, playlistDragTargetIndex(fromIndex = 3, dragOffsetY = -90f, rowStepPx = 44f, lastIndex = 5))
        assertEquals(44f, playlistDragGapOffset(rowIndex = 1, fromIndex = 3, targetIndex = 1, rowStepPx = 44f))
        assertEquals(44f, playlistDragGapOffset(rowIndex = 2, fromIndex = 3, targetIndex = 1, rowStepPx = 44f))
    }

    @Test
    fun germanEditHeaderKeepsEveryLabelOnOneLineAtPhoneWidth() = editHeaderInGerman(width = 360.dp)

    @Test
    fun germanEditHeaderStacksActionsWhenTheyCannotShareARow() = editHeaderInGerman(width = 200.dp, actionsShareRow = false)

    @Test
    fun englishEditHeaderKeepsTitleAndActionsOnOneRowAtPhoneWidth() = withLocale("en") {
        runComposeUiTest {
            setContent {
                Box(Modifier.width(360.dp)) {
                    StandardPlaylistManagementList(
                        colors = NaviampColors(),
                        initialTracks = listOf(SharedTrackRowUi(id = "a", title = "Humble Me", subtitle = "Norah Jones")),
                        onTrackSelected = {},
                        onSave = {},
                    )
                }
            }
            val title = onNodeWithText("Playlist tracks", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val save = onNodeWithText("Save changes", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertEquals(title.center.y, save.center.y, 0.5f)
            assertTrue(save.left > title.right)
            assertEquals(onRoot().fetchSemanticsNode().size.width.toFloat(), save.right, 24f)
        }
    }

    @Test
    fun editHeaderMirrorsTitleAndActionsInRightToLeftLayouts() = withLocale("en") {
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.width(360.dp)) { editHeaderList() }
                }
            }
            val rootWidth = onRoot().fetchSemanticsNode().size.width.toFloat()
            val title = onNodeWithText("Playlist tracks", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val undo = onNodeWithText("Undo", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val save = onNodeWithText("Save changes", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertEquals(rootWidth, title.right, 0.5f)
            assertTrue(save.right <= undo.left && undo.right <= title.left, "RTL order is title, Undo, Save: $title $undo $save")
            assertEquals(0f, save.left, 24f)
        }
    }

    @Test
    fun stackedEditHeaderActionsAlignToTheStartEdgeInRightToLeftLayouts() = withLocale("de") {
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    Box(Modifier.width(200.dp)) { editHeaderList() }
                }
            }
            val rootWidth = onRoot().fetchSemanticsNode().size.width.toFloat()
            val title = onNodeWithText("Titel der Wiedergabeliste", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val undo = onNodeWithText("Rückgängig", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val save = onNodeWithText("Änderungen speichern", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            assertEquals(rootWidth, title.right, 0.5f)
            assertTrue(save.top >= undo.bottom && undo.top >= title.bottom)
            assertEquals(0f, undo.left, 24f)
            assertEquals(0f, save.left, 24f)
        }
    }

    @Test
    fun oversizedGermanActionLabelWrapsInsteadOfClippingAtLargeFontScale() = withLocale("de") {
        runComposeUiTest {
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(density = 1f, fontScale = 2f)) {
                    Box(Modifier.width(200.dp)) { editHeaderList() }
                }
            }
            val rootWidth = onRoot().fetchSemanticsNode().size.width.toFloat()
            val node = onNodeWithText("Änderungen speichern", useUnmergedTree = true).assertExists()
            val results = mutableListOf<TextLayoutResult>()
            node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
            val layout = results.single()
            assertTrue(layout.lineCount > 1, "The label must wrap when it is wider than its own row")
            assertEquals(layout.layoutInput.text.length, layout.getLineEnd(layout.lineCount - 1, visibleEnd = true))
            (0 until layout.lineCount).forEach { line ->
                assertTrue(!layout.isLineEllipsized(line))
                assertTrue(layout.getLineRight(line) <= layout.size.width + 0.5f, "Line $line is clipped: ${layout.getLineRight(line)} > ${layout.size.width}")
            }
            assertTrue(!layout.didOverflowHeight)
            val bounds = node.fetchSemanticsNode().boundsInRoot
            assertTrue(bounds.left >= 0f && bounds.right <= rootWidth + 0.5f, "Save label must fit inside the pane: $bounds")
        }
    }

    @Composable
    private fun editHeaderList() {
        StandardPlaylistManagementList(
            colors = NaviampColors(),
            initialTracks = listOf(SharedTrackRowUi(id = "a", title = "Humble Me", subtitle = "Norah Jones")),
            onTrackSelected = {},
            onSave = {},
        )
    }

    private fun editHeaderInGerman(width: Dp, actionsShareRow: Boolean = true) = withLocale("de") {
        runComposeUiTest {
            setContent {
                Box(Modifier.width(width).background(Color.Black)) {
                    StandardPlaylistManagementList(
                        colors = NaviampColors(),
                        initialTracks = listOf(SharedTrackRowUi(id = "a", title = "Humble Me", subtitle = "Norah Jones")),
                        onTrackSelected = {},
                        onSave = {},
                    )
                }
            }

            val rootWidth = onRoot().fetchSemanticsNode().size.width.toFloat()
            listOf("Titel der Wiedergabeliste", "Rückgängig", "Änderungen speichern").forEach { label ->
                val node = onNodeWithText(label, useUnmergedTree = true).assertExists()
                val results = mutableListOf<TextLayoutResult>()
                node.performSemanticsAction(SemanticsActions.GetTextLayoutResult) { it(results) }
                assertEquals(1, results.single().lineCount, "\"$label\" must stay on one line at $width")
                val layout = results.single()
                assertTrue(
                    !layout.isLineEllipsized(0) && layout.multiParagraph.intrinsics.maxIntrinsicWidth <= layout.size.width + 0.5f,
                    "\"$label\" must be shown in full at $width",
                )
                val bounds = node.fetchSemanticsNode().boundsInRoot
                assertTrue(bounds.left >= 0f && bounds.right <= rootWidth + 0.5f, "\"$label\" must fit inside $width: $bounds")
            }
            val undo = onNodeWithText("Rückgängig", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val save = onNodeWithText("Änderungen speichern", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            if (actionsShareRow) {
                assertTrue(save.left >= undo.right, "Save stays after Undo: undo=$undo save=$save")
                assertEquals(undo.center.y, save.center.y, 0.5f)
            } else {
                assertTrue(save.top >= undo.bottom, "Save moves below Undo: undo=$undo save=$save")
            }
            assertTrue(onNodeWithText("Humble Me").fetchSemanticsNode().boundsInRoot.top >= save.bottom)
        }
    }

    private fun withLocale(language: String, block: () -> Unit) {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag(language))
            block()
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun editablePlaylistRowsKeepBothMetadataLinesVisibleAtLargeFontScale() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(
                androidx.compose.ui.platform.LocalDensity provides androidx.compose.ui.unit.Density(
                    density = 1f,
                    fontScale = 2f,
                ),
            ) {
                StandardPlaylistManagementList(
                    colors = NaviampColors(),
                    initialTracks = listOf(
                        SharedTrackRowUi(id = "with-artist", title = "Track with artist", subtitle = "Visible Artist"),
                    ),
                    onTrackSelected = {},
                    onSave = {},
                )
            }
        }

        val titleBounds = onNodeWithText("Track with artist", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        val artistBounds = onNodeWithText("Visible Artist", useUnmergedTree = true)
            .assertIsDisplayed().fetchSemanticsNode().boundsInRoot
        assertTrue(artistBounds.center.y > titleBounds.center.y)
    }

    @Test
    fun smartAndEditablePlaylistRowsShareArtistAndMissingMetadataPolicy() = runComposeUiTest {
        setContent {
            Column {
                StandardPlaylistManagementList(
                    colors = NaviampColors(),
                    initialTracks = listOf(
                        SharedTrackRowUi(id = "standard", title = "Standard track", subtitle = "Standard Artist"),
                        SharedTrackRowUi(id = "standard-missing", title = "Standard missing artist", subtitle = ""),
                    ),
                    onTrackSelected = {},
                    onSave = {},
                )
                SmartPlaylistTrackList(
                    colors = NaviampColors(),
                    tracks = listOf(
                        SharedTrackRowUi(id = "smart", title = "Smart track", subtitle = "Smart Artist"),
                        SharedTrackRowUi(id = "smart-missing", title = "Smart missing artist", subtitle = ""),
                    ),
                    onTrackSelected = {},
                )
            }
        }

        onNodeWithText("Standard Artist").assertIsDisplayed()
        onNodeWithText("Smart Artist").assertIsDisplayed()
        onNodeWithText("Standard missing artist").assertIsDisplayed()
        onNodeWithText("Smart missing artist").assertIsDisplayed()
    }

    @Test
    fun editablePlaylistRowStepAccountsForScaledTitleAndArtistLines() {
        assertEquals(52f, playlistManagementRowStepPx(density = 1f, fontScale = 1f))
        assertEquals(68f, playlistManagementRowStepPx(density = 1f, fontScale = 2f))
    }

    @Test
    fun playlistRowsOmitMissingArtistMetadataInsteadOfRenderingABlankLine() {
        assertEquals("Artist", playlistTrackSubtitle(SharedTrackRowUi("artist", "Track", " Artist ")))
        assertEquals(null, playlistTrackSubtitle(SharedTrackRowUi("missing", "Track", "   ")))
    }

    @Test
    fun editorUndoRestoresMostRecentDraftEdit() = runComposeUiTest {
        setContent {
            StandardPlaylistEditorDialog(
                colors = NaviampColors(),
                playlistName = "Road Mix",
                initialTracks = testTracks(),
                onDismissRequest = {},
                onSave = {},
            )
        }

        onAllNodesWithContentDescription("Remove")[0].performClick()
        assertEquals(0, onAllNodesWithText("Track A").fetchSemanticsNodes().size)
        onNodeWithText("Undo").performClick()
        onNodeWithText("Track A").assertExists()
    }

    @Test
    fun failedRemoteSaveKeepsEditedDraftOpen() = runComposeUiTest {
        setContent {
            StandardPlaylistEditorDialog(
                colors = NaviampColors(),
                playlistName = "Road Mix",
                initialTracks = testTracks(),
                onDismissRequest = {},
                onSave = { error("Playlist update failed.") },
            )
        }

        onAllNodesWithContentDescription("Remove")[0].performClick()
        onNodeWithTag(StandardPlaylistSaveTestTag).performClick()
        waitForIdle()

        onNodeWithText("Playlist update failed.").assertExists()
        assertEquals(0, onAllNodesWithText("Track A").fetchSemanticsNodes().size)
    }

    @Test
    fun successfulInlineSaveClearsSavingAndAdvancesSavedBaseline() = runComposeUiTest {
        var savedTrackIds = emptyList<String>()
        setContent {
            CompositionLocalProvider(
                LocalTrackSwipeSettings provides TrackSwipeSettings(
                    playlistEditRight = TrackSwipeAction.Remove,
                ),
            ) {
                StandardPlaylistManagementList(
                    colors = NaviampColors(),
                    initialTracks = testTracks(),
                    onTrackSelected = {},
                    onSave = { tracks -> savedTrackIds = tracks.map { it.id } },
                )
            }
        }

        onNodeWithText("Track A").performTouchInput { swipeRight() }
        onNodeWithText("Save changes").performClick()
        waitForIdle()

        assertEquals(listOf("b"), savedTrackIds)
        onNodeWithText("Save changes").assertIsNotEnabled()
        assertEquals(0, onAllNodesWithText("Saving...").fetchSemanticsNodes().size)
    }

    @Test
    fun inlineSaveDoesNotRepeatAnExternallyDisplayedFailure() = runComposeUiTest {
        val failure = "Bandcamp playlist update failed."
        setContent {
            CompositionLocalProvider(
                LocalTrackSwipeSettings provides TrackSwipeSettings(
                    playlistEditRight = TrackSwipeAction.Remove,
                ),
            ) {
                Column {
                    Text(failure)
                    StandardPlaylistManagementList(
                        colors = NaviampColors(),
                        initialTracks = testTracks(),
                        onTrackSelected = {},
                        onSave = { throw IllegalStateException(failure) },
                        externallyDisplayedStatus = failure,
                    )
                }
            }
        }

        onNodeWithText("Track A").performTouchInput { swipeRight() }
        onNodeWithText("Save changes").performClick()
        waitForIdle()

        assertEquals(1, onAllNodesWithText(failure).fetchSemanticsNodes().size)
    }
}

private fun testTracks() = listOf(
    SharedTrackRowUi(id = "a", title = "Track A", subtitle = "Artist"),
    SharedTrackRowUi(id = "b", title = "Track B", subtitle = "Artist"),
)
