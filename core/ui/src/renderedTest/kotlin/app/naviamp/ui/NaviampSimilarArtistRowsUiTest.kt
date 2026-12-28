package app.naviamp.ui

import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.*
import androidx.compose.ui.unit.dp
import app.naviamp.domain.settings.*
import kotlin.test.*

@OptIn(ExperimentalTestApi::class)
class NaviampSimilarArtistRowsUiTest {
    private val outside = SharedSimilarArtistUi("test:name:doves", "Doves", externalUrl = "https://example.test/doves")

    @Test fun withoutAurralTheRowIsSelectedAndItsButtonOpensTheWebPage() = verifyRow(null)
    @Test fun withAurralTheRowIsSelectedAndItsButtonOpensTheWebPage() = verifyRow("source")

    private fun verifyRow(aurralSourceId: String?) = runComposeUiTest {
        val commands = mutableListOf<NaviampArtistDetailCommand>()
        setContent {
            Box(Modifier.width(480.dp).height(640.dp)) {
                NaviampArtistDetailContent(NaviampColors(), NaviampArtistDetailScreenUi(detail = SharedArtistDetailUi(
                    artist = SharedMediaItemUi("artist", "Artist", ""), albums = emptyList(),
                    similarArtists = listOf(outside), similarArtistsExpanded = true, aurralSourceId = aurralSourceId,
                )), albumCollectionLayout = AlbumCollectionLayout.List, albumSortOrder = AlbumSortOrder.Title,
                    groupAlbumsByReleaseType = true,
                    actions = NaviampArtistDetailActions({}, { commands += it.command }, {}, {}))
            }
        }
        onNodeWithText("Doves").performScrollTo().performClick()
        onNodeWithContentDescription("View in browser").performScrollTo().performClick()
        runOnIdle {
            assertEquals(listOf(NaviampArtistDetailCommand.SelectSimilar(outside),
                NaviampArtistDetailCommand.OpenSimilarExternal(outside.externalUrl!!)), commands)
        }
        onAllNodesWithText("View in browser").assertCountEquals(if (aurralSourceId == null) 1 else 0)
    }
}
