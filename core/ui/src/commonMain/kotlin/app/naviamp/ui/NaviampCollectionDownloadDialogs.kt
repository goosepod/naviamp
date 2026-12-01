package app.naviamp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp
import app.naviamp.domain.cache.ArtistAlbumScope
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.common_cancel
import app.naviamp.ui.generated.resources.download_keep_collection
import app.naviamp.ui.generated.resources.download_budget_assumed
import app.naviamp.ui.generated.resources.download_budget_change_limit
import app.naviamp.ui.generated.resources.download_budget_fitting
import app.naviamp.ui.generated.resources.download_budget_free_space
import app.naviamp.ui.generated.resources.download_budget_keep_explanation
import app.naviamp.ui.generated.resources.download_budget_partial_explanation
import app.naviamp.ui.generated.resources.download_budget_save_what_fits
import app.naviamp.ui.generated.resources.download_budget_title
import app.naviamp.ui.generated.resources.download_preview_budget
import app.naviamp.ui.generated.resources.download_preview_empty
import app.naviamp.ui.generated.resources.download_preview_estimate
import app.naviamp.ui.generated.resources.download_preview_storage_limit
import app.naviamp.ui.generated.resources.download_preview_summary
import app.naviamp.ui.generated.resources.download_preview_title
import app.naviamp.ui.generated.resources.download_preview_too_large
import app.naviamp.ui.generated.resources.download_preview_unsupported
import app.naviamp.ui.generated.resources.download_stop_keep_files
import app.naviamp.ui.generated.resources.download_stop_remove_files
import app.naviamp.ui.generated.resources.download_stop_summary
import app.naviamp.ui.generated.resources.download_stop_title
import app.naviamp.ui.generated.resources.download_scope_favorite_albums
import app.naviamp.ui.generated.resources.download_scope_all_albums
import org.jetbrains.compose.resources.stringResource

/** Collection decisions belong to the active shared shell, regardless of the selected route. */
@Composable
internal fun NaviampCollectionDownloadDialogs(
    downloads: NaviampDownloadsScreenUi,
    actions: NaviampDownloadsActions,
    colors: NaviampColors,
) {
    downloads.collectionPreview?.let { preview ->
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = actions.onDismissCollection,
            containerColor = colors.controlSurface,
            title = { Text(stringResource(Res.string.download_preview_title, preview.title), color = colors.primaryText) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (preview.kind == NaviampCollectionDownloadKind.Artist) {
                        listOf(
                            ArtistAlbumScope.FavoriteAlbums to Res.string.download_scope_favorite_albums,
                            ArtistAlbumScope.FullCatalog to Res.string.download_scope_all_albums,
                        ).forEach { (scope, label) ->
                            SelectableSettingsRow(
                                colors = colors,
                                title = stringResource(label),
                                selected = preview.artistAlbumScope == scope,
                                onClick = { actions.onArtistScopeChanged(scope) },
                            )
                        }
                    }
                    val error = when (preview.error) {
                        NaviampCollectionDownloadPreviewError.TooLarge -> Res.string.download_preview_too_large
                        NaviampCollectionDownloadPreviewError.Unsupported -> Res.string.download_preview_unsupported
                        NaviampCollectionDownloadPreviewError.Empty -> Res.string.download_preview_empty
                        NaviampCollectionDownloadPreviewError.StorageLimit -> Res.string.download_preview_storage_limit
                        null -> null
                    }
                    if (error != null) Text(stringResource(error), color = colors.secondaryText)
                    if (error == null || preview.error == NaviampCollectionDownloadPreviewError.StorageLimit) {
                        Text(stringResource(Res.string.download_preview_summary,
                            preview.albumCount, preview.trackCount, preview.alreadyDownloadedCount),
                            color = colors.secondaryText)
                        DownloadBudgetLines(
                            estimatedBytes = preview.estimatedNewBytes,
                            assumedTrackCount = preview.assumedTrackCount,
                            remainingBudgetBytes = preview.remainingBudgetBytes,
                            colors = colors,
                        )
                    }
                    if (preview.error == NaviampCollectionDownloadPreviewError.StorageLimit) {
                        Text(stringResource(Res.string.download_budget_keep_explanation), color = colors.secondaryText)
                    }
                }
            },
            confirmButton = {
                if (preview.error == null) {
                    TextButton(onClick = actions.onConfirmCollection) {
                        Text(stringResource(Res.string.download_keep_collection))
                    }
                }
            },
            dismissButton = {
                if (preview.error == NaviampCollectionDownloadPreviewError.StorageLimit) {
                    DownloadSpaceButtons(actions)
                }
                TextButton(onClick = actions.onDismissCollection) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
        )
    }
    downloads.budgetPrompt?.let { prompt ->
        NaviampPopupPresence()
        val offersPartial = prompt.allowPartial && prompt.fittingTrackCount > 0
        NaviampAlertDialog(
            onDismissRequest = actions.onDismissBudget,
            containerColor = colors.controlSurface,
            title = {
                Text(stringResource(Res.string.download_budget_title, prompt.subject.label.resolve()), color = colors.primaryText)
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    DownloadBudgetLines(
                        estimatedBytes = prompt.estimatedBytes,
                        assumedTrackCount = prompt.assumedTrackCount,
                        remainingBudgetBytes = prompt.remainingBudgetBytes,
                        colors = colors,
                    )
                    if (prompt.allowPartial) {
                        Text(stringResource(Res.string.download_budget_fitting, prompt.fittingTrackCount, prompt.newTrackCount),
                            color = colors.secondaryText)
                    }
                    Text(
                        stringResource(
                            if (offersPartial) Res.string.download_budget_partial_explanation
                            else Res.string.download_budget_keep_explanation,
                        ),
                        color = colors.secondaryText,
                    )
                }
            },
            confirmButton = {
                if (offersPartial) {
                    TextButton(onClick = actions.onDownloadWhatFits) {
                        Text(stringResource(Res.string.download_budget_save_what_fits))
                    }
                }
            },
            dismissButton = {
                DownloadSpaceButtons(actions)
                TextButton(onClick = actions.onDismissBudget) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
        )
    }
    downloads.collectionRemoval?.let { removal ->
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = actions.onDismissCollection,
            containerColor = colors.controlSurface,
            title = { Text(stringResource(Res.string.download_stop_title, removal.title), color = colors.primaryText) },
            text = { Text(stringResource(Res.string.download_stop_summary), color = colors.secondaryText) },
            confirmButton = {
                TextButton(onClick = { actions.onStopCollection(false) }) {
                    Text(stringResource(Res.string.download_stop_keep_files))
                }
            },
            dismissButton = {
                TextButton(onClick = { actions.onStopCollection(true) }) {
                    Text(stringResource(Res.string.download_stop_remove_files))
                }
                TextButton(onClick = actions.onDismissCollection) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
        )
    }
}

/** The estimate, how many sizes were assumed, and the space left, for every download budget decision. */
@Composable
private fun DownloadBudgetLines(
    estimatedBytes: Long,
    assumedTrackCount: Int,
    remainingBudgetBytes: Long,
    colors: NaviampColors,
) {
    Text(stringResource(Res.string.download_preview_estimate, estimatedBytes.storageBytesLabel()), color = colors.secondaryText)
    if (assumedTrackCount > 0) {
        Text(stringResource(Res.string.download_budget_assumed, assumedTrackCount), color = colors.secondaryText)
    }
    Text(stringResource(Res.string.download_preview_budget, remainingBudgetBytes.storageBytesLabel()), color = colors.secondaryText)
}

/** Ways to make room: remove saved music in Downloads, or raise the storage limit in Settings. */
@Composable
private fun DownloadSpaceButtons(actions: NaviampDownloadsActions) {
    TextButton(onClick = actions.onFreeDownloadSpace) {
        Text(stringResource(Res.string.download_budget_free_space))
    }
    TextButton(onClick = actions.onChangeDownloadLimit) {
        Text(stringResource(Res.string.download_budget_change_limit))
    }
}
