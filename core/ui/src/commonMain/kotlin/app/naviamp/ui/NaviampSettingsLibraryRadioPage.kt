package app.naviamp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.domain.radio.RadioBuildDiagnostics
import app.naviamp.domain.radio.RadioMinimumTrackOptions
import app.naviamp.domain.radio.RadioSimilarityMethod
import app.naviamp.domain.radio.normalizedRadioMinimumTracks
import app.naviamp.domain.radio.radioSimilarityMethod
import app.naviamp.domain.radio.withRadioSimilarityMethod
import app.naviamp.domain.settings.AlbumCollectionLayout
import app.naviamp.domain.settings.AlbumSortOrder
import app.naviamp.domain.settings.ArtistPageDisplaySettings
import app.naviamp.domain.settings.ArtistPageStyle
import app.naviamp.domain.settings.ArtistTopTracksLimits
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.ui.generated.resources.*
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun NaviampSettingsLibraryRadioPage(
    context: NaviampSettingsContext,
    similarityTest: NaviampSimilarityTestUi,
    radioDiagnostics: RadioBuildDiagnostics?,
    onTestSimilarity: (() -> Unit)?,
    onInterfaceSettingsChanged: (InterfaceSettings) -> Unit,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
    onOpenNested: (NaviampSettingId) -> Unit,
    registerPendingCancel: ((() -> Unit)?) -> Unit,
) {
    val settings = context.interfaceSettings
    val playback = context.playback
    val artistPage = settings.artistPage
    val supportsSonic = context.capabilities.sonicSimilarity
    fun write(change: InterfaceSettings.() -> InterfaceSettings) =
        onInterfaceSettingsChanged(settings.change().normalized())
    fun writeArtistPage(change: ArtistPageDisplaySettings.() -> ArtistPageDisplaySettings) =
        write { copy(artistPage = artistPage.change()) }
    var similarityTestShown by remember { mutableStateOf(false) }

    Column(verticalArrangement = Arrangement.spacedBy(20.dp)) {
        NaviampSettingsSectionCards(NaviampSettingsCategory.LibraryRadio, context) { setting ->
            val id = setting.id
            val title = stringResource(setting.title)
            val summary = setting.summaryText(context)
            val enabled = setting.enabled(context)

            @Composable
            fun toggle(checked: Boolean, onCheckedChange: (Boolean) -> Unit) =
                NaviampSettingToggleRow(id, title, summary, checked, enabled, onCheckedChange)

            @Composable
            fun layoutChoice(selected: AlbumCollectionLayout, onSelected: (AlbumCollectionLayout) -> Unit) =
                NaviampSettingChoiceRow(
                    id, title, summary,
                    options = AlbumCollectionLayout.entries,
                    selected = selected,
                    label = { it.settingLabel().resolve() },
                    enabled = enabled,
                    onSelected = onSelected,
                )

            @Composable
            fun trackCountSlider(value: Int, onValueChange: (Int) -> Unit) =
                NaviampSettingSliderRow(
                    id, title, summary,
                    value = normalizedRadioMinimumTracks(value),
                    steps = RadioMinimumTrackOptions,
                    valueLabel = { stringResource(Res.string.settings_tracks_count, it) },
                    enabled = enabled,
                    onValueChange = onValueChange,
                )

            @Composable
            fun destination(onClick: () -> Unit) = NaviampSettingActionRow(
                id, title, summary, setting.value(context)?.resolve(), enabled = enabled, onClick = onClick,
            )

            when (id) {
                NaviampSettingIds.LibraryHomeSections -> destination { onOpenNested(id) }

                NaviampSettingIds.LibraryAlbumPresentation ->
                    layoutChoice(settings.albumCollectionLayout) { write { copy(albumCollectionLayout = it) } }
                NaviampSettingIds.LibraryAlbumSortOrder -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = AlbumSortOrder.entries,
                    selected = settings.albumSortOrder,
                    label = { it.settingLabel().resolve() },
                ) { write { copy(albumSortOrder = it) } }
                NaviampSettingIds.LibrarySeparateReleaseTypes ->
                    toggle(settings.groupAlbumsByReleaseType) { write { copy(groupAlbumsByReleaseType = it) } }
                NaviampSettingIds.LibraryAlbumInformation ->
                    toggle(settings.showAlbumInformation) { write { copy(showAlbumInformation = it) } }

                NaviampSettingIds.LibraryArtistInformation ->
                    toggle(settings.showArtistInformation) { write { copy(showArtistInformation = it) } }
                NaviampSettingIds.LibraryArtistTopTracks ->
                    toggle(settings.showArtistTopTracks) { write { copy(showArtistTopTracks = it) } }
                NaviampSettingIds.LibraryArtistTopTracksLimit -> NaviampSettingSliderRow(
                    id, title, summary,
                    value = settings.normalized().artistTopTracksLimit,
                    steps = ArtistTopTracksLimits,
                    valueLabel = { stringResource(Res.string.settings_artist_top_tracks_count, it) },
                    enabled = enabled,
                ) { write { copy(artistTopTracksLimit = it) } }
                NaviampSettingIds.LibraryArtistPlaylists ->
                    toggle(settings.showArtistPlaylists) { write { copy(showArtistPlaylists = it) } }
                NaviampSettingIds.LibraryArtistPlaylistLayout ->
                    layoutChoice(settings.artistPlaylistLayout) { write { copy(artistPlaylistLayout = it) } }
                NaviampSettingIds.LibraryArtistAppearanceLayout ->
                    layoutChoice(settings.artistAppearanceAlbumLayout) { write { copy(artistAppearanceAlbumLayout = it) } }
                NaviampSettingIds.LibraryArtistPageStyle -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = ArtistPageStyle.entries,
                    selected = artistPage.style,
                    label = { it.settingLabel().resolve() },
                ) { writeArtistPage { copy(style = it) } }
                NaviampSettingIds.LibraryArtistLogos ->
                    toggle(artistPage.showArtistLogos) { writeArtistPage { copy(showArtistLogos = it) } }
                NaviampSettingIds.LibraryFanartTvKey ->
                    FanartTvKeyField(id, title, summary, artistPage.fanartTvPersonalKey, enabled, registerPendingCancel) {
                        writeArtistPage { copy(fanartTvPersonalKey = it) }
                    }

                NaviampSettingIds.RadioMethod -> NaviampSettingChoiceRow(
                    id, title, summary,
                    options = RadioSimilarityMethod.entries,
                    // A server without support uses Instant Mix and keeps the stored preference.
                    selected = playback.radioSimilarityMethod(supportsSonic),
                    label = { it.settingLabel().resolve() },
                    optionEnabled = { supportsSonic || it != RadioSimilarityMethod.SonicSimilarity },
                    description = { radioMethodDescription(it, supportsSonic) },
                ) { onPlaybackSettingsChanged(playback.withRadioSimilarityMethod(it)) }
                NaviampSettingIds.RadioMinimumTracks -> trackCountSlider(playback.radioMinimumTracks) {
                    onPlaybackSettingsChanged(playback.copy(radioMinimumTracks = it))
                }
                NaviampSettingIds.RadioAutoplay -> toggle(playback.sonicAutoplayEnabled) {
                    onPlaybackSettingsChanged(playback.copy(sonicAutoplayEnabled = it))
                }
                NaviampSettingIds.RadioAutoplayMinimumTracks -> trackCountSlider(playback.sonicAutoplayMinimumTracks) {
                    onPlaybackSettingsChanged(playback.copy(sonicAutoplayMinimumTracks = it))
                }
                NaviampSettingIds.RadioSimilarityTest -> NaviampSettingActionRow(
                    id, title, summary,
                    value = stringResource(Res.string.tv_loading)
                        .takeIf { similarityTest.state == SimilarityTestState.Running },
                    enabled = enabled,
                ) {
                    similarityTestShown = true
                    onTestSimilarity?.invoke()
                }
                NaviampSettingIds.LibraryRadioDjs -> destination { onOpenNested(id) }
            }
        }
    }

    if (similarityTestShown) {
        NaviampSimilarityTestDialog(colors = LocalNaviampSettingsColors.current, test = similarityTest, radio = radioDiagnostics) {
            similarityTestShown = false
        }
    }
}

@Composable
private fun radioMethodDescription(method: RadioSimilarityMethod, supportsSonic: Boolean): String {
    val sonic = method == RadioSimilarityMethod.SonicSimilarity
    return listOfNotNull(
        stringResource(
            if (sonic) Res.string.settings_related_sonic_similarity_subtitle else Res.string.radio_instant_mix_description,
        ),
        stringResource(Res.string.settings_related_requires_support).takeIf { sonic && !supportsSonic },
    ).joinToString("\n")
}

/**
 * The personal key, masked and never shown elsewhere. Every change is written; what storing drops, such as a
 * trailing space, stays in the field until Back discards it.
 */
@Composable
private fun FanartTvKeyField(
    id: NaviampSettingId,
    title: String,
    summary: String?,
    stored: String,
    enabled: Boolean,
    registerPendingCancel: ((() -> Unit)?) -> Unit,
    onKeyChanged: (String) -> Unit,
) {
    val colors = LocalNaviampSettingsColors.current
    var draft by remember(stored) { mutableStateOf(stored) }
    val unfinished = enabled && draft != stored
    DisposableEffect(unfinished, stored) {
        if (unfinished) registerPendingCancel { draft = stored }
        onDispose { if (unfinished) registerPendingCancel(null) }
    }
    Column(
        Modifier.fillMaxWidth().naviampSettingAnchor(id)
            .padding(horizontal = SettingsRowHorizontalPadding, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        NaviampTextField(
            value = draft,
            onValueChange = {
                draft = it
                onKeyChanged(it)
            },
            label = title,
            colors = colors,
            enabled = enabled,
            isPassword = true,
        )
        summary?.let { Text(it, color = colors.secondaryText, fontSize = 12.sp, lineHeight = 17.sp) }
        // fanart.tv asks for its credit beside the key as well as under About.
        FanartTvCredit(colors)
    }
}

/** The Radio DJs and their editor, on a page below Library & radio. */
@Composable
internal fun NaviampSettingsRadioDjsPage(
    playbackSettings: PlaybackSettings,
    onPlaybackSettingsChanged: (PlaybackSettings) -> Unit,
) {
    var editorOpen by remember { mutableStateOf(false) }
    NaviampSettingsStandaloneSubpage(editorOpen)
    RadioDjSettingsSection(
        colors = LocalNaviampSettingsColors.current,
        playbackSettings = playbackSettings,
        onPlaybackSettingsChanged = onPlaybackSettingsChanged,
        onEditorOpenChanged = { editorOpen = it },
    )
}

/** While [open], a sub-page with a title and Back of its own takes the whole page, from its top. */
@Composable
internal fun NaviampSettingsStandaloneSubpage(open: Boolean) {
    val frame = LocalNaviampSettingsPageFrame.current
    DisposableEffect(frame, open) {
        frame?.headerHidden = open
        onDispose { frame?.headerHidden = false }
    }
    ScrollToTopWhileOpen(open)
}
