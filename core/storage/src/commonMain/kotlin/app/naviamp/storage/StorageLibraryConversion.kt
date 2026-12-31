package app.naviamp.storage

import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.library.LibraryListScope
import app.naviamp.domain.library.libraryCatalogKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json

/**
 * Moves what versions before `favorite_item` and the list columns saved into them: first the hearts of every server,
 * then its album and artist lists. The upgrade that made those tables noted in `storage_conversion` for which servers.
 *
 * Whoever comes first does the work, a waiting call or [run]; the others wait for it. A stop leaves complete hearts or
 * none, and no list that looks complete but is not; the next caller continues. After a failure waiting calls go on with
 * what is there, and the next start of the app tries again.
 */
class StorageLibraryConversion(
    private val queries: NaviampStorageQueries,
    private val executor: NaviampStorageExecutor,
    private val lists: StorageLibraryListStore,
    private val nowEpochMillis: () -> Long,
) {
    private val hearts = OncePerStart {
        forEachServer(HeartConversionName) { sourceId ->
            // Reading them takes long, so nobody has to wait for that.
            val copies = executor.read { queries.readCopiedHearts(sourceId) }
            change { queries.saveCopiedHearts(sourceId, copies, nowEpochMillis()) }
        }
    }
    private val libraryLists = OncePerStart {
        // They are read from the album list too, which goes once it is converted.
        hearts.failure()
        forEachServer(ListConversionName, ::convertLists)
    }

    /** Returns when everything is converted. Throws what stopped the conversion of a server, whoever began it. */
    suspend fun run() {
        val failures = listOfNotNull(hearts.failure(), libraryLists.failure())
        failures.firstOrNull()?.let { throw it }
    }

    suspend fun awaitHearts() {
        hearts.failure()
    }

    suspend fun awaitLists() {
        libraryLists.failure()
    }

    /** One server's failure does not keep the others from being converted. */
    private suspend fun forEachServer(conversion: String, convert: suspend (sourceId: String) -> Unit) {
        var failure: Throwable? = null
        executor.read { queries.selectServersToConvert(conversion).executeAsList() }.forEach { sourceId ->
            try {
                convert(sourceId)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: Throwable) {
                if (failure == null) failure = problem
            }
        }
        failure?.let { throw it }
    }

    private suspend fun convertLists(sourceId: String) {
        // Without them the album list is still needed. Why they are missing is reported already.
        if (executor.read { queries.selectStorageConversion(HeartConversionName, sourceId).executeAsOneOrNull()?.state } != DoneState) return
        convertAlbums(sourceId)
        convertArtists(sourceId)
        change { queries.updateStorageConversion(DoneState, null, nowEpochMillis(), ListConversionName, sourceId) }
    }

    /** The list of other folders than the selected ones is not shown any more, so it only goes. */
    private suspend fun convertAlbums(sourceId: String) {
        val saved = executor.read {
            scopeOf(sourceId, LibraryListKind.Albums)?.let { scope -> queries.readAlbumCatalog(sourceId, scope.catalogKey)?.let { scope to it } }
        }
        val begun = saved != null && change {
            val (scope, list) = saved
            // It may have been cleared, or the folders changed, since it was read.
            scopeOf(sourceId, LibraryListKind.Albums) == scope &&
                queries.selectAlbumCatalogSnapshots(sourceId).executeAsList()
                    .any { it.catalog_key == scope.catalogKey && it.refreshed_at_epoch_millis == list.refreshedAtEpochMillis } &&
                begin(scope)
        }
        if (saved != null && begun) saved.second.albums.chunked(RowsPerQuery).forEach { lists.saveAlbums(saved.first, it) }
        change {
            if (saved != null && begun) lists.finish(saved.first, saved.second.refreshedAtEpochMillis, scanSignature = null)
            queries.clearAlbumCatalogSnapshotsForSource(sourceId)
        }
    }

    /** They were saved without their folders, and shown for whichever were selected. */
    private suspend fun convertArtists(sourceId: String) {
        val saved = change {
            val scope = scopeOf(sourceId, LibraryListKind.Artists)
            val savedAt = queries.oldestLibraryArtistTime(sourceId).executeAsOne().MIN
            if (scope == null || savedAt == null || !begin(scope)) null
            else SavedArtists(scope, savedAt, queries.selectLibraryArtistIds(sourceId).executeAsList())
        } ?: return
        saved.ids.chunked(RowsPerQuery).forEach { lists.takeSavedArtistsIntoList(saved.scope, it) }
        change { lists.finish(saved.scope, saved.savedAtEpochMillis, scanSignature = null) }
    }

    private class SavedArtists(val scope: LibraryListScope, val savedAtEpochMillis: Long, val ids: List<String>)

    /**
     * Begins the list, or begins it over when an earlier try stopped in it. Returns false when the list belongs to a
     * refresh, which can only have begun after an earlier try had failed. Call in a transaction that has the write lock.
     */
    private fun begin(scope: LibraryListScope): Boolean {
        val mark = "${scope.kind.stored}:${scope.catalogKey}"
        val list = queries.selectLibraryCatalogState(scope.sourceId, scope.kind.stored).executeAsOneOrNull()
        if (list?.catalog_key == scope.catalogKey) {
            val begunHere = queries.selectStorageConversion(ListConversionName, scope.sourceId).executeAsOneOrNull()?.cursor == mark
            if (!begunHere || list.refreshed_at_epoch_millis != null) return false
        }
        lists.begin(scope, startOver = true)
        queries.updateStorageConversion(StartedState, mark, nowEpochMillis(), ListConversionName, scope.sourceId)
        return true
    }

    /** Null when the server is deleted. */
    private fun scopeOf(sourceId: String, kind: LibraryListKind): LibraryListScope? =
        queries.selectLibraryScopeOfSource(sourceId).executeAsOneOrNull()?.let { source ->
            val folders = savedMusicFolderIds(source.selected_music_folder_ids_json, Json)
            LibraryListScope(sourceId, kind, libraryCatalogKey(source.provider_id, source.cache_namespace, folders))
        }

    private suspend fun <T> change(work: () -> T): T = executor.write {
        retryingInterrupted {
            queries.transactionWithResult {
                queries.takeWriteLock()
                work()
            }
        }
    }
}

/** Runs [work] to its end once, in whichever caller comes first. If that one is cancelled, the next continues. */
private class OncePerStart(private val work: suspend () -> Unit) {
    private val mutex = Mutex()
    private var hasEnded = false
    private var failure: Throwable? = null

    /** Returns when the work has ended, with what it failed with. */
    suspend fun failure(): Throwable? = mutex.withLock {
        if (!hasEnded) {
            try {
                work()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: Throwable) {
                failure = problem
            }
            hasEnded = true
        }
        failure
    }
}

private const val ListConversionName = "library-lists"
private const val StartedState = "started"
