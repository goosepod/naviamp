package app.naviamp.storage

import app.naviamp.domain.cache.MediaSourceRepository
import app.naviamp.domain.cache.ObjectByteStore
import java.io.File
import java.util.zip.ZipFile
import kotlin.coroutines.Continuation
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Repository functions that can still run database work on the caller's thread. New ones must be `suspend` and use
 * [NaviampStorageExecutor]. Each stage of the storage redesign (#946) removes its group; stage 6 empties the list.
 */
class SynchronousStorageFunctionsTest {
    @Test
    fun noSynchronousStorageFunctionIsAdded() {
        val synchronous = (repositoryInterfaces() + ObjectByteStore::class.java)
            .flatMap { it.methods.asList() }
            .distinct()
            // Synthetic methods are what the compiler generates for default arguments.
            .filter { !it.isSynthetic && Continuation::class.java !in it.parameterTypes }
            .map { "${it.declaringClass.simpleName}.${it.name.substringBefore('-')}" }
            .minus(propertyGetters)

        assertEquals(synchronousFunctions.sorted().joinToString("\n"), synchronous.sorted().joinToString("\n"))
    }

    /** Every repository interface in CacheRepositories.kt, so a new interface is checked too. */
    private fun repositoryInterfaces(): List<Class<*>> {
        val sample = MediaSourceRepository::class.java
        val folder = sample.packageName.replace('.', '/') + "/"
        val classes = File(sample.protectionDomain.codeSource.location.toURI())
        val names = if (classes.isDirectory) {
            classes.resolve(folder).list().orEmpty().map { folder + it }
        } else {
            ZipFile(classes).use { zip -> zip.entries().asSequence().map { it.name }.toList() }
        }
        return names
            .filter { it.startsWith(folder) && it.endsWith("Repository.class") }
            .filter { name ->
                // The compiler stores the source file's name in the class.
                val bytes = sample.classLoader.getResourceAsStream(name)!!.use { it.readBytes() }
                "CacheRepositories.kt" in bytes.toString(Charsets.ISO_8859_1)
            }
            .map { Class.forName(it.removeSuffix(".class").replace('/', '.')) }
            .filter { it.isInterface }
    }
}

/** Java cannot tell a property from a function named `get...`, so the properties are named here. */
private val propertyGetters = setOf(
    "LocalLibraryIndexRepository.getAlbumCatalog",
    "LyricsSidecarRepository.getOnlineProviders",
)

private val synchronousFunctions = listOf(
    // Stage 2: library index
    "ArtistPopularTracksRepository.artistPopularTracks",
    "ArtistPopularTracksRepository.replaceArtistPopularTracks",
    "LocalLibraryIndexRepository.artistDiscographyAppearances",
    "LocalLibraryIndexRepository.clearLibraryData",
    "LocalLibraryIndexRepository.genreOntologyNames",
    "LocalLibraryIndexRepository.libraryAlbumYears",
    "LocalLibraryIndexRepository.libraryGenreInventory",
    "LocalLibraryIndexRepository.libraryGenreOntologyProjection",
    "LocalLibraryIndexRepository.libraryIndexStats",
    "LocalLibraryIndexRepository.librarySnapshot",
    "LocalLibraryIndexRepository.libraryTracksForAlbum",
    "LocalLibraryIndexRepository.libraryTracksForAlbumTitle",
    "LocalLibraryIndexRepository.libraryTracksForArtist",
    "LocalLibraryIndexRepository.libraryTracksForArtistName",
    "LocalLibraryIndexRepository.libraryTracksForSmartPlaylistPreview",
    "LocalLibraryIndexRepository.markLibraryScanChecked",
    "LocalLibraryIndexRepository.markLibrarySyncCompleted",
    "LocalLibraryIndexRepository.markLibrarySyncStarted",
    "LocalLibraryIndexRepository.pruneLibraryTracks",
    "LocalLibraryIndexRepository.randomLibraryTrackForAlbum",
    "LocalLibraryIndexRepository.randomLibraryTrackForArtist",
    "LocalLibraryIndexRepository.recentlyPlayedLibraryTracks",
    "LocalLibraryIndexRepository.recordLibraryTrackPlayed",
    "LocalLibraryIndexRepository.relatedLibraryTracks",
    "LocalLibraryIndexRepository.replaceLibraryArtists",
    "LocalLibraryIndexRepository.replaceLibraryGenreInventory",
    "LocalLibraryIndexRepository.searchLibrary",
    "LocalLibraryIndexRepository.smartPlaylistGenreCatalog",
    "LocalLibraryIndexRepository.upsertLibraryAlbums",
    "LocalLibraryIndexRepository.upsertLibraryArtists",
    "LocalLibraryIndexRepository.upsertLibraryTracks",
    "TrackMetadataRepository.updateTrack",
    // Stage 3: favorite artist activity
    "FavoriteArtistActivityRepository.favoriteArtistRadioLastPlayed",
    "FavoriteArtistActivityRepository.locallyKnownFavoriteArtists",
    "FavoriteArtistActivityRepository.reconcileFavoriteArtists",
    "FavoriteArtistActivityRepository.recordArtistRadioPlayed",
    "FavoriteArtistActivityRepository.recordTrackArtistRadioPlayedIfFavorite",
    "FavoriteArtistActivityRepository.setArtistFavoriteActivity",
    // Stage 4: downloads
    "DownloadRepository.downloadedAudioBytes",
    "DownloadRepository.downloadedTracks",
    "DownloadRepository.removeDownloadedAudio",
    "DownloadRepository.removeDownloadedAudio",
    // Stage 5: playback session
    "PlaybackSessionRepository.loadPlaybackSession",
    "PlaybackSessionRepository.performanceSnapshot",
    "PlaybackSessionRepository.savePlaybackSession",
    // Stage 6: saved servers, responses, history, lyrics offsets, caches and maintenance
    "AudioCacheRepository.cachedAudioMetadata",
    "AudioCacheRepository.cachedAudioReader",
    "AudioCacheRepository.updateAudioCacheLimit",
    "CacheMaintenanceRepository.clearAll",
    "CacheMaintenanceRepository.clearCacheData",
    "CacheMaintenanceRepository.clearDownloadData",
    "CacheMaintenanceRepository.clearProviderData",
    "CacheMaintenanceRepository.stats",
    "LocalLibraryIndexRepository.mediaSource",
    "LyricsOffsetRepository.lyricsOffsetMillis",
    "LyricsOffsetRepository.saveLyricsOffsetMillis",
    "MediaSourceRepository.latestMediaSource",
    "MediaSourceRepository.mediaSource",
    "MediaSourceRepository.mediaSources",
    "MediaSourceRepository.updateAurralCompanion",
    "PlaybackHistoryRepository.playbackHistory",
    "PlaybackHistoryRepository.recordPlaybackHistory",
    "ProviderIdentityMigrationRepository.migrateProviderIdentities",
    "ProviderIdentityMigrationRepository.providerIdentityProbeState",
    "ProviderIdentityMigrationRepository.providerIdentityVersion",
    "ProviderIdentityMigrationRepository.recordProviderIdentityProbeState",
    "ProviderMediaSourceRepository.upsertProviderMediaSource",
    "ProviderResponseCacheRepository.cachedExternalResponse",
    "ProviderResponseCacheRepository.cachedProviderPayload",
    "ProviderResponseCacheRepository.invalidateProviderResponse",
    "ProviderResponseCacheRepository.invalidateProviderResponses",
    "ProviderResponseCacheRepository.storeExternalResponse",
    "ProviderResponseCacheRepository.storeProviderPayload",
    "ProviderResponseCacheRepository.updateProviderPayloads",
    "SidecarStatusRepository.recordSidecarStatus",
)
