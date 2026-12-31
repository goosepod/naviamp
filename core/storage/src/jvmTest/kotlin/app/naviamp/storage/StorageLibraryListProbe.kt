package app.naviamp.storage

import app.naviamp.domain.Album
import app.naviamp.domain.AlbumId
import app.naviamp.domain.Artist
import app.naviamp.domain.ArtistId
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.library.FavoriteKind
import app.naviamp.domain.library.LibraryListKind
import app.naviamp.domain.library.LibraryListScope
import app.naviamp.domain.library.LibraryListState
import app.naviamp.domain.library.ServerHeart
import app.naviamp.domain.settings.LibraryAlbumSortOrder
import kotlin.test.assertEquals
import kotlinx.coroutines.runBlocking

/**
 * Fills an empty database with the saved lists of a large library and measures that. Like [measureLibraryListReads] it
 * uses only the app's own stores, so both also run on Android, with that app's driver.
 */
internal fun measureLibraryListRefreshes(repositories: StorageCoreRepositoryCatalog) {
    val lists = repositories.libraryLists
    val sourceId = repositories.mediaSources.upsertProviderMediaSource(
        ProviderMediaSourceConnection("Large", "https://large.example.test", "listener", "token", "salt"),
        cacheNamespace = "large", providerId = "navidrome",
    ).id
    val albumList = LibraryListScope(sourceId, LibraryListKind.Albums, "folders")
    val artistList = LibraryListScope(sourceId, LibraryListKind.Artists, "folders")
    val albums = List(ListedAlbums) {
        Album(
            // Spread over the alphabet and the dates, as neither is the order in which a server sends them.
            AlbumId("album-$it"), "${'A' + it % 26} album title $it", "Artist ${it % 3_000}", "cover-$it",
            "20${10 + it % 16}-0${1 + it % 9}-1${it % 10}T12:00:00Z", releaseYear = 1960 + it % 60, playCount = it % 50,
        )
    }
    val artists = List(ListedArtists) { Artist(ArtistId("artist-$it"), "${'A' + it % 26} artist name $it") }

    fun refreshAlbums() = milliseconds {
        runBlocking {
            lists.beginRefresh(albumList)
            albums.chunked(200).forEach { lists.saveAlbums(albumList, it) }
            lists.finishRefresh(albumList, albums.mapTo(hashSetOf()) { it.id.value }, LibraryListState(albums.size, 1, null))
        }
    }
    fun refreshArtists() = milliseconds {
        runBlocking {
            lists.beginRefresh(artistList)
            artists.chunked(200).forEach { lists.saveArtists(artistList, it) }
            lists.finishRefresh(artistList, artists.mapTo(hashSetOf()) { it.id.value }, LibraryListState(artists.size, 1, null))
        }
    }
    report("save 15,000 albums for the first time", listOf(refreshAlbums()))
    report("refresh them, nothing changed", List(4) { refreshAlbums() }.drop(1))
    report("save 100,000 artists for the first time", listOf(refreshArtists()))
    report("refresh them, nothing changed", List(4) { refreshArtists() }.drop(1))
    runBlocking {
        val hearts = albums.filterIndexed { index, _ -> index % 10 == 0 }.map { ServerHeart(it.id.value, "2026-01-01T00:00:00Z") }
        repositories.favorites.saveServerHearts(sourceId, FavoriteKind.Album, "folders", hearts, 1)
    }
}

/** Measures the pages in the database that [measureLibraryListRefreshes] filled, best after opening it again. */
internal fun measureLibraryListReads(repositories: StorageCoreRepositoryCatalog) {
    val lists = repositories.libraryLists
    val sourceId = repositories.mediaSources.latestMediaSource()!!.id
    val albumList = LibraryListScope(sourceId, LibraryListKind.Albums, "folders")
    val artistList = LibraryListScope(sourceId, LibraryListKind.Artists, "folders")

    // The offsets differ, so no page is measured twice.
    LibraryAlbumSortOrder.entries.forEach { order ->
        fun page(offset: Int) = runBlocking { assertEquals(100, lists.albums(albumList, order, offset, 100).items.size) }
        report("first page of the albums by $order", samples { page(it) })
        report("last page of the albums by $order", samples { page(ListedAlbums - 100 - it) })
    }
    fun artistPage(offset: Int) = runBlocking { assertEquals(100, lists.artists(artistList, offset, 100).items.size) }
    report("first page of the artists", samples { artistPage(it) })
    report("last page of the artists", samples { artistPage(ListedArtists - 100 - it) })
    report("position of the last letter, albums", samples { runBlocking { lists.positionOfLetter(albumList, 'Z') } })
    report("position of the last letter, artists", samples { runBlocking { lists.positionOfLetter(artistList, 'Z') } })
    report("position of one of the last artists", samples {
        runBlocking { lists.positionOf(artistList, LibraryAlbumSortOrder.Title, "artist-${ListedArtists / 26 * 26 - 1 - it * 26}") }
    })
}

private const val ListedAlbums = 15_000
private const val ListedArtists = 100_000
