package app.naviamp.ui

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.runComposeUiTest
import app.naviamp.domain.cache.ArtistAlbumScope
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class NaviampCollectionDownloadDialogsTest {
    @Test
    fun artistPreviewShowsEstimateAndRequiresConfirmation() = runComposeUiTest {
        var confirmations = 0
        var dismissals = 0
        var selectedScope: ArtistAlbumScope? = null
        setContent {
            NaviampCollectionDownloadDialogs(
                downloads = NaviampDownloadsScreenUi(collectionPreview = NaviampCollectionDownloadPreviewUi(
                    title = "Artist", kind = NaviampCollectionDownloadKind.Artist,
                    artistAlbumScope = ArtistAlbumScope.FavoriteAlbums,
                    albumCount = 2, trackCount = 12, alreadyDownloadedCount = 3,
                    estimatedNewBytes = 100_000_000, remainingBudgetBytes = 200_000_000,
                )),
                actions = actions(onConfirm = { confirmations++ }, onDismiss = { dismissals++ },
                    onArtistScope = { selectedScope = it }),
                colors = NaviampColors.Dark,
            )
        }
        onNodeWithText("Keep Artist downloaded?").assertIsDisplayed()
        onNodeWithText("2 albums · 12 tracks · 3 already saved").assertIsDisplayed()
        onNodeWithText("Selected").assertIsDisplayed()
        onNodeWithText("All albums by this artist").performClick()
        assertEquals(ArtistAlbumScope.FullCatalog, selectedScope)
        assertEquals(0, confirmations)
        onNodeWithText("Keep downloaded").performClick()
        assertEquals(1, confirmations)
        onNodeWithText("Cancel").performClick()
        assertEquals(1, dismissals)
    }

    @Test
    fun storageLimitBlocksConfirmationAndRemovalOffersBothFileChoices() = runComposeUiTest {
        var removalChoice: Boolean? = null
        setContent {
            NaviampCollectionDownloadDialogs(
                downloads = NaviampDownloadsScreenUi(collectionPreview = NaviampCollectionDownloadPreviewUi(
                    title = "Album", kind = NaviampCollectionDownloadKind.Album,
                    error = NaviampCollectionDownloadPreviewError.StorageLimit,
                )),
                actions = actions(onStop = { removalChoice = it }),
                colors = NaviampColors.Dark,
            )
        }
        onNodeWithText("This collection exceeds your download storage budget.").assertIsDisplayed()
        onNodeWithText("Keep downloaded").assertDoesNotExist()
        onNodeWithText("Free up space").assertIsDisplayed()
        onNodeWithText("Change limit").assertIsDisplayed()

        setContent {
            NaviampCollectionDownloadDialogs(
                downloads = NaviampDownloadsScreenUi(collectionRemoval = NaviampCollectionDownloadRemovalUi(
                    "Album", NaviampCollectionDownloadKind.Album,
                )),
                actions = actions(onStop = { removalChoice = it }),
                colors = NaviampColors.Dark,
            )
        }
        onNodeWithText("Stop keeping Album downloaded?").assertIsDisplayed()
        onNodeWithText("Keep files").performClick()
        assertEquals(false, removalChoice)
        onNodeWithText("Remove unneeded files").performClick()
        assertEquals(true, removalChoice)
    }

    @Test
    fun budgetPromptOffersWhatFitsSpaceAndLimitChoices() = runComposeUiTest {
        var whatFits = 0
        var freeSpace = 0
        var changeLimit = 0
        var dismissals = 0
        setContent {
            NaviampCollectionDownloadDialogs(
                downloads = NaviampDownloadsScreenUi(budgetPrompt = NaviampDownloadBudgetPromptUi(
                    subject = NaviampDownloadsCollection.Named("Folk Music"),
                    newTrackCount = 51, estimatedBytes = 3L * 1024 * 1024 * 1024, assumedTrackCount = 2,
                    remainingBudgetBytes = 7L * 1024 * 1024, fittingTrackCount = 3, allowPartial = true,
                )),
                actions = actions().copy(
                    onDownloadWhatFits = { whatFits++ },
                    onFreeDownloadSpace = { freeSpace++ },
                    onChangeDownloadLimit = { changeLimit++ },
                    onDismissBudget = { dismissals++ },
                ),
                colors = NaviampColors.Dark,
            )
        }
        onNodeWithText("Not enough download space for Folk Music").assertIsDisplayed()
        onNodeWithText("Estimated new storage: 3.0 GB").assertIsDisplayed()
        onNodeWithText("Tracks with an assumed size: 2").assertIsDisplayed()
        onNodeWithText("Download budget remaining: 7 MB").assertIsDisplayed()
        onNodeWithText("New tracks that fit, in order: 3 of 51").assertIsDisplayed()
        onNodeWithText("Download what fits").performClick()
        onNodeWithText("Free up space").performClick()
        onNodeWithText("Change limit").performClick()
        onNodeWithText("Cancel").performClick()
        assertEquals(listOf(1, 1, 1, 1), listOf(whatFits, freeSpace, changeLimit, dismissals))
    }

    @Test
    fun budgetPromptWithoutAPartialChoiceOnlyOffersToMakeRoom() = runComposeUiTest {
        setContent {
            NaviampCollectionDownloadDialogs(
                downloads = NaviampDownloadsScreenUi(budgetPrompt = NaviampDownloadBudgetPromptUi(
                    subject = NaviampDownloadsCollection.Favorites,
                    newTrackCount = 4, estimatedBytes = 40L * 1024 * 1024, assumedTrackCount = 0,
                    remainingBudgetBytes = 0, fittingTrackCount = 0, allowPartial = false,
                )),
                actions = actions(),
                colors = NaviampColors.Dark,
            )
        }
        onNodeWithText("Not enough download space for Favorites").assertIsDisplayed()
        onNodeWithText("Free up space or raise the download storage limit to download this.").assertIsDisplayed()
        onNodeWithText("Download what fits").assertDoesNotExist()
        onNodeWithText("Tracks with an assumed size: 0").assertDoesNotExist()
        onNodeWithText("Change limit").assertIsDisplayed()
    }

    private fun actions(
        onConfirm: () -> Unit = {},
        onStop: (Boolean) -> Unit = {},
        onDismiss: () -> Unit = {},
        onArtistScope: (ArtistAlbumScope) -> Unit = {},
    ) = NaviampDownloadsActions(
        onTrackAction = {}, onCancelJob = {}, onRetryJob = {}, onRefresh = {},
        onToggleKeepFavoritesDownloaded = {}, onDeleteAll = {},
        onConfirmCollection = onConfirm, onStopCollection = onStop, onDismissCollection = onDismiss,
        onArtistScopeChanged = onArtistScope,
    )
}
