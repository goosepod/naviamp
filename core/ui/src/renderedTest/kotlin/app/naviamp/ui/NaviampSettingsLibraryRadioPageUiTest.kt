package app.naviamp.ui

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.text.AnnotatedString
import app.naviamp.domain.settings.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class NaviampSettingsLibraryRadioPageUiTest {
    @Test fun openingThePageAndItsEditorsWritesNothing() = runLibraryRadioSettingsTest { ui ->
        with(ui) {
            openPage()
            onNodeWithTag("fanart_tv_credit").assertExists()
            open(NaviampSettingIds.LibraryHomeSections)
            pressBack()
            open(NaviampSettingIds.LibraryRadioDjs)
            pressBack()
            assertNothingWritten()
        }
    }

    @Test fun albumRowsWriteTheirOwnFields() = runLibraryRadioSettingsTest { ui ->
        with(ui) {
            openPage()
            choose(NaviampSettingIds.LibraryAlbumPresentation, "Grid")
            assertEquals(AlbumCollectionLayout.Grid, settings.albumCollectionLayout)
            choose(NaviampSettingIds.LibraryAlbumSortOrder, "Title")
            assertEquals(AlbumSortOrder.Title, settings.albumSortOrder)
            val grouped = settings.groupAlbumsByReleaseType
            open(NaviampSettingIds.LibrarySeparateReleaseTypes)
            assertEquals(!grouped, settings.groupAlbumsByReleaseType)
            val information = settings.showAlbumInformation
            open(NaviampSettingIds.LibraryAlbumInformation)
            assertEquals(!information, settings.showAlbumInformation)
            val artist = settings.showArtistInformation
            open(NaviampSettingIds.LibraryArtistInformation)
            assertEquals(!artist, settings.showArtistInformation)
            assertEquals(5, interfaceWrites.size)
        }
    }

    @Test fun artistRowsAreDisabledWhileTheSettingTheyDependOnIsOff() = runLibraryRadioSettingsTest(
        LibraryRadioSettingsHarness(InterfaceSettings(showArtistTopTracks = false, showArtistPlaylists = false)),
    ) { ui ->
        with(ui) {
            openPage()
            slider(NaviampSettingIds.LibraryArtistTopTracksLimit).assertIsNotEnabled()
            row(NaviampSettingIds.LibraryArtistPlaylistLayout).assertIsNotEnabled()
                .assertTextContains("Turn on “Show playlists on artist pages” to use this setting.")
            row(NaviampSettingIds.LibraryArtistAppearanceLayout).assertIsEnabled()
            val immersive = "Set “Artist page style” to “Immersive” to use this setting."
            row(NaviampSettingIds.LibraryArtistLogos).assertIsNotEnabled().assertTextContains(immersive)
            keyField().assertIsNotEnabled()
            // Both the logos and the key say how to enable them.
            onAllNodesWithText(immersive, useUnmergedTree = true).assertCountEquals(2)

            choose(NaviampSettingIds.LibraryArtistPageStyle, "Immersive")
            assertEquals(ArtistPageStyle.Immersive, settings.artistPage.style)
            row(NaviampSettingIds.LibraryArtistLogos).assertIsEnabled()
            open(NaviampSettingIds.LibraryArtistLogos)
            assertFalse(settings.artistPage.showArtistLogos)
            keyField().assertIsEnabled()

            open(NaviampSettingIds.LibraryArtistTopTracks)
            slider(NaviampSettingIds.LibraryArtistTopTracksLimit).assertIsEnabled()
            open(NaviampSettingIds.LibraryArtistPlaylists)
            row(NaviampSettingIds.LibraryArtistPlaylistLayout).assertIsEnabled()
        }
    }

    @Test fun theFanartKeyIsWrittenAsTypedAndNeverShown() = runLibraryRadioSettingsTest(
        LibraryRadioSettingsHarness(InterfaceSettings(artistPage = ArtistPageDisplaySettings(ArtistPageStyle.Immersive))),
    ) { ui ->
        with(ui) {
            openPage()
            keyField().performScrollTo().performTextInput("abc")
            waitForIdle()
            assertEquals("abc", settings.artistPage.fanartTvPersonalKey)
            // Masked in the field, and no row or label repeats it.
            keyField().assert(SemanticsMatcher.expectValue(SemanticsProperties.EditableText, AnnotatedString("•••")))
            onNode(
                SemanticsMatcher("shows the key") { node ->
                    val shown = node.config.getOrElseNullable(SemanticsProperties.Text) { null }.orEmpty().map { it.text } +
                        node.config.getOrElseNullable(SemanticsProperties.StateDescription) { null }.orEmpty()
                    shown.any { "abc" in it }
                },
                useUnmergedTree = true,
            ).assertDoesNotExist()
            // A space that is not stored stays in the field, and Back drops it before it leaves the page.
            keyField().performTextInput(" ")
            waitForIdle()
            assertEquals("abc", settings.artistPage.fanartTvPersonalKey)
            assertEquals(4, keyLength())
            pressBack()
            assertEquals(3, keyLength())
            row(NaviampSettingIds.LibraryFanartTvKey).assertExists()
            pressBack()
            row(NaviampSettingIds.LibraryFanartTvKey).assertDoesNotExist()
        }
    }

    @Test fun theFanartCreditOpensItsWebsite() = runLibraryRadioSettingsTest { ui ->
        with(ui) {
            openPage()
            onNodeWithTag("fanart_tv_credit").performScrollTo().performClick()
            assertEquals(listOf("https://fanart.tv"), openedUris)
        }
    }

    @Test fun sonicSimilarityCannotBeChosenWithoutSupport() = runLibraryRadioSettingsTest { ui ->
        with(ui) {
            sonicSimilarity = false
            openPage()
            open(NaviampSettingIds.RadioMethod)
            option("Sonic Similarity").assertIsNotEnabled()
                .assertTextContains("Sonic Similarity is unavailable on this server", substring = true)
            option("Instant Mix").assertIsEnabled().assertIsSelected()
            assertNothingWritten()
        }
    }

    @Test fun theSimilarityTestRunsFromItsRowAndCannotBeStartedTwice() = runLibraryRadioSettingsTest { ui ->
        var requests = 0
        with(ui) {
            openPage()
            row(NaviampSettingIds.RadioSimilarityTest).assertIsNotEnabled()
            onTestSimilarity = { requests++; similarityTest = NaviampSimilarityTestUi(SimilarityTestState.Running) }
            waitForIdle()
            open(NaviampSettingIds.RadioSimilarityTest)
            assertEquals(1, requests)
            onNode(isDialog()).assertExists()
            onNodeWithText("Close").performClick()
            row(NaviampSettingIds.RadioSimilarityTest).assertIsNotEnabled()
            similarityTest = NaviampSimilarityTestUi()
            waitForIdle()
            row(NaviampSettingIds.RadioSimilarityTest).assertIsEnabled()
        }
    }

    @Test fun homeSectionsAreTheirOwnPageWithAccessibleMoves() = runLibraryRadioSettingsTest { ui ->
        with(ui) {
            openPage()
            open(NaviampSettingIds.LibraryHomeSections)
            row(NaviampSettingIds.LibraryRadioDjs).assertDoesNotExist()
            val first = settings.orderedHomeScreenSectionOptions()
            val moves = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions))[1]
                .fetchSemanticsNode().config[SemanticsActions.CustomActions]
            runOnIdle { moves.first { it.label == "Move up" }.action() }
            waitForIdle()
            assertEquals(first[1].id, settings.orderedHomeScreenSectionOptions().first().id)

            // A section's own page stands alone, with one title and one Back.
            onNodeWithText("Recent Albums").performScrollTo().performClick()
            waitForIdle()
            onAllNodesWithContentDescription("Back").assertCountEquals(1)
            onNodeWithText("Visible").assertExists()
            pressBack()
            onNodeWithContentDescription("Drag Recent Albums to reorder", useUnmergedTree = true).assertExists()
            pressBack()
            row(NaviampSettingIds.LibraryRadioDjs).assertExists()
        }
    }

    @Test fun draggingAHomeSectionScrollsAtTheEdgesInOnePane() = verifyEdgeScroll(width = 390)

    @Test fun draggingAHomeSectionScrollsAtTheEdgesBesideTheSidebar() = verifyEdgeScroll(width = 850)

    private fun verifyEdgeScroll(width: Int) = runLibraryRadioSettingsTest { ui ->
        with(ui) {
            this@runLibraryRadioSettingsTest.width = width
            height = 500
            openPage()
            open(NaviampSettingIds.LibraryHomeSections)
            val scroller = onNode(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) and
                    hasAnyAncestor(hasTestTag(NaviampSettingsDetailTag)),
            )
            fun range() = scroller.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange]
            val viewport = scroller.fetchSemanticsNode().boundsInRoot
            val handle = onNodeWithContentDescription("Drag Recent Playlists to reorder", useUnmergedTree = true)
            handle.performScrollTo()
            waitForIdle()
            assertTrue(range().value() > 0f)
            val start = handle.fetchSemanticsNode().boundsInRoot
            mainClock.autoAdvance = false
            handle.performTouchInput {
                down(center)
                moveTo(Offset(center.x, viewport.top + 3f - start.top), 100)
            }
            mainClock.advanceTimeBy(3_000)
            waitForIdle()
            assertEquals(0f, range().value())
            handle.performTouchInput { up() }
            mainClock.advanceTimeBy(32)
            waitForIdle()
            assertEquals(HomeSectionIds.RecentPlaylists, settings.resolvedHomeSectionOrder().first())

            val top = handle.fetchSemanticsNode().boundsInRoot
            handle.performTouchInput {
                down(center)
                moveTo(Offset(center.x, viewport.bottom - 3f - top.top), 100)
            }
            mainClock.advanceTimeBy(4_000)
            waitForIdle()
            assertEquals(range().maxValue(), range().value())
            handle.performTouchInput { up() }
            mainClock.advanceTimeBy(32)
            waitForIdle()
            assertEquals(HomeSectionIds.RecentPlaylists, settings.resolvedHomeSectionOrder().last())
            // Nothing keeps scrolling once the row is dropped.
            val stoppedAt = range().value()
            mainClock.advanceTimeBy(500)
            waitForIdle()
            assertEquals(stoppedAt, range().value())
        }
    }

    @Test fun theDjEditorStandsAloneWithoutThePageHeader() = runLibraryRadioSettingsTest { ui ->
        with(ui) {
            openPage()
            height = 400
            open(NaviampSettingIds.LibraryRadioDjs)
            onNode(isHeading() and hasText("Radio DJs")).assertExists()
            onNodeWithText("New DJ").performClick()
            waitForIdle()
            onNode(isHeading() and hasText("Radio DJs")).assertDoesNotExist()
            onAllNodesWithContentDescription("Back").assertCountEquals(1)
            onNodeWithContentDescription("Back").assertIsDisplayed()
            pressBack()
            onNode(isHeading() and hasText("Radio DJs")).assertExists()
            pressBack()
            row(NaviampSettingIds.LibraryRadioDjs).assertExists()
            assertNothingWritten()
        }
    }

    private fun ComposeUiTest.keyField() =
        onNode(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.EditableText) and
                hasAnyAncestor(hasTestTag(NaviampSettingIds.LibraryFanartTvKey.value)),
        )

    /** The field masks its text, so only the length can be read back. */
    private fun ComposeUiTest.keyLength() =
        keyField().fetchSemanticsNode().config[SemanticsProperties.EditableText].text.length

    private fun LibraryRadioSettingsHarness.assertNothingWritten() {
        assertEquals(emptyList(), interfaceWrites)
        assertEquals(emptyList(), playbackWrites)
    }
}
