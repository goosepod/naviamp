package app.naviamp.presentation

import app.naviamp.ui.NaviampExternalPlaybackAction
import app.naviamp.ui.SharedMediaItemKind
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Native vehicle adapters receive these identifiers as text and choose a template icon or button
 * class from them. Renaming one here silently drops the tab icon, button or placeholder there, so a
 * rename must update `NaviampCarPlaySceneDelegate.swift` in the same change as this test.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class NaviampVehicleHostVocabularyTest {
    @Test fun destinationsKeepTheirPublishedNamesAndPriorityOrder() {
        assertEquals(listOf("Home", "Playlists", "Radio", "Library", "Downloads"),
            NaviampVehicleBrowseDestination.entries.map { it.name })
    }

    @Test fun playbackActionsKeepTheNamesNativeButtonsAreChosenFrom() {
        assertEquals(setOf("StartRadio", "Favorite", "Unfavorite", "ShuffleOn", "ShuffleOff",
            "RepeatOff", "RepeatQueue", "RepeatTrack"),
            NaviampExternalPlaybackAction.entries.map { it.name }.toSet())
    }

    @Test fun everyMediaKindMapsToAPlaceholderTheHostCanDraw() = runTest {
        val owner = NaviampVehicleArtworkController(backgroundScope, null)
        owner.begin(listOf("source"))
        val placeholders = SharedMediaItemKind.entries.associateWith {
            owner.describe(NaviampVehicleArtworkReference(it, url = "private")).placeholder
        }
        owner.end()
        assertEquals(mapOf(
            SharedMediaItemKind.Unknown to "Track", SharedMediaItemKind.Album to "Album",
            SharedMediaItemKind.Artist to "Artist", SharedMediaItemKind.Playlist to "Playlist",
            SharedMediaItemKind.RadioStation to "Radio", SharedMediaItemKind.MixBuilder to "Track",
            SharedMediaItemKind.Track to "Track", SharedMediaItemKind.ArtistBackdrop to "Track",
        ), placeholders)
        owner.close()
    }
}
