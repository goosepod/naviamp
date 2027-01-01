package app.naviamp.storage

import app.cash.sqldelight.db.QueryResult
import app.cash.sqldelight.db.SqlCursor
import app.cash.sqldelight.db.SqlDriver
import app.cash.sqldelight.db.SqlPreparedStatement
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import app.naviamp.domain.cache.ProviderMediaSourceConnection
import app.naviamp.domain.cache.ServerDataSummary
import app.naviamp.domain.source.AurralCompanion
import app.naviamp.domain.source.ConnectionTlsSettings
import java.util.Properties
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class StorageServerDataStoreTest {
    @Test fun deletesEveryFolderSelectionOfTheServer() = withServers { fixture ->
        val all = fixture.save("home", folders = emptyList())
        val rock = fixture.save("home", folders = listOf("rock"))
        fixture.cache(all, "/cache/all.flac")
        fixture.download(all, "/downloads/all.flac")
        fixture.download(rock, "/downloads/rock.flac")

        val deleted = fixture.start().deleteServer(rock)

        assertEquals(setOf(all, rock), deleted)
        assertEquals(emptyList(), fixture.sources.mediaSources())
        assertEquals(0L, fixture.count("cached_audio"))
        assertEquals(0L, fixture.count("downloaded_audio"))
        assertEquals(emptySet(), fixture.files)
        assertEquals(emptyList(), fixture.recorded())
    }

    @Test fun leavesOtherServersUntouched() = withServers { fixture ->
        val home = fixture.save("home")
        val otherServer = fixture.save("work")
        val otherAccount = fixture.save("home", username = "guest")
        listOf(home, otherServer, otherAccount).forEach {
            fixture.download(it, "/downloads/$it.flac")
            fixture.unsentChange(it)
        }

        assertEquals(setOf(home), fixture.start().deleteServer(home))

        assertEquals(setOf(otherServer, otherAccount), fixture.sources.mediaSources().map { it.id }.toSet())
        assertEquals(setOf("/downloads/$otherServer.flac", "/downloads/$otherAccount.flac"), fixture.files)
        assertEquals(2L, fixture.count("downloaded_audio"))
        assertEquals(2L, fixture.count("pending_provider_action"))
    }

    @Test fun summaryAddsUpAllFolderSelections() = withServers { fixture ->
        val all = fixture.save("home", folders = emptyList())
        val rock = fixture.save("home", folders = listOf("rock"))
        val other = fixture.save("work")
        fixture.download(all, "/downloads/all.flac", sizeBytes = 10)
        fixture.download(rock, "/downloads/rock.flac", sizeBytes = 5)
        fixture.download(other, "/downloads/other.flac", sizeBytes = 100)
        fixture.unsentChange(all)
        fixture.unsentChange(rock)
        fixture.unsentChange(rock)
        fixture.unsentChange(other)

        assertEquals(ServerDataSummary(2, 15, 3), fixture.start().serverDataSummary(all))
        assertEquals(ServerDataSummary(2, 15, 3), fixture.start().serverDataSummary(rock))
    }

    @Test fun summaryIsNullForAMissingServer() = withServers { fixture ->
        fixture.save("home")

        assertNull(fixture.start().serverDataSummary("gone"))
        assertEquals(emptySet(), fixture.start().deleteServer("gone"))
        assertEquals(1, fixture.sources.mediaSources().size)
    }

    @Test fun aLockedFileIsRetriedLaterAndTheServerIsStillGone() = withServers { fixture ->
        val home = fixture.save("home")
        fixture.cache(home, "/cache/open.flac")
        fixture.download(home, "/downloads/closed.flac")
        fixture.locked += "/cache/open.flac"

        assertEquals(setOf(home), fixture.start().deleteServer(home))

        assertEquals(emptyList(), fixture.sources.mediaSources())
        assertEquals(setOf("/cache/open.flac"), fixture.files)
        assertEquals(listOf("/cache/open.flac"), fixture.recorded())

        fixture.locked.clear()
        fixture.settleAsANewStart()
        assertEquals(emptySet(), fixture.files)
        assertEquals(emptyList(), fixture.recorded())
    }

    /** The download folder may have been changed since the file was saved. */
    @Test fun aFileInAnEarlierFolderIsDeletedIfItsNameIsNaviampsOwn() = withServers { fixture ->
        val home = fixture.save("home")
        val own = "/earlier/0123456789abcdef0123456789abcdef.flac"
        val foreign = "/earlier/Holiday recording.flac"
        val unplugged = "/drive/fedcba9876543210fedcba9876543210.flac"
        listOf(own, foreign, unplugged).forEach { fixture.download(home, it) }
        fixture.outsideCurrentFolder += listOf("/earlier/", "/drive/")
        fixture.unplugged += "/drive/"

        assertEquals(setOf(home), fixture.start().deleteServer(home))

        assertEquals(setOf(foreign, unplugged), fixture.files)
        assertEquals(setOf(foreign, unplugged), fixture.recorded().toSet())

        fixture.unplugged.clear()
        fixture.settleAsANewStart()
        assertEquals(setOf(foreign), fixture.files)
        assertEquals(listOf(foreign), fixture.recorded())
    }

    @Test fun savedServerResponsesGoWithTheirServer() = withServers { fixture ->
        val all = fixture.save("home")
        val rock = fixture.save("home", folders = listOf("rock"))
        val otherAccount = fixture.save("home", username = "guest")
        listOf(all, rock, otherAccount).forEach(fixture::cacheResponse)

        fixture.start().deleteServer(rock)

        assertEquals(1L, fixture.count("cached_response"))
        assertEquals(1L, fixture.count("cached_response WHERE provider_id = (SELECT cache_namespace FROM media_source WHERE id = '$otherAccount')"))
    }

    @Test fun responsesSavedBeforeAnEditGoWithTheServer() = withServers { fixture ->
        fun save(folders: List<String>, id: String?) = fixture.sources.upsertProviderMediaSource(
            ProviderMediaSourceConnection(displayName = "home", baseUrl = "https://home.example.test", username = "listener",
                token = "", salt = "", selectedMusicFolderIds = folders),
            cacheNamespace = "navidrome:https://home.example.test:listener:folders=$folders", providerId = "navidrome", preferredSourceId = id,
        ).id
        val home = save(listOf("rock"), id = null)
        fixture.cacheResponse(home)
        // Choosing other folders keeps the server's row but gives it another namespace.
        assertEquals(home, save(listOf("jazz"), id = home))

        fixture.start().deleteServer(home)

        assertEquals(0L, fixture.count("cached_response"))
    }

    @Test fun aSharedFileStays() = withServers { fixture ->
        val home = fixture.save("home")
        val other = fixture.save("work")
        listOf(home, other).forEach {
            fixture.download(it, "/downloads/shared.flac")
            fixture.cache(it, "/cache/shared.flac")
        }

        fixture.start().deleteServer(home)

        assertEquals(setOf("/downloads/shared.flac", "/cache/shared.flac"), fixture.files)
        assertEquals(1L, fixture.count("downloaded_audio"))
        assertEquals(emptyList(), fixture.recorded())
    }

    @Test fun aDeletionRecordsEveryFileOfTheServerAndNoOther() = withServers { fixture ->
        val all = fixture.save("home", tls = ConnectionTlsSettings(false, Ca, "/home/listener/client.p12"),
            aurral = ConnectionTlsSettings(customCertificatePath = AurralCa))
        val rock = fixture.save("home", folders = listOf("rock"), tls = ConnectionTlsSettings(customCertificatePath = Ca))
        val other = fixture.save("work", tls = ConnectionTlsSettings(customCertificatePath = Client))
        fixture.cache(all, "/cache/all.flac")
        fixture.download(all, "/downloads/all.flac")
        fixture.cache(all, "/both.flac")
        fixture.download(all, "/both.flac")
        fixture.cache(rock, "/cache/rock.flac")
        fixture.download(rock, "/downloads/all.flac")
        fixture.cache(rock, "/cache/it's.flac")
        fixture.cache(rock, "/downloads/other.flac")
        fixture.cache(other, "/cache/other.flac")
        fixture.download(other, "/downloads/other.flac")
        val journal = fixture.journal()
        journal.record("/downloads/all.flac", CacheStoreKind)
        journal.record("/cache/unfinished.flac", CacheStoreKind)
        fixture.now = 7

        val deleted = fixture.sourcesWithCertificates().deleteSources(journal) { listOf(all, rock) }

        fun Collection<Pending_file>.byPath() = sortedBy { it.file_path }
        val recorded = listOf("/cache/all.flac" to CacheStoreKind, "/cache/rock.flac" to CacheStoreKind,
            "/downloads/other.flac" to CacheStoreKind, "/downloads/all.flac" to DownloadStoreKind, "/both.flac" to DownloadStoreKind,
            "/cache/it's.flac" to CacheStoreKind, Ca to CertificateStoreKind, AurralCa to CertificateStoreKind)
            .map { (path, kind) -> Pending_file(path, kind, 7) }
        assertEquals((recorded + Pending_file("/cache/unfinished.flac", CacheStoreKind, 1)).byPath(), fixture.pendingFiles().byPath())
        assertEquals(recorded.map { it.file_path }.sorted(), deleted.files.sorted())
        assertEquals(listOf(all, rock), deleted.sourceIds)
        assertEquals(1L, fixture.count("cached_audio"))
        assertEquals(1L, fixture.count("downloaded_audio"))
    }

    /** The write lock is held all the while, so a server with many files must not need many statements. */
    @Test fun theDeletingWriteNeedsNoMoreStatementsForMoreFiles() {
        fun statements(files: Int): Int {
            var statements = 0
            withServers { fixture ->
                val home = fixture.save("home")
                repeat(files) { fixture.cache(home, "/cache/$it.flac"); fixture.download(home, "/downloads/$it.flac") }
                val counting = FailingDriver(fixture.driver, failAtStatement = 0)

                val queries = NaviampStorageDatabase(counting).naviampStorageQueries
                val deleted = StorageMediaSourceStore(queries, counting, NaviampStorageExecutor(InlineDispatcher), { 1L }).deleteSources(fixture.journal(queries)) { listOf(home) }

                assertEquals(2 * files, deleted.files.size)
                assertEquals(2 * files, fixture.recorded().size)
                statements = counting.completed.size + counting.queried.size
            }
            return statements
        }
        assertEquals(statements(files = 1), statements(files = 300))
    }

    /** As with a file recorded on its own: this start leaves it to the next one. */
    @Test fun aKeptFileThatTheDeletionRecordsAgainWaitsForTheNextStart() = withServers { fixture ->
        val home = fixture.save("home")
        fixture.download(home, "/downloads/home.flac")
        fixture.journal().record("/downloads/home.flac", DownloadStoreKind)
        val journal = fixture.journal()

        fixture.sourcesWithCertificates().deleteSources(journal) { listOf(home) }
        journal.settleAll(NaviampStorageExecutor(InlineDispatcher))
        assertEquals(setOf("/downloads/home.flac"), fixture.files)

        fixture.settleAsANewStart()
        assertEquals(emptySet(), fixture.files)
        assertEquals(emptyList(), fixture.recorded())
    }

    /** Whatever step the app closes at, the server is either complete or gone, and the next start leaves no file. */
    @Test fun theNextStartFinishesWhenTheAppClosesPartway() {
        var stop = 1
        var finishedLater = 0
        while (true) {
            var stopped = false
            withServers { fixture ->
                val home = fixture.save("home", tls = ConnectionTlsSettings(customCertificatePath = Ca))
                val downloads = (1..FilesPerWrite + 2).map { "/downloads/$it.flac" }
                downloads.forEach { fixture.download(home, it) }
                fixture.files += Ca
                val paths = downloads + Ca
                val closing = FailingDriver(fixture.driver, stop, onlyInTransaction = false)

                val result = runCatching { fixture.start(closing).deleteServer(home) }

                stopped = closing.completed.size + closing.queried.size == stop - 1
                if (fixture.sources.mediaSources().isEmpty()) {
                    // Deleted: what is still to do with the files is no failure of the deletion.
                    assertEquals(setOf(home), result.getOrThrow(), "stop $stop")
                    assertEquals(fixture.files, fixture.files intersect fixture.recorded().toSet(), "stop $stop")
                    if (fixture.files.isNotEmpty()) finishedLater++
                    fixture.settleAsANewStart()
                    assertEquals(emptySet(), fixture.files, "stop $stop")
                } else {
                    assertTrue(result.isFailure, "stop $stop")
                    assertEquals(paths.toSet(), fixture.files, "stop $stop")
                    assertEquals(downloads.size.toLong(), fixture.count("downloaded_audio"), "stop $stop")
                }
                assertEquals(emptyList(), fixture.recorded(), "stop $stop")
            }
            if (!stopped) break
            stop++
        }
        assertTrue(finishedLater > 0)
    }

    /** Deleting many files must not keep playback waiting for the writer. */
    @Test fun otherSavesGetATurnBetweenTheFiles() = withServers { fixture ->
        val home = fixture.save("home")
        repeat(5 * FilesPerWrite) { fixture.download(home, "/downloads/$it.flac") }
        val writes = CountingDispatcher()

        fixture.start(executor = NaviampStorageExecutor(writes)).deleteServer(home)

        assertEquals(emptySet(), fixture.files)
        assertTrue(writes.dispatched > 5, "${writes.dispatched} writes")
    }

    @Test fun removesUnusedFolderSelectionsAndKeepsTheirOpenFilesForLater() = withServers { fixture ->
        val old = fixture.save("home", folders = listOf("old"), at = 1)
        val withDownloads = fixture.save("home", folders = listOf("downloads"), at = 1)
        val dormant = fixture.save("work", at = 1)
        val current = fixture.save("home", folders = listOf("current"), at = 100)
        listOf(old, withDownloads, dormant, current).forEach { fixture.cache(it, "/cache/$it.flac") }
        fixture.download(withDownloads, "/downloads/kept.flac")
        fixture.locked += "/cache/$old.flac"

        assertEquals(0, fixture.start().pruneUnusedSourceScopes(setOf(old, current), 50, 20))
        assertEquals(1, fixture.start().pruneUnusedSourceScopes(setOf(current), 50, 20))

        assertEquals(setOf(withDownloads, dormant, current), fixture.sources.mediaSources().map { it.id }.toSet())
        assertEquals(listOf("/cache/$old.flac"), fixture.recorded())
        assertEquals(setOf(withDownloads, dormant, current).map { "/cache/$it.flac" }.toSet() +
            setOf("/cache/$old.flac", "/downloads/kept.flac"), fixture.files)
    }

    @Test fun aRefusedDeletionChangesNothing() = withServers { fixture ->
        val home = fixture.save("home")
        fixture.download(home, "/downloads/home.flac")
        fixture.driver.execute(null, "CREATE TRIGGER refuse BEFORE DELETE ON media_source BEGIN SELECT RAISE(ABORT, 'refused'); END", 0)

        assertFailsWith<Exception> { fixture.start().deleteServer(home) }

        assertEquals(listOf(home), fixture.sources.mediaSources().map { it.id })
        assertEquals(setOf("/downloads/home.flac"), fixture.files)
        assertEquals(emptyList(), fixture.recorded())
    }

    @Test fun theImportedCertificatesOfAServerAndItsAurralSetupGoWithIt() = withServers { fixture ->
        fixture.files += listOf(Ca, Client, AurralCa, AurralClient)
        val home = fixture.save("home", tls = ConnectionTlsSettings(customCertificatePath = Ca))
        fixture.save("home", folders = listOf("rock"), tls = ConnectionTlsSettings(clientCertificateKeyStorePath = Client),
            aurral = ConnectionTlsSettings(customCertificatePath = AurralCa, clientCertificateKeyStorePath = AurralClient))

        fixture.start().deleteServer(home)

        assertEquals(emptyList(), fixture.sources.mediaSources())
        assertEquals(emptySet(), fixture.files)
        assertEquals(emptyList(), fixture.recorded())
    }

    @Test fun aCertificateAnotherServerUsesStays() {
        val uses = listOf<(String) -> ConnectionTlsSettings>(
            { ConnectionTlsSettings(customCertificatePath = it) }, { ConnectionTlsSettings(clientCertificateKeyStorePath = it) })
        // The other server may name the same file differently.
        for (path in listOf(Ca, "/data/certificates/../certificates/$CaName", "/earlier-container/certificates/${CaName.uppercase()}")) {
            for (use in uses) for (inAurral in listOf(false, true)) withServers { fixture ->
                fixture.files += Ca
                val home = fixture.save("home", tls = ConnectionTlsSettings(customCertificatePath = Ca))
                val other = if (inAurral) fixture.save("work", aurral = use(path)) else fixture.save("work", tls = use(path))

                fixture.start().deleteServer(home)

                assertEquals(setOf(Ca), fixture.files, "$path $inAurral")
                assertEquals(emptyList(), fixture.recorded(), "$path $inAurral")
                if (path == Ca) {
                    fixture.start().deleteServer(other)
                    assertEquals(emptySet(), fixture.files, "$inAurral")
                }
            }
        }
    }

    /** A path can come from an import or an older version and name the user's own original file. */
    @Test fun aFileNaviampDidNotImportIsNeverTouched() {
        for (path in listOf(
            "/home/listener/client.p12",
            "/home/listener/$CaName",
            "/data/$CaName",
            "/data/certificates/client.p12",
            "/data/certificates/$CaName.pem",
            "/data/certificates/copy-$CaName",
            "/data/certificates/own/$CaName",
            "/data/certificates/../$CaName",
            "/data/certificates/../certificates/$CaName",
            "/data/certificates-old/$CaName",
            "/data/certificates\\$CaName",
            "data/certificates/$CaName",
            CaName,
            // Neither as Naviamp writes it, nor a random UUID.
            "/data/certificates/${CaName.replace('f', 'F')}",
            "/data/certificates/b1c2d3e4-0000-1000-8000-0123456789ab",
            "",
        )) withServers { fixture ->
            fixture.files += path
            val tls = ConnectionTlsSettings(customCertificatePath = path, clientCertificateKeyStorePath = path)
            val home = fixture.save("home", tls = tls, aurral = tls)

            fixture.start().deleteServer(home)

            assertEquals(setOf(path), fixture.files, path)
            assertEquals(emptyList(), fixture.recorded(), path)

            // Not even when it was recorded, as after the installation's folder has moved.
            fixture.record(path)
            fixture.settleAsANewStart()
            assertEquals(setOf(path), fixture.files, path)
            assertEquals(emptyList(), fixture.recorded(), path)
        }
    }

    @Test fun aLinkInTheCertificateFolderStays() = withServers { fixture ->
        fixture.files += Ca
        fixture.links += Ca
        val home = fixture.save("home", tls = ConnectionTlsSettings(customCertificatePath = Ca))

        fixture.start().deleteServer(home)

        assertEquals(setOf(Ca), fixture.files)
        assertEquals(emptyList(), fixture.recorded())
    }

    @Test fun aRemainingAurralSetupThatCannotBeReadKeepsTheCertificates() = withServers { fixture ->
        fixture.files += Ca
        val home = fixture.save("home", tls = ConnectionTlsSettings(customCertificatePath = Ca))
        val other = fixture.save("work")
        fixture.driver.execute(null, "UPDATE media_source SET aurral_companion = 'unreadable' WHERE id = '$other'", 0)

        fixture.start().deleteServer(home)
        assertEquals(setOf(Ca), fixture.files)
        fixture.settleAsANewStart()
        assertEquals(setOf(Ca), fixture.files)
        assertEquals(listOf(Ca), fixture.recorded())

        fixture.start().deleteServer(other)
        fixture.settleAsANewStart()
        assertEquals(emptySet(), fixture.files)
        assertEquals(emptyList(), fixture.recorded())
    }

    @Test fun aCertificateThatCannotBeDeletedGoesAtTheNextStart() = withServers { fixture ->
        fixture.files += listOf(Ca, Client)
        fixture.locked += Ca
        val home = fixture.save("home", tls = ConnectionTlsSettings(false, Ca, Client))

        assertEquals(setOf(home), fixture.start().deleteServer(home))
        assertEquals(setOf(Ca), fixture.files)
        assertEquals(listOf(Ca), fixture.recorded())

        fixture.locked.clear()
        fixture.settleAsANewStart()
        assertEquals(emptySet(), fixture.files)
        assertEquals(emptyList(), fixture.recorded())
    }

    /** An unreadable or disconnected folder looks as if the file were gone. */
    @Test fun aCertificateThatCannotBeLookedForStaysRecorded() {
        val hidings = listOf<(ServerFixture) -> MutableSet<String>>({ it.unplugged }, { it.unreadable })
        for ((index, hiding) in hidings.withIndex()) withServers { fixture ->
            fixture.files += Ca
            val home = fixture.save("home", tls = ConnectionTlsSettings(customCertificatePath = Ca))
            hiding(fixture) += Ca

            fixture.start().deleteServer(home)
            fixture.settleAsANewStart()
            assertEquals(setOf(Ca), fixture.files, "$index")
            assertEquals(listOf(Ca), fixture.recorded(), "$index")

            hiding(fixture).clear()
            fixture.settleAsANewStart()
            assertEquals(emptySet(), fixture.files, "$index")
            assertEquals(emptyList(), fixture.recorded(), "$index")
        }
    }

    @Test fun aDatabaseErrorIsTriedAgainAndNeverCostsTheCertificateOrItsEntry() {
        for (failing in listOf("FROM media_source", "DELETE FROM pending_file")) for (failures in listOf(1, 100)) withServers { fixture ->
            fixture.files += Ca
            fixture.record(Ca)
            var left = failures
            val driver = object : SqlDriver by fixture.driver {
                private fun failIfDue(sql: String) {
                    if (failing in sql && left-- > 0) error("database error")
                }
                override fun execute(identifier: Int?, sql: String, parameters: Int, binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<Long> {
                    failIfDue(sql)
                    return fixture.driver.execute(identifier, sql, parameters, binders)
                }
                override fun <R> executeQuery(identifier: Int?, sql: String, mapper: (SqlCursor) -> QueryResult<R>, parameters: Int,
                    binders: (SqlPreparedStatement.() -> Unit)?): QueryResult<R> {
                    failIfDue(sql)
                    return fixture.driver.executeQuery(identifier, sql, mapper, parameters, binders)
                }
            }

            val result = runCatching { fixture.settleAsANewStart(driver) }

            val lasting = failures > 1
            assertEquals(lasting, result.isFailure, "$failing $failures")
            assertEquals(if (lasting) listOf(Ca) else emptyList(), fixture.recorded(), "$failing $failures")
            if (failing == "FROM media_source") assertEquals(if (lasting) setOf(Ca) else emptySet(), fixture.files, "$failures")
            left = 0
            fixture.settleAsANewStart()
            assertEquals(emptySet(), fixture.files, "$failing $failures")
            assertEquals(emptyList(), fixture.recorded(), "$failing $failures")
        }
    }

    @Test fun aRefusedDeletionKeepsTheCertificates() = withServers { fixture ->
        fixture.files += Ca
        val home = fixture.save("home", tls = ConnectionTlsSettings(customCertificatePath = Ca))
        fixture.driver.execute(null, "CREATE TRIGGER refuse BEFORE DELETE ON media_source BEGIN SELECT RAISE(ABORT, 'refused'); END", 0)

        assertFailsWith<Exception> { fixture.start().deleteServer(home) }

        assertEquals(setOf(Ca), fixture.files)
        assertEquals(emptyList(), fixture.recorded())
    }

    @Test fun removingAnUnusedFolderSelectionKeepsACertificateAnotherOneUses() = withServers { fixture ->
        fixture.files += listOf(Ca, Client)
        fixture.save("home", folders = listOf("old"), at = 1, tls = ConnectionTlsSettings(false, Ca, Client))
        val current = fixture.save("home", folders = listOf("current"), at = 100, tls = ConnectionTlsSettings(customCertificatePath = Ca))

        assertEquals(1, fixture.start().pruneUnusedSourceScopes(setOf(current), 50, 20))

        assertEquals(setOf(Ca), fixture.files)
        assertEquals(emptyList(), fixture.recorded())
    }

    @Test fun aCertificateOfAnOpenFormStaysUntilTheNextStart() {
        for (savedAgain in listOf(false, true)) withServers { fixture ->
            fixture.files += Ca
            val home = fixture.save("home", tls = ConnectionTlsSettings(customCertificatePath = Ca))
            fixture.openForm += Ca

            fixture.start().deleteServer(home)
            assertEquals(setOf(Ca), fixture.files)
            assertEquals(listOf(Ca), fixture.recorded())

            fixture.openForm.clear()
            if (savedAgain) fixture.save("work", tls = ConnectionTlsSettings(customCertificatePath = Ca))
            fixture.settleAsANewStart()
            assertEquals(if (savedAgain) setOf(Ca) else emptySet(), fixture.files)
            assertEquals(emptyList(), fixture.recorded())
        }
    }

    @Test fun clearingTheDatabaseDeletesTheFilesOfEveryServerAndRemembersTheRest() = withServers { fixture ->
        val home = fixture.save("home", tls = ConnectionTlsSettings(customCertificatePath = Ca), aurral = ConnectionTlsSettings(customCertificatePath = AurralCa))
        val work = fixture.save("work", tls = ConnectionTlsSettings(customCertificatePath = Client))
        val earlier = "/earlier/0123456789abcdef0123456789abcdef.flac"
        val unplugged = "/drive/fedcba9876543210fedcba9876543210.flac"
        val currentButUnplugged = "/music/00112233445566778899aabbccddeeff.flac"
        fixture.cache(home, "/cache/1.flac")
        fixture.cache(work, "/cache/locked.flac")
        listOf("/downloads/1.flac", "/downloads/locked.flac", earlier).forEach { fixture.download(home, it) }
        fixture.download(work, unplugged)
        fixture.download(work, currentButUnplugged)
        fixture.files += listOf(Ca, AurralCa, Client)
        fixture.locked += listOf("/cache/locked.flac", "/downloads/locked.flac", Client)
        fixture.outsideCurrentFolder += listOf("/earlier/", "/drive/")
        fixture.unplugged += listOf("/drive/", "/music/")
        val catalog = fixture.catalog()
        val preset = app.naviamp.domain.radio.RadioDjPreset("dj", "My DJ")
        catalog.radioDjPresets.replaceRadioDjPresets(listOf(preset))

        catalog.maintenance.clearAll()

        assertEquals(emptyList(), fixture.sources.mediaSources())
        assertEquals(listOf(preset), catalog.radioDjPresets.radioDjPresets(), "It belongs to no server")
        val kept = fixture.locked + unplugged + currentButUnplugged
        assertEquals(kept, fixture.files)
        assertEquals(kept, fixture.recorded().toSet())

        fixture.locked.clear()
        fixture.unplugged.clear()
        fixture.settleAsANewStart()
        assertEquals(emptySet(), fixture.files)
        assertEquals(emptyList(), fixture.recorded())
    }

    /** Whatever step the app closes at, a file is known to a server or to the journal, so clearing again leaves none. */
    @Test fun clearingTheDatabaseForgetsNoFileWhenTheAppClosesPartway() {
        var stop = 1
        while (true) {
            var stopped = false
            withServers { fixture ->
                val home = fixture.save("home", tls = ConnectionTlsSettings(customCertificatePath = Ca))
                fixture.cache(home, "/cache/1.flac")
                listOf("/downloads/1.flac", "/earlier/0123456789abcdef0123456789abcdef.flac").forEach { fixture.download(home, it) }
                fixture.files += Ca
                fixture.outsideCurrentFolder += "/earlier/"
                val closing = FailingDriver(fixture.driver, stop, onlyInTransaction = false)

                runCatching { fixture.catalog(closing).maintenance.clearAll() }
                stopped = closing.completed.size + closing.queried.size == stop - 1

                fixture.settleAsANewStart()
                if (fixture.sources.mediaSources().isEmpty()) assertEquals(emptySet(), fixture.files, "stop $stop")
                fixture.catalog().maintenance.clearAll()
                assertEquals(emptySet(), fixture.files, "stop $stop")
                assertEquals(emptyList(), fixture.recorded(), "stop $stop")
            }
            if (!stopped) break
            stop++
        }
        assertTrue(stop > 10)
    }
}

private const val CaName = "0f8fad5b-d9cb-469f-a165-70867728950e"
private const val Ca = "/data/certificates/$CaName"
private const val Client = "/data/certificates/7c9e6679-7425-40de-944b-e07fc1f90ae7"
/** As iOS writes it. */
private const val AurralCa = "/data/certificates/9B2F1C34-5D6E-4F70-8A91-B2C3D4E5F607"
private const val AurralClient = "/data/certificates/1B4E28BA-2FA1-41D2-883F-0016D3CCA427"

private class CountingDispatcher : kotlinx.coroutines.CoroutineDispatcher() {
    var dispatched = 0
    override fun dispatch(context: kotlin.coroutines.CoroutineContext, block: kotlinx.coroutines.Runnable) {
        dispatched++
        block.run()
    }
}

private class ServerFixture(val driver: SqlDriver) {
    val files = mutableSetOf<String>()
    val locked = mutableSetOf<String>()
    val outsideCurrentFolder = mutableSetOf<String>()
    val unplugged = mutableSetOf<String>()
    val links = mutableSetOf<String>()
    val unreadable = mutableSetOf<String>()
    val openForm = mutableSetOf<String>()
    var now = 1L
    private val queries = NaviampStorageDatabase(driver).naviampStorageQueries
    val sources = StorageMediaSourceStore(queries, driver, NaviampStorageExecutor(InlineDispatcher), { now })

    /** The store as a new start of the app creates it. */
    fun start(driver: SqlDriver = this.driver, executor: NaviampStorageExecutor = NaviampStorageExecutor(InlineDispatcher)): StorageServerDataStore {
        val queries = NaviampStorageDatabase(driver).naviampStorageQueries
        return StorageServerDataStore(
            queries, StorageMediaSourceStore(queries, driver, NaviampStorageExecutor(InlineDispatcher), { now }, certificates = certificates(queries)), executor, journal(queries),
        )
    }

    fun settleAsANewStart(driver: SqlDriver = this.driver) = runBlocking {
        journal(NaviampStorageDatabase(driver).naviampStorageQueries).settleAll(NaviampStorageExecutor(InlineDispatcher))
    }

    fun sourcesWithCertificates() = StorageMediaSourceStore(queries, driver, NaviampStorageExecutor(InlineDispatcher), { now }, certificates = certificates(queries))

    fun journal(queries: NaviampStorageQueries = this.queries) = StorageFileJournal(
        queries = queries,
        cachedAudioFileExists = ::exists,
        downloadedAudioFileExists = ::exists,
        deleteKnownAudioCacheFile = ::deleteInCurrentFolder,
        deleteKnownDownloadFile = ::deleteInCurrentFolder,
        folderAvailable = { path -> unplugged.none(path::startsWith) },
        nowEpochMillis = { now },
        deleteAudioFileInAnyFolder = ::delete,
        certificates = certificates(queries),
    )

    private fun certificates(queries: NaviampStorageQueries) = StorageCertificateFiles(
        queries = queries,
        credentialProtector = PassthroughStorageCredentialProtector,
        folder = certificateFolder,
        folderAvailable = { path -> unplugged.none(path::startsWith) },
    ).also { it.inOpenForm = { openForm } }

    private val certificateFolder = StorageCertificateFolder(
        filePath = { "/data/certificates/$it" },
        deleteRegularFile = { exists(it) && it !in links && it !in unreadable && delete(it) },
        hasNoRegularFile = { it !in unreadable && (!exists(it) || it in links) },
    )

    /** Everything a host uses, as a new start of the app creates it. */
    fun catalog(driver: SqlDriver = this.driver) = StorageCoreRepositoryCatalog(
        NaviampStorageDatabase(driver), driver, NaviampStorageExecutor(InlineDispatcher), PassthroughStorageCredentialProtector,
        nowEpochMillis = { now }, databaseLabel = "test.db",
        cachedAudioFileExists = ::exists, downloadedAudioFileExists = ::exists,
        deleteKnownAudioCacheFile = ::deleteInCurrentFolder, deleteKnownDownloadFile = ::deleteInCurrentFolder,
        audioFolderAvailable = { path -> unplugged.none(path::startsWith) },
        deleteAudioFileInAnyFolder = ::delete,
        certificateFolder = certificateFolder,
    )

    fun record(certificatePath: String) = queries.insertPendingFile(certificatePath, CertificateStoreKind, now)

    private fun exists(path: String) = path in files && unplugged.none(path::startsWith)

    private fun delete(path: String): Boolean = path !in locked && files.remove(path)

    /** As the hosts answer: a file that is not seen in the current folder counts as deleted, also when its drive is away. */
    private fun deleteInCurrentFolder(path: String): Boolean =
        outsideCurrentFolder.none(path::startsWith) && (!exists(path) || delete(path))

    fun save(
        server: String, username: String = "listener", folders: List<String> = emptyList(), at: Long = 1,
        tls: ConnectionTlsSettings = ConnectionTlsSettings(), aurral: ConnectionTlsSettings? = null,
    ): String {
        now = at
        return sources.upsertProviderMediaSource(
            ProviderMediaSourceConnection(
                displayName = server, baseUrl = "https://$server.example.test", username = username, token = "", salt = "",
                selectedMusicFolderIds = folders, tlsSettings = tls,
                aurralCompanion = aurral?.let { AurralCompanion(baseUrl = "https://aurral.example.test", tlsSettings = it) },
            ),
            cacheNamespace = "$server/$username/$folders",
            providerId = "navidrome",
        ).id
    }

    fun cache(sourceId: String, path: String) {
        files += path
        queries.upsertCachedAudio(sourceId, path, "original", path, 1, null, 1, 1)
    }

    fun download(sourceId: String, path: String, sizeBytes: Long = 1) {
        files += path
        driver.execute(null, "INSERT INTO downloaded_audio(source_id, remote_track_id, quality_key, file_path, size_bytes, title, " +
            "artist_name, downloaded_at_epoch_millis) VALUES ('$sourceId', '$path', 'original', '$path', $sizeBytes, 'T', 'A', 1)", 0)
    }

    fun cacheResponse(sourceId: String) {
        val namespace = queries.selectMediaSourceById(sourceId).executeAsOne().cache_namespace
        StorageProviderResponseStore(queries).upsertResponse("$namespace:home:1", namespace, "home", "1", "{}", 1, 1)
    }

    fun unsentChange(sourceId: String) =
        StoragePendingProviderActionStore(queries, { now }, StorageFavoriteChangeTimes { now })
            .enqueuePendingProviderAction(sourceId, "favorite", "track")

    fun count(table: String) = driver.queryLong("SELECT COUNT(*) FROM $table")

    fun recorded(): List<String> = pendingFiles().map { it.file_path }

    fun pendingFiles(): List<Pending_file> = queries.selectPendingFiles().executeAsList()
}

private fun withServers(test: suspend (ServerFixture) -> Unit) {
    val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY, Properties().apply { setProperty("foreign_keys", "true") })
    driver.use {
        NaviampStorageDatabase.Schema.create(driver)
        runBlocking { test(ServerFixture(driver)) }
    }
}
