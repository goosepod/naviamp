package app.naviamp.ui

import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.ui.generated.resources.*
import java.util.Locale
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.getString

/** The expected search results against the shipped English wording. */
class NaviampSettingsSearchResourcesTest {
    private val previousLocale = Locale.getDefault()

    @BeforeTest fun useEnglish() = Locale.setDefault(Locale.US)

    @AfterTest fun restoreLocale() = Locale.setDefault(previousLocale)

    private val desktop = NaviampSettingsContext(
        capabilities = NaviampShellCapabilitiesUi(crossfade = true, gapless = true, replayGain = true),
        television = false,
        connectAvailable = false,
        screenAwakeAvailable = true,
        interfaceSettings = InterfaceSettings(),
        playback = PlaybackSettings(),
        cache = CacheSettings(),
        host = NaviampSettingsHostState(outputDeviceSelection = true),
    )

    @Test fun shippedWordingRanksTheExpectedSettingsFirst() = runTest {
        val index = buildSettingsSearchIndex(desktop) { getString(it) }
        fun first(query: String, count: Int = 1) = searchSettings(index, query).take(count).map { it.id }

        assertEquals(
            listOf(
                NaviampSettingIds.PlaybackCrossfadeLength,
                NaviampSettingIds.PlaybackTransition,
                NaviampSettingIds.PlaybackAlbumDefaults,
                NaviampSettingIds.AudioQualitySampleRateMatching,
            ),
            first("crossfade", Int.MAX_VALUE),
        )
        listOf("normalize", "ReplayGain").forEach {
            assertEquals(listOf(NaviampSettingIds.PlaybackLoudnessLeveling), first(it), it)
        }
        val prefetch = listOf(NaviampSettingIds.CachePrefetchUnmetered, NaviampSettingIds.CachePrefetchMetered)
        assertEquals(prefetch, first("buffer", Int.MAX_VALUE))
        assertEquals(prefetch, first("prefetch", 2))
        listOf("DAC", "output").forEach {
            assertEquals(listOf(NaviampSettingIds.AudioQualityOutputDevice), first(it), it)
        }
    }

    @Test fun aMatchOnTheSettingItselfComesBeforeAMatchOnAnOptionItOffers() = runTest {
        val index = buildSettingsSearchIndex(desktop) { getString(it) }
        listOf("download", "radio", "queue", "artist", "album").forEach { query ->
            val wanted = SettingsSearchText(query)
            val onTheSetting = searchSettings(index, query).map { entry ->
                val dedicated = NaviampSettingsCatalog.definition(entry.id)!!.aliases.map { getString(it) }
                (listOf(entry.title, entry.path, entry.summary) + dedicated)
                    .any { SettingsSearchText(it).matches(wanted) }
            }
            assertEquals(onTheSetting.sortedByDescending { it }, onTheSetting, query)
            if (query == "download") assertTrue(false in onTheSetting && true in onTheSetting)
        }
    }

    @Test fun germanWordingFindsWhatEnglishFinds() = assertFindsWhatEnglishFinds(Locale.GERMANY, "Crossfade")

    @Test fun chineseWordingFindsWhatEnglishFinds() = assertFindsWhatEnglishFinds(Locale.SIMPLIFIED_CHINESE)

    /** The shown Gapless and Crossfade labels, the bitrate word and any [loanwords] the language also uses. */
    private fun assertFindsWhatEnglishFinds(locale: Locale, vararg loanwords: String) = runTest {
        suspend fun search(language: Locale): Pair<List<NaviampSettingsSearchEntry>, List<String>> {
            Locale.setDefault(language)
            val words = listOf(
                Res.string.settings_gapless_title,
                Res.string.settings_crossfade_title,
                Res.string.settings_quality_bitrate_title,
            ).map { getString(it) }
            return buildSettingsSearchIndex(desktop) { getString(it) } to words
        }
        val (english, englishWords) = search(Locale.US)
        val (translated, words) = search(locale)
        fun found(index: List<NaviampSettingsSearchEntry>, query: String) =
            searchSettings(index, query).map { it.id.value }.toSet()

        assertNotEquals(englishWords, words)
        englishWords.zip(words).forEach { (englishWord, word) ->
            val expected = found(english, englishWord)
            assertTrue(expected.isNotEmpty(), englishWord)
            assertEquals(expected, found(translated, word), word)
        }
        loanwords.forEach { assertEquals(found(english, it), found(translated, it), it) }
        // The Gapless and Crossfade words name these two settings in every language.
        words.take(2).forEach { word ->
            val ids = found(translated, word)
            assertTrue(NaviampSettingIds.PlaybackTransition.value in ids, word)
            assertTrue(NaviampSettingIds.PlaybackAlbumDefaults.value in ids, word)
        }
    }
}
