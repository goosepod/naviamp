package app.naviamp.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.focus.FocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import app.naviamp.domain.smartplaylist.hasUnsavedChanges
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.LinearProgressIndicator
import app.naviamp.domain.library.LibrarySyncProgress
import app.naviamp.domain.library.LibrarySyncProgressPhase
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import androidx.compose.material3.TextButton
import androidx.compose.runtime.key
import app.naviamp.domain.smartplaylist.moveCondition
import app.naviamp.domain.smartplaylist.moveGroup
import app.naviamp.domain.smartplaylist.moveSort
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.naviamp.domain.smartplaylist.SmartPlaylistReference
import app.naviamp.domain.smartplaylist.smartPlaylistReferenceMatches
import app.naviamp.domain.smartplaylist.referencesPlaylist
import app.naviamp.domain.smartplaylist.selectOperator
import app.naviamp.domain.smartplaylist.SmartPlaylistConditionDraft
import app.naviamp.domain.smartplaylist.SmartPlaylistDefinition
import app.naviamp.domain.smartplaylist.SmartPlaylistEditingResult
import app.naviamp.domain.smartplaylist.inspectSmartPlaylistJson
import app.naviamp.domain.smartplaylist.SmartPlaylistDraft
import app.naviamp.domain.smartplaylist.SmartPlaylistFieldCatalog
import app.naviamp.domain.smartplaylist.SmartPlaylistFieldCategory
import app.naviamp.domain.smartplaylist.smartPlaylistFieldChoices
import androidx.compose.foundation.background
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Icon
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import app.naviamp.domain.smartplaylist.SmartPlaylistFieldOption
import app.naviamp.domain.smartplaylist.SmartPlaylistFields
import app.naviamp.domain.smartplaylist.SmartPlaylistGroupDraft
import app.naviamp.domain.smartplaylist.SmartPlaylistGenreOption
import app.naviamp.domain.smartplaylist.SmartPlaylistGenreSelection
import app.naviamp.domain.smartplaylist.SmartPlaylistLimitMode
import app.naviamp.domain.smartplaylist.SmartPlaylistMatch
import app.naviamp.domain.smartplaylist.SmartPlaylistOperator
import app.naviamp.domain.smartplaylist.SmartPlaylistPreview
import app.naviamp.domain.smartplaylist.SmartPlaylistRefreshDelay
import app.naviamp.domain.smartplaylist.SmartPlaylistSortDraft
import app.naviamp.domain.smartplaylist.SmartPlaylistTemplateId
import app.naviamp.domain.smartplaylist.SmartPlaylistTemplates
import app.naviamp.domain.smartplaylist.SmartPlaylistChoiceLabel
import app.naviamp.domain.smartplaylist.SmartPlaylistOperandInput
import app.naviamp.domain.smartplaylist.SmartPlaylistValueChoice
import app.naviamp.domain.smartplaylist.operandInput
import app.naviamp.domain.smartplaylist.displayLabel
import app.naviamp.domain.smartplaylist.smartPlaylistGenreSuggestions
import app.naviamp.domain.smartplaylist.updated
import app.naviamp.domain.smartplaylist.valueLabel
import app.naviamp.domain.smartplaylist.validate
import app.naviamp.domain.smartplaylist.SmartPlaylistValidationIssue
import app.naviamp.domain.smartplaylist.SmartPlaylistIssueCode
import app.naviamp.domain.settings.ConnectionFormMusicFolder
import app.naviamp.ui.generated.resources.Res
import app.naviamp.ui.generated.resources.*
import androidx.compose.ui.window.PopupProperties
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

private val LocalSmartPlaylistLibraries = androidx.compose.runtime.staticCompositionLocalOf<List<ConnectionFormMusicFolder>> { emptyList() }

/** An empty draft named in the selected language. */
@Composable
internal fun rememberNewSmartPlaylistDraft(): SmartPlaylistDraft {
    val name = stringResource(Res.string.smart_playlist_new_name)
    return remember(name) { SmartPlaylistDraft(name = name) }
}

private val SmartPlaylistTemplateId.titleResource: StringResource
    get() = when (this) {
        SmartPlaylistTemplateId.RecentlyPlayed -> Res.string.smart_playlist_template_recently_played
        SmartPlaylistTemplateId.NeverPlayed -> Res.string.smart_playlist_template_never_played
        SmartPlaylistTemplateId.HighRated -> Res.string.smart_playlist_template_high_rated
        SmartPlaylistTemplateId.FavoriteAlbums -> Res.string.smart_playlist_template_favorite_albums
        SmartPlaylistTemplateId.RecentlyAddedButUnplayed -> Res.string.smart_playlist_template_recently_added_unplayed
        SmartPlaylistTemplateId.LongUnheardFavorites -> Res.string.smart_playlist_template_long_unheard_favorites
    }

private val SmartPlaylistTemplateId.descriptionResource: StringResource
    get() = when (this) {
        SmartPlaylistTemplateId.RecentlyPlayed -> Res.string.smart_playlist_template_recently_played_description
        SmartPlaylistTemplateId.NeverPlayed -> Res.string.smart_playlist_template_never_played_description
        SmartPlaylistTemplateId.HighRated -> Res.string.smart_playlist_template_high_rated_description
        SmartPlaylistTemplateId.FavoriteAlbums -> Res.string.smart_playlist_template_favorite_albums_description
        SmartPlaylistTemplateId.RecentlyAddedButUnplayed -> Res.string.smart_playlist_template_recently_added_unplayed_description
        SmartPlaylistTemplateId.LongUnheardFavorites -> Res.string.smart_playlist_template_long_unheard_favorites_description
    }

@Composable
fun SmartPlaylistBuilderDialog(
    colors: NaviampColors,
    initialDraft: SmartPlaylistDraft = rememberNewSmartPlaylistDraft(),
    title: String = stringResource(Res.string.playlists_smart),
    saveLabel: String = stringResource(Res.string.common_save),
    availableLibraries: List<ConnectionFormMusicFolder> = emptyList(),
    selectedConnectionLibraryIds: List<String> = emptyList(),
    genreCatalog: List<SmartPlaylistGenreOption> = emptyList(),
    currentPlaylistId: String? = null,
    onReferences: suspend () -> List<SmartPlaylistReference> = { emptyList() },
    onPreview: suspend (SmartPlaylistDefinition) -> SmartPlaylistPreview = {
        SmartPlaylistPreview(message = naviampString(Res.string.smart_playlist_preview_unavailable))
    },
    onSyncLibrary: NaviampSmartPlaylistSync? = null,
    onDismissRequest: () -> Unit,
    onSave: suspend (SmartPlaylistDefinition) -> Unit,
    onSaveWithPassword: (suspend (SmartPlaylistDefinition, String) -> Unit)? = null,
    scrollState: androidx.compose.foundation.ScrollState = rememberScrollState(),
    systemInsets: WindowInsets = WindowInsets.safeDrawing,
    keyboardInsets: WindowInsets = WindowInsets.ime,
) {
    val openingDraft = remember(initialDraft) {
        if (initialDraft.selectedLibraryIds == null && selectedConnectionLibraryIds.size > 1) {
            initialDraft.copy(selectedLibraryIds = selectedConnectionLibraryIds)
        } else {
            initialDraft
        }
    }
    var draft by remember(initialDraft) { mutableStateOf(openingDraft) }
    // The draft as opened; applying the connection's default library scope is not a user edit.
    var savedBaseline by remember(initialDraft) { mutableStateOf(openingDraft) }
    LaunchedEffect(selectedConnectionLibraryIds) {
        if (draft.selectedLibraryIds == null && selectedConnectionLibraryIds.size > 1) {
            val scoped = draft.copy(selectedLibraryIds = selectedConnectionLibraryIds)
            if (!draft.hasUnsavedChanges(savedBaseline)) savedBaseline = scoped
            draft = scoped
        }
    }
    var inspection by remember { mutableStateOf<SmartPlaylistEditingResult?>(null) }
    val unsupportedImportMessage = stringResource(Res.string.smart_playlist_unsupported_import)
    // The save message is set synchronously on click, before its coroutine starts.
    val savingTemplate = stringResource(Res.string.smart_playlist_saving_named, SmartPlaylistNamePlaceholder)
    var importJson by remember { mutableStateOf("") }
    var importMessage by remember { mutableStateOf<String?>(null) }
    var importOpen by remember { mutableStateOf(false) }
    var optionsOpen by remember { mutableStateOf(false) }
    var advancedOpen by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var saveMessage by remember { mutableStateOf<String?>(null) }
    var passwordPromptOpen by remember { mutableStateOf(false) }
    var password by remember { mutableStateOf("") }
    var passwordSaving by remember { mutableStateOf(false) }
    var passwordError by remember { mutableStateOf<String?>(null) }
    var pendingPasswordDefinition by remember { mutableStateOf<SmartPlaylistDefinition?>(null) }
    var livePreview by remember { mutableStateOf<SmartPlaylistPreview?>(null) }
    var previewLoading by remember { mutableStateOf(false) }
    var librarySyncing by remember { mutableStateOf(false) }
    var librarySyncProgress by remember { mutableStateOf<LibrarySyncProgress?>(null) }
    var librarySyncJob by remember { mutableStateOf<Job?>(null) }
    var librarySyncStopped by remember { mutableStateOf(false) }
    var librarySyncFailed by remember { mutableStateOf(false) }
    var librarySyncCompleted by remember { mutableStateOf(false) }
    var previewRevision by remember { mutableStateOf(0) }
    val coroutineScope = rememberCoroutineScope()
    var references by remember { mutableStateOf<List<SmartPlaylistReference>>(emptyList()) }
    var referencesLoading by remember { mutableStateOf(true) }
    var referencesFailed by remember { mutableStateOf(false) }
    var referencesRevision by remember { mutableStateOf(0) }
    LaunchedEffect(onReferences, referencesRevision) {
        referencesLoading = true
        referencesFailed = false
        try {
            val loaded = onReferences()
            currentCoroutineContext().ensureActive()
            references = loaded
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            referencesFailed = true
        } finally {
            referencesLoading = false
        }
    }
    val selfReferenceMessage = stringResource(Res.string.smart_playlist_reference_self)
    val definition = remember(draft, currentPlaylistId, selfReferenceMessage) {
        runCatching {
            draft.toDefinition().also {
                require(currentPlaylistId == null || !it.referencesPlaylist(currentPlaylistId)) { selfReferenceMessage }
            }
        }
    }
    val validationIssues = remember(draft) { draft.validate() }
    val validationMessage = stringResource(Res.string.smart_playlist_validation_fix)
    val jsonPreview = definition.getOrNull()?.toNspJson() ?: validationMessage

    LaunchedEffect(draft, librarySyncing, previewRevision) {
        livePreview = null
        previewLoading = false
        if (librarySyncing) return@LaunchedEffect
        val definitionToPreview = definition.getOrNull() ?: return@LaunchedEffect
        delay(SmartPlaylistPreviewDebounceMillis)
        previewLoading = true
        val result = runCatching { onPreview(definitionToPreview) }
            .getOrElse { error ->
                if (error is CancellationException) throw error
                SmartPlaylistPreview(message = error.message ?: naviampString(Res.string.smart_playlist_preview_failed))
            }
        currentCoroutineContext().ensureActive()
        livePreview = result
        previewLoading = false
    }

    var discardPromptOpen by remember { mutableStateOf(false) }
    var dialogFocusManager by remember { mutableStateOf<FocusManager?>(null) }
    val keyboardController = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current
    val closeEditor = {
        librarySyncJob?.cancel()
        onDismissRequest()
    }
    // Every dismiss path: hide a showing keyboard first, then ask before dropping edits.
    val requestClose: () -> Unit = {
        when {
            keyboardInsets.getBottom(density) > 0 -> {
                keyboardController?.hide()
                dialogFocusManager?.clearFocus()
            }
            draft.hasUnsavedChanges(savedBaseline) -> discardPromptOpen = true
            else -> closeEditor()
        }
    }

    NaviampPopupPresence()

    NaviampAlertDialog(
        onDismissRequest = requestClose,
        // Keeps the title below the status bar and the actions above the keyboard on edge-to-edge hosts.
        modifier = Modifier.naviampContentInsets(systemInsets, keyboardInsets).testTag(SmartPlaylistEditorDialogTestTag),
        title = { Text(title) },
        text = {
            val focusManager = LocalFocusManager.current
            SideEffect { dialogFocusManager = focusManager }
            androidx.compose.runtime.CompositionLocalProvider(LocalSmartPlaylistLibraries provides availableLibraries) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 560.dp)
                    .verticalScroll(scrollState)
                    .testTag("smart-playlist-editor-scroll"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                SmartPlaylistSection(
                    title = stringResource(Res.string.smart_playlist_section_details),
                    colors = colors,
                ) {
                    SmartPlaylistTextField(
                        value = draft.name,
                        onValueChange = { draft = draft.copy(name = it) },
                        label = stringResource(Res.string.smart_playlist_field_name),
                        colors = colors,
                    )
                    SmartPlaylistTextField(
                        value = draft.comment,
                        onValueChange = { draft = draft.copy(comment = it) },
                        label = stringResource(Res.string.smart_playlist_field_comment),
                        colors = colors,
                    )
                }
                SmartPlaylistSection(
                    title = stringResource(Res.string.smart_playlist_section_templates),
                    colors = colors,
                ) {
                    SmartPlaylistTemplates.recommended.forEach { template ->
                        val templateTitle = stringResource(template.id.titleResource)
                        val templateDescription = stringResource(template.id.descriptionResource)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(templateTitle, color = colors.primaryText, fontWeight = FontWeight.SemiBold, fontSize = 12.sp)
                                Text(templateDescription, color = colors.secondaryText, fontSize = 11.sp)
                            }
                            TextButton(
                                onClick = {
                                    draft = SmartPlaylistDraft.fromDefinition(template.definition)
                                        .copy(name = templateTitle, comment = templateDescription)
                                    saveMessage = null
                                    importMessage = null
                                },
                            ) {
                                Text(stringResource(Res.string.smart_playlist_template_use), color = colors.accent)
                            }
                        }
                    }
                }
                SmartPlaylistCustomControls(
                    colors = colors,
                    draft = draft,
                    genreCatalog = genreCatalog,
                    validationIssues = validationIssues,
                    references = references,
                    referencesLoading = referencesLoading,
                    referencesFailed = referencesFailed,
                    currentPlaylistId = currentPlaylistId,
                    onReferencesRetry = { referencesRevision++ },
                    onDraftChange = { draft = it },
                )
                TextButton(modifier = Modifier.testTag("smart-playlist-options-toggle"), onClick = { optionsOpen = !optionsOpen }) {
                    Text(stringResource(Res.string.smart_playlist_options))
                }
                if (optionsOpen) SmartPlaylistOptionsControls(colors, draft, availableLibraries, selectedConnectionLibraryIds) { draft = it }
                if (availableLibraries.isEmpty() && definition.getOrNull()?.libraryIds?.isNotEmpty() == true) {
                    Text(stringResource(if (referencesLoading) Res.string.library_sources_loading else Res.string.library_sources_load_failed),
                        color = colors.secondaryText, fontSize = 12.sp)
                    if (!referencesLoading) TextButton(onClick = { referencesRevision++ }) {
                        Text(stringResource(Res.string.library_sources_retry))
                    }
                }
                definition.getOrNull()?.let { SmartPlaylistSummarySection(it, colors, references, availableLibraries) }
                validationIssues.filter {
                    it.location.conditionId == null && it.location.groupId == null &&
                        (it.code != SmartPlaylistIssueCode.InvalidRefreshDelay || !optionsOpen)
                }.forEach {
                    Text(smartPlaylistIssueMessage(it), color = colors.favorite, fontSize = 12.sp)
                }
                if (definition.exceptionOrNull()?.message == selfReferenceMessage) {
                    Text(selfReferenceMessage, color = colors.favorite,
                        modifier = Modifier.semantics { error(selfReferenceMessage); liveRegion = LiveRegionMode.Polite })
                }
                saveMessage?.let { message ->
                    Text(message, color = colors.secondaryText, fontSize = 12.sp)
                }
                if (onSyncLibrary != null) {
                    if (!librarySyncCompleted && !librarySyncing && livePreview?.indexedTrackCount == 0) {
                        Text(stringResource(Res.string.smart_playlist_sync_description), color = colors.secondaryText,
                            fontSize = 12.sp, modifier = Modifier.testTag("smart-playlist-sync-hint"))
                    }
                    TextButton(
                        modifier = Modifier.testTag("smart-playlist-sync-library"),
                        enabled = !librarySyncing,
                        onClick = {
                            if (!librarySyncing) {
                                librarySyncing = true
                                librarySyncFailed = false
                                librarySyncStopped = false
                                librarySyncProgress = null
                                librarySyncJob = coroutineScope.launch {
                                    try {
                                        val editorContext = currentCoroutineContext()
                                        onSyncLibrary { progress ->
                                            withContext(editorContext) { librarySyncProgress = progress }
                                        }
                                        currentCoroutineContext().ensureActive()
                                        librarySyncCompleted = true
                                        previewRevision++
                                    } catch (error: CancellationException) {
                                        throw error
                                    } catch (error: Exception) {
                                        librarySyncFailed = true
                                    } finally {
                                        librarySyncing = false
                                    }
                                }
                            }
                        },
                    ) {
                        Text(stringResource(if (librarySyncing) Res.string.smart_playlist_sync_running else Res.string.smart_playlist_sync_library))
                    }
                    if (librarySyncing) {
                        val progress = librarySyncProgress
                        val count = progress?.trackCount ?: 0
                        val total = progress?.total?.takeIf { it > 0 }
                        val label = when {
                            progress?.phase == LibrarySyncProgressPhase.LoadingAlbums ->
                                stringResource(Res.string.smart_playlist_sync_albums, progress.albumCount)
                            total != null -> stringResource(Res.string.smart_playlist_sync_tracks_total, count, total)
                            else -> stringResource(Res.string.smart_playlist_sync_tracks, count)
                        }
                        Column(Modifier.fillMaxWidth().testTag("smart-playlist-sync-progress")
                            .semantics { liveRegion = LiveRegionMode.Polite }) {
                            Text(label, color = colors.secondaryText, fontSize = 12.sp)
                            if (total != null) {
                                LinearProgressIndicator(progress = { (count.toFloat() / total).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(), color = colors.accent,
                                    trackColor = colors.mutedText.copy(alpha = 0.25f))
                            }
                            TextButton(onClick = {
                                librarySyncStopped = true
                                librarySyncJob?.cancel()
                            }, modifier = Modifier.testTag("smart-playlist-stop-sync")) {
                                Text(stringResource(Res.string.smart_playlist_sync_stop))
                            }
                        }
                    }
                    if (librarySyncStopped && !librarySyncing) {
                        Text(stringResource(Res.string.smart_playlist_sync_stopped), color = colors.secondaryText, fontSize = 12.sp)
                    }
                    if (librarySyncFailed) {
                        Text(
                            stringResource(Res.string.smart_playlist_sync_failed),
                            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                            color = colors.favorite, fontSize = 12.sp,
                        )
                    }
                }
                SmartPlaylistPreviewSection(
                    colors = colors,
                    preview = livePreview.takeIf { definition.isSuccess },
                    loading = previewLoading || librarySyncing,
                    invalid = definition.isFailure,
                )
                TextButton(modifier = Modifier.testTag("smart-playlist-advanced-toggle"), onClick = { advancedOpen = !advancedOpen }) {
                    Text(stringResource(Res.string.smart_playlist_advanced))
                }
                if (advancedOpen) {
                    SmartPlaylistSection(
                        title = stringResource(Res.string.smart_playlist_section_import),
                        colors = colors,
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            TextButton(onClick = { importOpen = !importOpen }) {
                                Text(stringResource(if (importOpen) Res.string.smart_playlist_import_hide else Res.string.smart_playlist_import_json), color = colors.accent)
                            }
                            importMessage?.let { message ->
                                Text(message, color = colors.secondaryText, fontSize = 12.sp, modifier = Modifier.weight(1f))
                            }
                        }
                        if (importOpen) {
                            SmartPlaylistOutlinedTextField(
                                colors = colors,
                                value = importJson,
                                onValueChange = {
                                    importJson = it
                                    importMessage = null
                                },
                                label = stringResource(Res.string.smart_playlist_import_paste),
                                minLines = 4,
                                maxLines = 8,
                                textStyle = TextStyle(fontSize = 12.sp).withNaviampFont(),
                                modifier = Modifier.fillMaxWidth().naviampTextInputFocus(),
                            )
                            TextButton(
                                enabled = importJson.isNotBlank(),
                                onClick = {
                                    runCatching {
                                        inspectSmartPlaylistJson(importJson)
                                    }.onSuccess { imported ->
                                        if (imported !is SmartPlaylistEditingResult.Editable) {
                                            inspection = imported
                                            return@onSuccess
                                        }
                                        draft = SmartPlaylistDraft.fromDefinition(imported.definition)
                                        coroutineScope.launch { importMessage = naviampString(Res.string.smart_playlist_imported, imported.definition.name) }
                                        importOpen = false
                                    }.onFailure {
                                        importMessage = unsupportedImportMessage
                                    }
                                },
                            ) {
                                Text(stringResource(Res.string.smart_playlist_import_validate), color = colors.accent)
                            }
                        }
                    }
                    SmartPlaylistSection(
                        title = stringResource(Res.string.smart_playlist_section_json),
                        colors = colors,
                    ) {
                        SmartPlaylistOutlinedTextField(
                            colors = colors,
                            value = jsonPreview,
                            onValueChange = {},
                            readOnly = true,
                            minLines = 6,
                            maxLines = 10,
                            textStyle = TextStyle(fontSize = 12.sp).withNaviampFont(),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }
            }
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.testTag(SmartPlaylistSaveTestTag),
                enabled = definition.isSuccess && !saving,
                onClick = {
                    val smartPlaylist = definition.getOrThrow()
                    saving = true
                    saveMessage = savingTemplate.replace(SmartPlaylistNamePlaceholder, smartPlaylist.name)
                    coroutineScope.launch {
                        runCatching {
                            onSave(smartPlaylist)
                        }.onSuccess {
                            saving = false
                            saveMessage = naviampString(Res.string.smart_playlist_saved_named, smartPlaylist.name)
                            onDismissRequest()
                        }.onFailure { error ->
                            saving = false
                            if (onSaveWithPassword != null && error.requiresSmartPlaylistPassword()) {
                                pendingPasswordDefinition = smartPlaylist
                                password = ""
                                passwordError = null
                                passwordPromptOpen = true
                                saveMessage = naviampString(Res.string.smart_playlist_password_required)
                            } else {
                                saveMessage = error.message ?: naviampString(Res.string.smart_playlist_save_failed)
                            }
                        }
                    }
                },
            ) {
                Text(if (saving) stringResource(Res.string.smart_playlist_saving) else saveLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = requestClose) {
                Text(stringResource(Res.string.common_cancel))
            }
        },
        containerColor = colors.controlSurface,
        titleContentColor = colors.primaryText,
        textContentColor = colors.secondaryText,
    )
    if (discardPromptOpen) {
        SmartPlaylistDiscardPrompt(
            colors = colors,
            onKeepEditing = { discardPromptOpen = false },
            onDiscard = {
                discardPromptOpen = false
                closeEditor()
            },
        )
    }
    inspection?.let { editing ->
        SmartPlaylistInspectionDialog(editing, colors) { inspection = null }
    }
    if (passwordPromptOpen) {
        val pendingDefinition = pendingPasswordDefinition
        NaviampPopupPresence()
        NaviampAlertDialog(
            onDismissRequest = {
                if (!passwordSaving) {
                    passwordPromptOpen = false
                    pendingPasswordDefinition = null
                    password = ""
                    passwordError = null
                }
            },
            title = { Text(stringResource(Res.string.smart_playlist_password_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        stringResource(Res.string.smart_playlist_password_message_save),
                        color = colors.secondaryText,
                        fontSize = 12.sp,
                    )
                    SmartPlaylistOutlinedTextField(
                        colors = colors,
                        modifier = Modifier.fillMaxWidth().testTag(SmartPlaylistPasswordFieldTestTag).naviampTextInputFocus(),
                        value = password,
                        onValueChange = {
                            password = it
                            passwordError = null
                        },
                        label = stringResource(Res.string.connection_password),
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        textStyle = TextStyle(fontSize = 13.sp).withNaviampFont(),
                    )
                    passwordError?.let { message ->
                        Text(message, color = colors.secondaryText, fontSize = 12.sp)
                    }
                }
            },
            confirmButton = {
                TextButton(
                    modifier = Modifier.testTag(SmartPlaylistPasswordSaveTestTag),
                    enabled = pendingDefinition != null && password.isNotBlank() && !passwordSaving,
                    onClick = {
                        val definitionToSave = pendingDefinition ?: return@TextButton
                        val passwordToUse = password
                        passwordSaving = true
                        passwordError = null
                        coroutineScope.launch {
                            runCatching {
                                onSaveWithPassword?.invoke(definitionToSave, passwordToUse)
                            }.onSuccess {
                                passwordSaving = false
                                passwordPromptOpen = false
                                pendingPasswordDefinition = null
                                password = ""
                                passwordError = null
                                onDismissRequest()
                            }.onFailure { error ->
                                passwordSaving = false
                                passwordError = error.message ?: naviampString(Res.string.smart_playlist_auth_failed)
                            }
                        }
                    },
                ) {
                    Text(stringResource(if (passwordSaving) Res.string.smart_playlist_saving else Res.string.common_save))
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !passwordSaving,
                    onClick = {
                        passwordPromptOpen = false
                        pendingPasswordDefinition = null
                        password = ""
                        passwordError = null
                    },
                ) {
                    Text(stringResource(Res.string.common_cancel))
                }
            },
            containerColor = colors.controlSurface,
            titleContentColor = colors.primaryText,
            textContentColor = colors.secondaryText,
        )
    }
}

internal const val SmartPlaylistSaveTestTag = "smart-playlist-save"
internal const val SmartPlaylistPasswordFieldTestTag = "smart-playlist-password"
internal const val SmartPlaylistPasswordSaveTestTag = "smart-playlist-password-save"
internal const val SmartPlaylistLoadPasswordFieldTestTag = "smart-playlist-load-password"
internal const val SmartPlaylistLoadPasswordConfirmTestTag = "smart-playlist-load-password-confirm"
internal const val SmartPlaylistReconnectPasswordFieldTestTag = "smart-playlist-reconnect-password"
internal const val SmartPlaylistReconnectPasswordConfirmTestTag = "smart-playlist-reconnect-password-confirm"
internal const val SmartPlaylistGenreValueTestTag = "smart-playlist-genre-value"
internal const val SmartPlaylistPreviewTestTag = "smart-playlist-preview"
internal const val SmartPlaylistEditorDialogTestTag = "smart-playlist-editor-dialog"
internal const val SmartPlaylistKeepEditingTestTag = "smart-playlist-keep-editing"
internal const val SmartPlaylistDiscardTestTag = "smart-playlist-discard"

@Composable
private fun SmartPlaylistDiscardPrompt(colors: NaviampColors, onKeepEditing: () -> Unit, onDiscard: () -> Unit) {
    NaviampPopupPresence()
    NaviampAlertDialog(
        onDismissRequest = onKeepEditing,
        title = { Text(stringResource(Res.string.smart_playlist_discard_title)) },
        text = { Text(stringResource(Res.string.smart_playlist_discard_message)) },
        confirmButton = {
            TextButton(onClick = onDiscard, modifier = Modifier.testTag(SmartPlaylistDiscardTestTag)) {
                Text(stringResource(Res.string.smart_playlist_discard), color = colors.favorite)
            }
        },
        dismissButton = {
            // The safe choice.
            TextButton(
                onClick = onKeepEditing,
                modifier = Modifier.naviampInitialDialogFocus().testTag(SmartPlaylistKeepEditingTestTag),
            ) {
                Text(stringResource(Res.string.smart_playlist_keep_editing), color = colors.accent)
            }
        },
        containerColor = colors.controlSurface,
        titleContentColor = colors.primaryText,
        textContentColor = colors.secondaryText,
    )
}
private const val SmartPlaylistPreviewDebounceMillis = 350L

@Composable
internal fun SmartPlaylistLoadPasswordDialog(
    playlist: SharedMediaItemUi,
    colors: NaviampColors,
    onDismissRequest: () -> Unit,
    onInspectWithPassword: suspend (SharedMediaItemUi, String) -> SmartPlaylistEditingResult,
    onReadOnly: (SmartPlaylistEditingResult) -> Unit,
    onLoaded: (SmartPlaylistDefinition) -> Unit,
) {
    val unsupportedImportMessage = stringResource(Res.string.smart_playlist_unsupported_import)
    var password by remember(playlist.id) { mutableStateOf("") }
    var loading by remember(playlist.id) { mutableStateOf(false) }
    var errorMessage by remember(playlist.id) { mutableStateOf<String?>(null) }
    val coroutineScope = rememberCoroutineScope()

    NaviampPopupPresence()

    NaviampAlertDialog(
        onDismissRequest = { if (!loading) onDismissRequest() },
        title = { Text(stringResource(Res.string.smart_playlist_password_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(Res.string.smart_playlist_password_message_edit),
                    color = colors.secondaryText,
                    fontSize = 12.sp,
                )
                SmartPlaylistOutlinedTextField(
                    colors = colors,
                    modifier = Modifier.fillMaxWidth().testTag(SmartPlaylistLoadPasswordFieldTestTag).naviampTextInputFocus(),
                    value = password,
                    onValueChange = {
                        password = it
                        errorMessage = null
                    },
                    label = stringResource(Res.string.connection_password),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    textStyle = TextStyle(fontSize = 13.sp).withNaviampFont(),
                )
                errorMessage?.let { message ->
                    Text(message, color = colors.secondaryText, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.testTag(SmartPlaylistLoadPasswordConfirmTestTag),
                enabled = password.isNotBlank() && !loading,
                onClick = {
                    val passwordToUse = password
                    loading = true
                    errorMessage = null
                    coroutineScope.launch {
                        runCatching { onInspectWithPassword(playlist, passwordToUse) }
                            .onSuccess { editing ->
                                loading = false
                                if (editing is SmartPlaylistEditingResult.Editable) onLoaded(editing.definition)
                                else onReadOnly(editing)
                            }
                            .onFailure { error ->
                                loading = false
                                errorMessage = if (error is IllegalArgumentException) unsupportedImportMessage
                                    else error.message ?: naviampString(Res.string.smart_playlist_auth_failed)
                            }
                    }
                },
            ) {
                Text(stringResource(if (loading) Res.string.smart_playlist_loading else Res.string.smart_playlist_continue))
            }
        },
        dismissButton = {
            TextButton(enabled = !loading, onClick = onDismissRequest) {
                Text(stringResource(Res.string.common_cancel))
            }
        },
        containerColor = colors.controlSurface,
        titleContentColor = colors.primaryText,
        textContentColor = colors.secondaryText,
    )
}

/** Renews smart-playlist access so playlists whose kind could not be confirmed are checked again. */
@Composable
internal fun SmartPlaylistReconnectPasswordDialog(
    colors: NaviampColors,
    onDismissRequest: () -> Unit,
    onReconnect: suspend (String) -> Unit,
    onReconnected: () -> Unit,
) {
    var password by remember { mutableStateOf("") }
    var loading by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    val coroutineScope = rememberCoroutineScope()

    NaviampPopupPresence()

    NaviampAlertDialog(
        onDismissRequest = { if (!loading) onDismissRequest() },
        title = { Text(stringResource(Res.string.smart_playlist_password_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    stringResource(Res.string.smart_playlist_password_message_reconnect),
                    color = colors.secondaryText,
                    fontSize = 12.sp,
                )
                SmartPlaylistOutlinedTextField(
                    colors = colors,
                    modifier = Modifier.fillMaxWidth().testTag(SmartPlaylistReconnectPasswordFieldTestTag).naviampTextInputFocus(),
                    value = password,
                    onValueChange = {
                        password = it
                        errorMessage = null
                    },
                    label = stringResource(Res.string.connection_password),
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    textStyle = TextStyle(fontSize = 13.sp).withNaviampFont(),
                )
                errorMessage?.let { message ->
                    Text(message, color = colors.secondaryText, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                modifier = Modifier.testTag(SmartPlaylistReconnectPasswordConfirmTestTag),
                enabled = password.isNotBlank() && !loading,
                onClick = {
                    val passwordToUse = password
                    loading = true
                    errorMessage = null
                    coroutineScope.launch {
                        runCatching { onReconnect(passwordToUse) }
                            .onSuccess {
                                loading = false
                                onReconnected()
                            }
                            .onFailure { error ->
                                if (error is CancellationException) throw error
                                loading = false
                                errorMessage = error.message ?: naviampString(Res.string.smart_playlist_auth_failed)
                            }
                    }
                },
            ) {
                Text(stringResource(if (loading) Res.string.smart_playlist_loading else Res.string.common_reconnect))
            }
        },
        dismissButton = {
            TextButton(enabled = !loading, onClick = onDismissRequest) {
                Text(stringResource(Res.string.common_cancel))
            }
        },
        containerColor = colors.controlSurface,
        titleContentColor = colors.primaryText,
        textContentColor = colors.secondaryText,
    )
}

@Composable
internal fun SmartPlaylistCustomControls(
    colors: NaviampColors,
    draft: SmartPlaylistDraft,
    genreCatalog: List<SmartPlaylistGenreOption>,
    validationIssues: List<SmartPlaylistValidationIssue>,
    references: List<SmartPlaylistReference>,
    referencesLoading: Boolean,
    referencesFailed: Boolean,
    currentPlaylistId: String?,
    onReferencesRetry: () -> Unit,

    onDraftChange: (SmartPlaylistDraft) -> Unit,
) {
    SmartPlaylistSection(title = stringResource(Res.string.smart_playlist_section_filters), colors = colors) {
        SmartPlaylistDropdown(
            label = stringResource(Res.string.smart_playlist_match),
            value = when (draft.match) {
                SmartPlaylistMatch.All -> stringResource(Res.string.smart_playlist_match_all)
                SmartPlaylistMatch.Any -> stringResource(Res.string.smart_playlist_match_any)
            },
            colors = colors,
            options = listOf(stringResource(Res.string.smart_playlist_match_all) to SmartPlaylistMatch.All, stringResource(Res.string.smart_playlist_match_any) to SmartPlaylistMatch.Any),
            onSelected = { onDraftChange(draft.copy(match = it)) },
        )
        draft.conditions.forEachIndexed { index, condition ->
            key(condition.id) {
                SmartPlaylistRuleControls(
                    title = stringResource(Res.string.smart_playlist_filter_numbered, index + 1),
                    movement = {
                        SmartPlaylistMovementControls("smart-playlist-rule-${condition.id}", index, draft.conditions.size, colors) {
                            onDraftChange(draft.moveCondition(condition.id, it))
                        }
                    },
                    colors = colors,
                    condition = condition,
                    genreCatalog = genreCatalog,
                    references = references,
                    referencesLoading = referencesLoading,
                    referencesFailed = referencesFailed,
                    currentPlaylistId = currentPlaylistId,
                    onReferencesRetry = onReferencesRetry,
                    issues = validationIssues.filter { it.location.conditionId == condition.id },
                    onConditionChange = { updatedCondition ->
                        onDraftChange(draft.copy(conditions = draft.conditions.updated(index, updatedCondition.copy(isStarter = false))))
                    },
                    onRemove = if (draft.conditions.size > 1 || draft.groups.isNotEmpty()) {
                        { onDraftChange(draft.copy(conditions = draft.conditions.filterIndexed { i, _ -> i != index })) }
                    } else {
                        null
                    },
                )
            }
        }
        TextButton(
            onClick = { onDraftChange(draft.copy(conditions = draft.conditions + SmartPlaylistConditionDraft())) },
        ) {
            Text(stringResource(Res.string.smart_playlist_add_filter), color = colors.accent)
        }
    }

    SmartPlaylistSection(title = stringResource(Res.string.smart_playlist_section_groups), colors = colors) {
        draft.groups.forEachIndexed { groupIndex, group ->
            key(group.id) {
                SmartPlaylistNestedSection(
                    title = stringResource(Res.string.smart_playlist_group_numbered, groupIndex + 1),
                    colors = colors,
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SmartPlaylistMovementControls("smart-playlist-group-${group.id}", groupIndex, draft.groups.size, colors) {
                                onDraftChange(draft.moveGroup(group.id, it))
                            }
                            TextButton(
                                onClick = { onDraftChange(draft.copy(groups = draft.groups.filterIndexed { i, _ -> i != groupIndex })) },
                            ) {
                                Text(stringResource(Res.string.mix_remove), color = colors.secondaryText, fontSize = 12.sp)
                            }
                        }
                    },
                ) {
                    validationIssues.filter { it.location.groupId == group.id && it.location.conditionId == null }.forEach {
                        Text(smartPlaylistIssueMessage(it), color = colors.favorite, fontSize = 12.sp)
                    }
                    SmartPlaylistDropdown(
                        label = stringResource(Res.string.smart_playlist_match),
                        value = when (group.match) {
                            SmartPlaylistMatch.All -> stringResource(Res.string.smart_playlist_group_match_all)
                            SmartPlaylistMatch.Any -> stringResource(Res.string.smart_playlist_group_match_any)
                        },
                        colors = colors,
                        options = listOf(stringResource(Res.string.smart_playlist_group_match_all) to SmartPlaylistMatch.All, stringResource(Res.string.smart_playlist_group_match_any) to SmartPlaylistMatch.Any),
                        onSelected = { match ->
                            onDraftChange(draft.copy(groups = draft.groups.updated(groupIndex, group.copy(match = match))))
                        },
                    )
                    group.conditions.forEachIndexed { conditionIndex, condition ->
                        key(condition.id) {
                            SmartPlaylistRuleControls(
                                title = stringResource(Res.string.smart_playlist_filter_numbered, conditionIndex + 1),
                                movement = {
                                    SmartPlaylistMovementControls("smart-playlist-rule-${condition.id}", conditionIndex, group.conditions.size, colors) {
                                        onDraftChange(draft.moveCondition(condition.id, it, group.id))
                                    }
                                },
                                colors = colors,
                                condition = condition,
                                genreCatalog = genreCatalog,
                        references = references,
                        referencesLoading = referencesLoading,
                        referencesFailed = referencesFailed,
                        currentPlaylistId = currentPlaylistId,
                        onReferencesRetry = onReferencesRetry,
                                issues = validationIssues.filter { it.location.conditionId == condition.id },
                                onConditionChange = { updatedCondition ->
                                    onDraftChange(
                                        draft.copy(
                                            groups = draft.groups.updated(
                                                groupIndex,
                                                group.copy(conditions = group.conditions.updated(conditionIndex, updatedCondition.copy(isStarter = false))),
                                            ),
                                        ),
                                    )
                                },
                                onRemove = if (group.conditions.size > 1) {
                                    {
                                        onDraftChange(
                                            draft.copy(
                                                groups = draft.groups.updated(
                                                    groupIndex,
                                                    group.copy(conditions = group.conditions.filterIndexed { i, _ -> i != conditionIndex }),
                                                ),
                                            ),
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                        }
                    }
                    TextButton(
                        onClick = {
                            onDraftChange(
                                draft.copy(
                                    groups = draft.groups.updated(
                                        groupIndex,
                                        group.copy(conditions = group.conditions + SmartPlaylistConditionDraft()),
                                    ),
                                ),
                            )
                        },
                    ) {
                        Text(stringResource(Res.string.smart_playlist_add_group_filter), color = colors.accent)
                    }
                }
            }
        }
        TextButton(
            onClick = { onDraftChange(draft.copy(groups = draft.groups + SmartPlaylistGroupDraft())) },
        ) {
            Text(stringResource(Res.string.smart_playlist_add_group), color = colors.accent)
        }
    }

    SmartPlaylistSection(title = stringResource(Res.string.smart_playlist_section_sort_limit), colors = colors) {
        draft.sort.forEachIndexed { index, sort ->
            key(sort.id) {
                SmartPlaylistNestedSection(
                    title = stringResource(Res.string.smart_playlist_sort_numbered, index + 1),
                    colors = colors,
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            SmartPlaylistMovementControls("smart-playlist-sort-${sort.id}", index, draft.sort.size, colors) {
                                onDraftChange(draft.moveSort(sort.id, it))
                            }
                            TextButton(
                                onClick = { onDraftChange(draft.copy(sort = draft.sort.filterIndexed { i, _ -> i != index })) },
                            ) {
                                Text(stringResource(Res.string.mix_remove), color = colors.secondaryText, fontSize = 12.sp)
                            }
                        }
                    },
                ) {
                    SmartPlaylistFieldDropdown(
                        label = stringResource(Res.string.smart_playlist_field),
                        selected = sort.field,
                        fields = SmartPlaylistFieldCatalog.sortableFields,
                        commonFields = SmartPlaylistFieldCatalog.commonSortFields,
                        colors = colors,
                        onSelected = { field ->
                            onDraftChange(draft.copy(sort = draft.sort.updated(index, sort.copy(field = field))))
                        },
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.naviampToggleRow(checked = sort.descending, role = Role.Checkbox, onCheckedChange = { checked ->
                                onDraftChange(draft.copy(sort = draft.sort.updated(index, sort.copy(descending = checked))))
                            }),
                    ) {
                        Checkbox(checked = sort.descending, onCheckedChange = null)
                        Text(stringResource(Res.string.smart_playlist_descending), color = colors.secondaryText, fontSize = 12.sp)
                    }
                }
            }
        }
        TextButton(
            onClick = { onDraftChange(draft.copy(sort = draft.sort + SmartPlaylistSortDraft())) },
        ) {
            Text(stringResource(Res.string.smart_playlist_add_sort), color = colors.accent)
        }
        SmartPlaylistDropdown(
            label = stringResource(Res.string.smart_playlist_limit),
            value = when (draft.limitMode) {
                SmartPlaylistLimitMode.Unlimited -> stringResource(Res.string.smart_playlist_limit_unlimited)
                SmartPlaylistLimitMode.TrackCount -> stringResource(Res.string.smart_playlist_limit_tracks)
                SmartPlaylistLimitMode.Percent -> stringResource(Res.string.smart_playlist_limit_percent)
            },
            colors = colors,
            options = listOf(
                stringResource(Res.string.smart_playlist_limit_unlimited) to SmartPlaylistLimitMode.Unlimited,
                stringResource(Res.string.smart_playlist_limit_tracks) to SmartPlaylistLimitMode.TrackCount,
                stringResource(Res.string.smart_playlist_limit_percent) to SmartPlaylistLimitMode.Percent,
            ),
            onSelected = { onDraftChange(draft.copy(limitMode = it)) },
        )
        if (draft.limitMode != SmartPlaylistLimitMode.Unlimited) SmartPlaylistTextField(
            value = draft.limit.toString(),
            onValueChange = { onDraftChange(draft.copy(limit = it.toIntOrNull() ?: draft.limit)) },
            label = stringResource(if (draft.limitMode == SmartPlaylistLimitMode.Percent) Res.string.smart_playlist_limit_percent else Res.string.smart_playlist_track_limit),
            colors = colors,
            keyboardOptions = SmartPlaylistLimitKeyboardOptions,
        )

    }
}


@Composable
private fun SmartPlaylistOptionsControls(
    colors: NaviampColors,
    draft: SmartPlaylistDraft,
    availableLibraries: List<ConnectionFormMusicFolder>,
    selectedConnectionLibraryIds: List<String>,
    onDraftChange: (SmartPlaylistDraft) -> Unit,
) {
    val libraryIds = selectedConnectionLibraryIds.ifEmpty { availableLibraries.map { it.id } }
    if (libraryIds.size > 1) {
        val selectedIds = (draft.selectedLibraryIds ?: libraryIds).toSet()
        val libraries = libraryIds.map { id ->
            availableLibraries.firstOrNull { library -> library.id == id }
                ?: ConnectionFormMusicFolder(id = id, name = smartPlaylistLibraryName(id, availableLibraries))
        }
        SmartPlaylistSection(title = stringResource(Res.string.library_sources_title), colors = colors) {
            Text(
                stringResource(Res.string.smart_playlist_libraries_hint),
                color = colors.secondaryText,
                fontSize = 12.sp,
            )
            libraries.forEach { library ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.naviampToggleRow(checked = library.id in selectedIds, role = Role.Checkbox, onCheckedChange = { checked ->
                            val updated = if (checked) {
                                selectedIds + library.id
                            } else {
                                selectedIds - library.id
                            }
                            if (updated.isNotEmpty()) {
                                onDraftChange(
                                    draft.copy(
                                        // All libraries of the account need no limit, which also covers ones added later.
                                        selectedLibraryIds = libraryIds.filter { it in updated }
                                            .takeUnless { selectedConnectionLibraryIds.isEmpty() && it == libraryIds },
                                    ),
                                )
                            }
                        }),
                ) {
                    Checkbox(checked = library.id in selectedIds, onCheckedChange = null)
                    Text(library.name, color = colors.primaryText, fontSize = 13.sp)
                }
            }
        }
    }
    SmartPlaylistSection(title = stringResource(Res.string.smart_playlist_options), colors = colors) {
        SmartPlaylistTextField(
            value = draft.refreshDelay,
            onValueChange = { onDraftChange(draft.copy(refreshDelay = it)) },
            label = stringResource(Res.string.smart_playlist_refresh_delay),
            colors = colors,
        )
        val refreshDelayValid = draft.refreshDelay.isBlank() ||
            SmartPlaylistRefreshDelay.isValid(draft.refreshDelay.trim())
        Text(
            stringResource(
                if (refreshDelayValid) {
                    Res.string.smart_playlist_refresh_delay_hint
                } else {
                    Res.string.smart_playlist_refresh_delay_invalid
                },
            ),
            color = if (refreshDelayValid) colors.secondaryText else colors.favorite,
            fontSize = 12.sp,
        )
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.naviampToggleRow(checked = draft.isPublic, role = Role.Checkbox, onCheckedChange = { onDraftChange(draft.copy(isPublic = it)) }),
        ) {
            Checkbox(checked = draft.isPublic, onCheckedChange = null)
            Text(stringResource(Res.string.smart_playlist_public), color = colors.secondaryText, fontSize = 12.sp)
        }
    }
}

@Composable
private fun SmartPlaylistRuleControls(
    title: String,
    colors: NaviampColors,
    condition: SmartPlaylistConditionDraft,
    genreCatalog: List<SmartPlaylistGenreOption>,
    issues: List<SmartPlaylistValidationIssue>,
    references: List<SmartPlaylistReference>,
    referencesLoading: Boolean,
    referencesFailed: Boolean,
    currentPlaylistId: String?,
    onReferencesRetry: () -> Unit,

    onConditionChange: (SmartPlaylistConditionDraft) -> Unit,
    onRemove: (() -> Unit)?,
    movement: @Composable () -> Unit,
) {
    SmartPlaylistNestedSection(
        title = title,
        colors = colors,
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                movement()
                onRemove?.let { remove ->
                    TextButton(onClick = remove) { Text(stringResource(Res.string.mix_remove), color = colors.secondaryText, fontSize = 12.sp) }
                }
            }
        },
    ) {
        SmartPlaylistFieldDropdown(
            label = stringResource(Res.string.smart_playlist_field),
            selected = condition.field,
            fields = SmartPlaylistFieldCatalog.fields,
            commonFields = SmartPlaylistFieldCatalog.commonRuleFields,
            colors = colors,
            onSelected = { field ->
                onConditionChange(
                    condition.copy(
                        field = field,
                        operator = field.operators.first(),
                        value = "",
                        secondValue = "",
                        genreSelection = null,
                    ),
                )
            },
        )
        SmartPlaylistDropdown(
            label = stringResource(Res.string.smart_playlist_operator),
            value = condition.operator.displayLabel(),
            colors = colors,
            options = condition.field.operators.map { it.displayLabel() to it },
            onSelected = { operator ->
                onConditionChange(
                    condition.selectOperator(operator),
                )
            },
        )
        SmartPlaylistConditionValueControls(
            colors = colors,
            condition = condition,
            genreCatalog = genreCatalog,
            references = references,
            referencesLoading = referencesLoading,
            referencesFailed = referencesFailed,
            currentPlaylistId = currentPlaylistId,
            onReferencesRetry = onReferencesRetry,
            onConditionChange = onConditionChange,
        )
        if (condition.operator == SmartPlaylistOperator.InTheRange) {
            SmartPlaylistTypedOperand(
                input = condition.operandInput(),
                value = condition.secondValue,
                onValueChange = { value -> onConditionChange(condition.copy(secondValue = value)) },
                label = stringResource(Res.string.smart_playlist_end_value),
                colors = colors,
            )
        }
        issues.forEach { issue ->
            val message = smartPlaylistIssueMessage(issue)
            Text(
                message, color = colors.favorite, fontSize = 12.sp,
                modifier = Modifier.testTag("smart-playlist-rule-error-${condition.id}")
                    .semantics { error(message); liveRegion = LiveRegionMode.Polite },
            )
        }
    }
}

@Composable
private fun smartPlaylistIssueMessage(issue: SmartPlaylistValidationIssue): String = stringResource(
    when (issue.code) {
        SmartPlaylistIssueCode.RequiredValue, SmartPlaylistIssueCode.RequiredName -> Res.string.smart_playlist_validation_required
        SmartPlaylistIssueCode.InvalidNumber -> Res.string.smart_playlist_validation_number
        SmartPlaylistIssueCode.InvalidDate -> Res.string.smart_playlist_validation_date
        SmartPlaylistIssueCode.InvalidDays -> Res.string.smart_playlist_validation_days
        SmartPlaylistIssueCode.ReversedRange -> Res.string.smart_playlist_validation_range
        SmartPlaylistIssueCode.OutOfBounds -> Res.string.smart_playlist_validation_bounds
        SmartPlaylistIssueCode.InvalidBoolean, SmartPlaylistIssueCode.InvalidChoice -> Res.string.smart_playlist_validation_choice
        SmartPlaylistIssueCode.UnsupportedOperator, SmartPlaylistIssueCode.InvalidSort -> Res.string.smart_playlist_validation_operation
        SmartPlaylistIssueCode.EmptyGroup, SmartPlaylistIssueCode.NoRules -> Res.string.smart_playlist_validation_rules
        SmartPlaylistIssueCode.InvalidLimit -> Res.string.smart_playlist_validation_limit
        SmartPlaylistIssueCode.InvalidRefreshDelay -> Res.string.smart_playlist_refresh_delay_invalid
    },
)

@Composable
private fun SmartPlaylistPreviewSection(
    colors: NaviampColors,
    preview: SmartPlaylistPreview?,
    loading: Boolean,
    invalid: Boolean,
) {
    SmartPlaylistSection(title = stringResource(Res.string.settings_font_preview_title), colors = colors) {
        Column(
            modifier = Modifier.fillMaxWidth().testTag(SmartPlaylistPreviewTestTag),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            preview?.indexedTrackCount?.let { count ->
                Text(stringResource(Res.string.smart_playlist_preview_coverage, count), color = colors.secondaryText, fontSize = 12.sp)
            }
            when {
                invalid -> Text(stringResource(Res.string.smart_playlist_validation_fix), color = colors.favorite, fontSize = 12.sp)
                loading || preview == null -> Text(stringResource(Res.string.smart_playlist_preview_waiting), color = colors.secondaryText, fontSize = 12.sp)
                preview.available -> {
                    val matching = preview.matchingTrackCount ?: 0
                    val result = preview.resultTrackCount ?: matching
                    Text(
                        stringResource(Res.string.smart_playlist_preview_count, matching, result),
                        color = colors.primaryText,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                    )
                    Text(stringResource(Res.string.smart_playlist_preview_samples), color = colors.secondaryText, fontSize = 12.sp)
                    if (preview.exampleTracks.isEmpty()) {
                        Text(stringResource(Res.string.smart_playlist_preview_empty), color = colors.secondaryText, fontSize = 12.sp)
                    }
                    if (preview.exampleTracks.isNotEmpty()) {
                        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 220.dp)
                            .testTag("smart-playlist-examples"),
                            verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            items(preview.exampleTracks) { track ->
                                Text(stringResource(Res.string.smart_playlist_preview_track,
                                    track.title, track.artistName, track.albumTitle.orEmpty()),
                                    modifier = Modifier.fillMaxWidth().testTag("smart-playlist-example-${track.id.value}"),
                                    color = colors.primaryText, fontSize = 13.sp,
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                preview.indexedTrackCount == 0 && preview.unsupportedFields.isEmpty() ->
                    Text(stringResource(Res.string.smart_playlist_preview_no_index), color = colors.secondaryText, fontSize = 12.sp)
                preview.message != null -> preview.message?.let { message ->
                    Text(message, color = colors.secondaryText, fontSize = 12.sp)
                }
                else -> {
                    if (SmartPlaylistFields.LibraryId in preview.unsupportedFields) {
                        Text(stringResource(Res.string.smart_playlist_preview_library_metadata),
                            color = colors.secondaryText, fontSize = 12.sp)
                    }
                    val otherFields = preview.unsupportedFields.filter { it != SmartPlaylistFields.LibraryId }
                    if (otherFields.isNotEmpty()) {
                        val labels = otherFields.map { field ->
                            SmartPlaylistFieldCatalog.fields.firstOrNull { it.field == field }
                                ?.let { smartPlaylistFieldLabel(it) } ?: field
                        }
                        Text(stringResource(Res.string.smart_playlist_preview_unsupported, labels.joinToString()),
                            color = colors.secondaryText, fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun SmartPlaylistSection(
    title: String,
    colors: NaviampColors,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .smartPlaylistSectionOutline(colors.border.copy(alpha = 0.75f), 8.dp)
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text(title, color = colors.primaryText, fontWeight = FontWeight.Bold, fontSize = 13.sp)
        content()
    }
}

@Composable
internal fun SmartPlaylistNestedSection(
    title: String,
    colors: NaviampColors,
    trailing: (@Composable () -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .smartPlaylistSectionOutline(colors.border.copy(alpha = 0.42f), 6.dp)
            .padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(title, color = colors.primaryText, fontWeight = FontWeight.Bold, fontSize = 12.sp, modifier = Modifier.weight(1f))
            trailing?.invoke()
        }
        content()
    }
}

@Composable
private fun SmartPlaylistConditionValueControls(
    colors: NaviampColors,
    condition: SmartPlaylistConditionDraft,
    genreCatalog: List<SmartPlaylistGenreOption>,
    references: List<SmartPlaylistReference>,
    referencesLoading: Boolean,
    referencesFailed: Boolean,
    currentPlaylistId: String?,
    onReferencesRetry: () -> Unit,
    onConditionChange: (SmartPlaylistConditionDraft) -> Unit,
) {
    val input = condition.operandInput()
    if (input == SmartPlaylistOperandInput.PlaylistReference) {
        SmartPlaylistReferencePicker(condition.value, references, referencesLoading, referencesFailed,
            currentPlaylistId, onReferencesRetry, colors) { id -> onConditionChange(condition.copy(value = id)) }
        return
    }
    if (input == SmartPlaylistOperandInput.None) {
        Text(stringResource(Res.string.smart_playlist_presence_no_value), color = colors.secondaryText, fontSize = 11.sp)
        return
    }

    val libraries = LocalSmartPlaylistLibraries.current
    if (input == SmartPlaylistOperandInput.Library && libraries.isNotEmpty()) {
        SmartPlaylistDropdown(label = condition.valueLabel(),
            value = smartPlaylistLibraryName(condition.value, libraries), colors = colors,
            options = libraries.map { it.name to it.id },
            onSelected = { id -> onConditionChange(condition.copy(value = id)) })
        return
    }

    if (input == SmartPlaylistOperandInput.Genre) {
        SmartPlaylistGenreTypeahead(
            value = condition.value,
            onValueChange = { value ->
                onConditionChange(condition.copy(value = value, genreSelection = null))
            },
            onGenreSelected = { genre ->
                onConditionChange(
                    condition.copy(
                        value = genreDisplayTitle(genre.canonicalName),
                        genreSelection = SmartPlaylistGenreSelection(
                            canonicalName = genre.canonicalName,
                            libraryGenreNames = genre.libraryGenreNames,
                        ),
                    ),
                )
            },
            label = condition.valueLabel(),
            colors = colors,
            genres = genreCatalog,
        )
        condition.genreSelection?.let { selection ->
            val providerNames = selection.libraryGenreNames
            Text(
                when (providerNames.size) {
                    0 -> stringResource(Res.string.smart_playlist_genre_not_in_library, genreDisplayTitle(selection.canonicalName))
                    1 -> stringResource(Res.string.smart_playlist_genre_matches_tag, providerNames.single())
                    else -> stringResource(Res.string.smart_playlist_genre_matches_tags, providerNames.joinToString(", "))
                },
                color = colors.secondaryText,
                fontSize = 11.sp,
            )
        }
    } else {
        SmartPlaylistTypedOperand(
            input = if (input == SmartPlaylistOperandInput.Library) SmartPlaylistOperandInput.Number(decimal = false) else input,
            value = condition.value,
            onValueChange = { value -> onConditionChange(condition.copy(value = value)) },
            label = condition.valueLabel(),
            colors = colors,
        )
    }
}

/** Renders one operand from the shared operand policy; raw text always stays editable. */
@Composable
internal fun SmartPlaylistTypedOperand(
    input: SmartPlaylistOperandInput,
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    colors: NaviampColors,
) {
    when (input) {
        // A value outside the choices stays visible with its inline error until a choice replaces it.
        is SmartPlaylistOperandInput.Choice -> SmartPlaylistDropdown(
            label = label,
            value = input.selected(value)?.let { smartPlaylistChoiceLabel(it) } ?: value.ifBlank { stringResource(Res.string.common_choose) },
            colors = colors,
            options = input.choices.map { smartPlaylistChoiceLabel(it) to it.value },
            onSelected = onValueChange,
        )
        SmartPlaylistOperandInput.CalendarDate ->
            SmartPlaylistOperandField(calendarDate = true, value = value, onValueChange = onValueChange, label = label, colors = colors)
        is SmartPlaylistOperandInput.RelativeDays -> SmartPlaylistOperandField(
            calendarDate = false, value = value, onValueChange = onValueChange, label = label, colors = colors,
            relativeDays = true, dayPresets = input.presets,
        )
        is SmartPlaylistOperandInput.Number -> SmartPlaylistOperandField(
            calendarDate = false, value = value, onValueChange = onValueChange, label = label, colors = colors, number = input,
        )
        else -> SmartPlaylistOperandField(calendarDate = false, value = value, onValueChange = onValueChange, label = label, colors = colors)
    }
}

@Composable
private fun smartPlaylistChoiceLabel(choice: SmartPlaylistValueChoice): String = when (choice.label) {
    SmartPlaylistChoiceLabel.True -> stringResource(Res.string.smart_playlist_value_true)
    SmartPlaylistChoiceLabel.False -> stringResource(Res.string.smart_playlist_value_false)
    SmartPlaylistChoiceLabel.Unrated -> stringResource(Res.string.smart_playlist_rating_unrated)
    SmartPlaylistChoiceLabel.Stars -> if (choice.count == 1) stringResource(Res.string.smart_playlist_rating_one)
        else stringResource(Res.string.smart_playlist_rating_many, choice.count)
    SmartPlaylistChoiceLabel.Explicit -> stringResource(Res.string.smart_playlist_explicit_explicit)
    SmartPlaylistChoiceLabel.Clean -> stringResource(Res.string.smart_playlist_explicit_clean)
    SmartPlaylistChoiceLabel.NotSpecified -> stringResource(Res.string.smart_playlist_explicit_not_specified)
}

@Composable
private fun SmartPlaylistGenreTypeahead(
    value: String,
    onValueChange: (String) -> Unit,
    onGenreSelected: (SmartPlaylistGenreOption) -> Unit,
    label: String,
    colors: NaviampColors,
    genres: List<SmartPlaylistGenreOption>,
) {
    var expanded by remember { mutableStateOf(false) }
    val suggestions = smartPlaylistGenreSuggestions(value, genres)
    Box(modifier = Modifier.fillMaxWidth()) {
        SmartPlaylistOutlinedTextField(
            colors = colors,
            value = value,
            onValueChange = {
                onValueChange(it)
                expanded = it.isNotBlank()
            },
            label = label,
            singleLine = true,
            textStyle = TextStyle(fontSize = 13.sp).withNaviampFont(),
            modifier = Modifier
                .fillMaxWidth()
                .testTag(SmartPlaylistGenreValueTestTag)
                .naviampTextInputFocus()
                .onFocusChanged { focus ->
                    if (focus.isFocused && value.isNotBlank()) expanded = true
                },
        )
        NaviampDropdownMenu(
            expanded = expanded && value.isNotBlank(),
            onDismissRequest = { expanded = false },
            containerColor = colors.controlSurface,
            properties = PopupProperties(focusable = false),
            modifier = Modifier.heightIn(max = 280.dp),
        ) {
            NaviampPopupPresence()
            if (suggestions.isEmpty()) {
                DropdownMenuItem(
                    text = { Text(stringResource(Res.string.smart_playlist_no_matches), color = colors.secondaryText) },
                    onClick = {},
                    enabled = false,
                )
            }
            suggestions.forEach { genre ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(genreDisplayTitle(genre.canonicalName), color = colors.primaryText)
                            Text(
                                genre.trackCount?.let { count ->
                                    pluralStringResource(Res.plurals.tv_track_count, count, count)
                                } ?: stringResource(Res.string.smart_playlist_not_in_library),
                                color = colors.secondaryText,
                                fontSize = 11.sp,
                            )
                        }
                    },
                    onClick = {
                        onGenreSelected(genre)
                        expanded = false
                    },
                )
            }
        }
    }
}

/** Track count and percent limits are whole numbers. */
internal val SmartPlaylistLimitKeyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number)

@Composable
private fun SmartPlaylistTextField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
    colors: NaviampColors,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    SmartPlaylistOutlinedTextField(
        colors = colors,
        value = value,
        onValueChange = onValueChange,
        label = label,
        singleLine = true,
        keyboardOptions = keyboardOptions,
        textStyle = TextStyle(fontSize = 13.sp).withNaviampFont(),
        modifier = Modifier.fillMaxWidth().naviampTextInputFocus(),
    )
}

@Composable
internal fun <T> SmartPlaylistDropdown(
    label: String,
    value: String,
    colors: NaviampColors,
    options: List<Pair<String, T>>,
    onSelected: (T) -> Unit,
    searchable: Boolean = false,
) {
    SmartPlaylistSearchableDropdown(
        label = label,
        value = value,
        colors = colors,
        sections = { query ->
            listOf(SmartPlaylistDropdownSection(null, options.filter { (optionLabel, _) ->
                query.isBlank() || optionLabel.contains(query, ignoreCase = true)
            }))
        },
        emptyText = stringResource(Res.string.smart_playlist_no_matches),
        selected = options.firstOrNull { it.first == value }?.second,
        onSelected = onSelected,
        searchable = searchable,
    )
}

internal data class SmartPlaylistDropdownSection<T>(val header: String?, val options: List<Pair<String, T>>)

/** Searchable field picker; categories and ranking come from the shared field search policy. */
@Composable
internal fun SmartPlaylistFieldDropdown(
    label: String,
    selected: SmartPlaylistFieldOption,
    fields: List<SmartPlaylistFieldOption>,
    commonFields: List<String>,
    colors: NaviampColors,
    onSelected: (SmartPlaylistFieldOption) -> Unit,
) {
    val labels = fields.associateWith { smartPlaylistFieldLabel(it) }
    val headers = SmartPlaylistFieldCategory.entries.associateWith { smartPlaylistFieldCategoryLabel(it) }
    SmartPlaylistSearchableDropdown(
        label = label,
        value = labels[selected] ?: smartPlaylistFieldLabel(selected),
        colors = colors,
        sections = { query ->
            smartPlaylistFieldChoices(fields, query, commonFields) { labels.getValue(it) }.map { group ->
                SmartPlaylistDropdownSection(headers.getValue(group.category), group.fields.map { labels.getValue(it) to it })
            }
        },
        emptyText = stringResource(Res.string.smart_playlist_field_no_matches),
        selected = selected,
        onSelected = onSelected,
        searchable = true,
    )
}

@Composable
private fun smartPlaylistFieldCategoryLabel(category: SmartPlaylistFieldCategory): String = stringResource(
    when (category) {
        SmartPlaylistFieldCategory.Common -> Res.string.smart_playlist_field_category_common
        SmartPlaylistFieldCategory.Track -> Res.string.smart_playlist_field_category_track
        SmartPlaylistFieldCategory.AlbumAndArtist -> Res.string.smart_playlist_field_category_album_artist
        SmartPlaylistFieldCategory.Activity -> Res.string.smart_playlist_field_category_activity
        SmartPlaylistFieldCategory.Dates -> Res.string.smart_playlist_field_category_dates
        SmartPlaylistFieldCategory.AudioAndFile -> Res.string.smart_playlist_field_category_audio_file
        SmartPlaylistFieldCategory.Identifiers -> Res.string.smart_playlist_field_category_identifiers
        SmartPlaylistFieldCategory.Other -> Res.string.smart_playlist_field_category_other
    },
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun <T> SmartPlaylistSearchableDropdown(
    label: String,
    value: String,
    colors: NaviampColors,
    sections: (String) -> List<SmartPlaylistDropdownSection<T>>,
    emptyText: String,
    selected: T?,
    onSelected: (T) -> Unit,
    searchable: Boolean,
) {
    var expanded by remember { mutableStateOf(false) }
    var query by remember(value) { mutableStateOf(value) }
    val normalizedQuery = query.trim().takeUnless { it.equals(value, ignoreCase = true) }.orEmpty()
    val visibleSections = sections(normalizedQuery).filter { it.options.isNotEmpty() }
    val visibleOptions = visibleSections.flatMap { it.options }
    // A searchable field keeps focus, so keyboard and D-pad move a highlighted option instead of focus.
    var highlighted by remember(expanded, normalizedQuery) {
        mutableStateOf(
            if (!searchable) -1
            else if (normalizedQuery.isEmpty()) visibleOptions.indexOfFirst { it.second == selected }
            else if (visibleOptions.isEmpty()) -1 else 0,
        )
    }
    // Keep the anchor gesture alive across focus/preview recompositions during a held press.
    val changeExpanded = remember(value) {
        { requested: Boolean ->
            expanded = requested
            if (!requested) query = value
        }
    }
    val choose: (Pair<String, T>) -> Unit = { (optionLabel, optionValue) ->
        expanded = false
        query = optionLabel
        onSelected(optionValue)
    }
    // Open on completed anchor activation, rather than text-input focus during mouse press.
    ExposedDropdownMenuBox(
        expanded = expanded,
        onExpandedChange = changeExpanded,
        modifier = Modifier.fillMaxWidth(),
    ) {
        // Only searchable pickers take text; fixed choices are read-only so no soft keyboard opens.
        val anchor = if (searchable) {
            Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryEditable).naviampTextInputFocus()
        } else {
            Modifier.menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
        }
        SmartPlaylistOutlinedTextField(
            colors = colors,
            value = if (expanded && searchable) query else value,
            onValueChange = {
                query = it
                expanded = true
            },
            label = label,
            readOnly = !searchable,
            singleLine = true,
            textStyle = TextStyle(fontSize = 13.sp).withNaviampFont(),
            modifier = Modifier
                .fillMaxWidth()
                .then(anchor)
                .onPreviewKeyEvent { event ->
                    if (event.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    if (!expanded) {
                        return@onPreviewKeyEvent if (!searchable && event.key in SmartPlaylistSelectorOpenKeys) {
                            expanded = true
                            true
                        } else false
                    }
                    when (event.key) {
                        Key.Escape -> {
                            expanded = false
                            query = value
                            true
                        }
                        Key.DirectionDown -> {
                            if (searchable && visibleOptions.isNotEmpty()) highlighted = (highlighted + 1).mod(visibleOptions.size)
                            searchable
                        }
                        Key.DirectionUp -> {
                            if (searchable && visibleOptions.isNotEmpty()) {
                                highlighted = if (highlighted <= 0) visibleOptions.lastIndex else highlighted - 1
                            }
                            searchable
                        }
                        Key.Enter, Key.NumPadEnter, Key.DirectionCenter ->
                            visibleOptions.getOrNull(highlighted)?.takeIf { searchable }?.let { choose(it); true } ?: false
                        else -> false
                    }
                },
        )
        NaviampDropdownMenu(
            expanded = expanded,
            onDismissRequest = {
                expanded = false
                query = value
            },
            containerColor = colors.controlSurface,
            // A fixed list takes focus so keyboard and D-pad move through its items.
            properties = PopupProperties(focusable = !searchable),
            modifier = Modifier.heightIn(max = 280.dp),
        ) {
            NaviampPopupPresence()
            if (visibleOptions.isEmpty()) {
                DropdownMenuItem(
                    text = { Text(emptyText, color = colors.secondaryText) },
                    onClick = {},
                    enabled = false,
                    modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                )
            }
            var index = 0
            visibleSections.forEach { section ->
                section.header?.let { header ->
                    Text(
                        header,
                        color = colors.secondaryText,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp).semantics { heading() },
                    )
                }
                section.options.forEach { option ->
                    SmartPlaylistDropdownOption(option.first, option.second == selected, index == highlighted, colors) {
                        choose(option)
                    }
                    index++
                }
            }
        }
    }
}

private val SmartPlaylistSelectorOpenKeys = setOf(Key.Enter, Key.NumPadEnter, Key.DirectionCenter, Key.Spacebar)

@Composable
private fun SmartPlaylistDropdownOption(
    label: String,
    isSelected: Boolean,
    isHighlighted: Boolean,
    colors: NaviampColors,
    onClick: () -> Unit,
) {
    val bringIntoView = remember { BringIntoViewRequester() }
    LaunchedEffect(isHighlighted) { if (isHighlighted) bringIntoView.bringIntoView() }
    DropdownMenuItem(
        text = {
            Text(
                label,
                color = colors.primaryText,
                fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
            )
        },
        trailingIcon = if (isSelected) {
            { Icon(NaviampIcons.Check, contentDescription = null, tint = colors.accent) }
        } else null,
        onClick = onClick,
        modifier = Modifier
            .bringIntoViewRequester(bringIntoView)
            .background(if (isHighlighted) colors.accent.copy(alpha = 0.18f) else Color.Transparent)
            .semantics { selected = isSelected },
    )
}

@Composable
internal fun smartPlaylistFieldLabel(option: SmartPlaylistFieldOption): String = when (option.field) {
    SmartPlaylistFields.AlbumDateAdded -> stringResource(Res.string.smart_playlist_field_album_date_added)
    SmartPlaylistFields.AlbumDateModified -> stringResource(Res.string.smart_playlist_field_album_date_modified)
    SmartPlaylistFields.AlbumDuration -> stringResource(Res.string.smart_playlist_field_album_duration)
    SmartPlaylistFields.AlbumSongCount -> stringResource(Res.string.smart_playlist_field_album_song_count)
    SmartPlaylistFields.AlbumSize -> stringResource(Res.string.smart_playlist_field_album_size)
    else -> option.label
}

internal fun Throwable.requiresSmartPlaylistPassword(): Boolean {
    val message = message.orEmpty()
    return message.contains("HTTP 401", ignoreCase = true) ||
        (
            message.contains("password", ignoreCase = true) &&
                message.contains("smart playlist", ignoreCase = true)
            )
}

/** Stands in for the playlist name in a template resolved during composition. */
private const val SmartPlaylistNamePlaceholder = "{smart-playlist-name}"
