package app.naviamp.ui

import app.naviamp.domain.settings.AppBackgroundStyle
import app.naviamp.domain.settings.AudioOutputDeviceMode
import app.naviamp.domain.settings.AudioOutputDevicePreference
import app.naviamp.domain.settings.CacheSettings
import app.naviamp.domain.settings.InterfaceSettings
import app.naviamp.domain.settings.PlaybackSettings
import app.naviamp.ui.generated.resources.*
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.jetbrains.compose.resources.StringResource

class NaviampSettingsSearchTest {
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

    /** The English wording that the queries below depend on; everything else resolves to nothing. */
    private val english: Map<StringResource, String> = mapOf(
        Res.string.settings_category_playback_title to "Playback",
        Res.string.settings3_category_audio_quality_title to "Audio quality",
        Res.string.settings3_category_downloads_cache_title to "Downloads & cache",
        Res.string.settings3_section_between_songs to "Between songs",
        Res.string.settings3_section_audio_output to "Audio output",
        Res.string.settings3_transition_title to "Transition",
        Res.string.settings3_transition_summary to "How one track leads into the next.",
        Res.string.settings3_crossfade_length_title to "Crossfade length",
        Res.string.settings3_loudness_leveling_title to "Loudness leveling",
        Res.string.settings3_loudness_leveling_summary to "Use ReplayGain tags to even out volume.",
        Res.string.settings_replay_gain_preamp_title to "Preamp",
        Res.string.settings_replay_gain_preamp_row_subtitle to "Amount to amplify from the reference ReplayGain level.",
        Res.string.settings_album_playback_title to "Album playback",
        Res.string.settings_quality_wifi_title to "Wi-Fi / wired",
        Res.string.settings_quality_upgrade_cache_wifi_title to "Upgrade cached audio on Wi-Fi",
        Res.string.settings_playback_device_title to "Audio Device",
        Res.string.settings_sample_rate_matching_title to "Sample Rate Matching",
        Res.string.settings_sample_rate_matching_subtitle to "Match the output device rate to the music",
        Res.string.settings_audio_cache_enable to "Enable audio prefetch",
        Res.string.settings_audio_cache_prefetch_unmetered_title to "Prefetch on Wi-Fi/Ethernet",
        Res.string.settings_audio_cache_prefetch_metered_title to "Prefetch on mobile data",
        Res.string.settings_downloads_mobile_data to "Allow downloads on mobile data",
        Res.string.settings3_search_alias_transition to "transition",
        Res.string.settings3_search_alias_gapless to "gapless",
        Res.string.settings3_search_alias_crossfade to "crossfade",
        Res.string.settings3_search_alias_normalize to "normalize",
        Res.string.settings3_search_alias_replaygain to "ReplayGain",
        Res.string.settings3_search_alias_volume_leveling to "volume leveling",
        Res.string.settings3_search_alias_buffer to "buffer",
        Res.string.settings3_search_alias_prefetch to "prefetch",
        Res.string.settings3_search_alias_dac to "DAC",
        Res.string.settings3_search_alias_output to "output",
    )

    private suspend fun index(
        context: NaviampSettingsContext = desktop,
        words: Map<StringResource, String> = english,
    ) = buildSettingsSearchIndex(context) { words[it].orEmpty() }

    private fun results(index: List<NaviampSettingsSearchEntry>, query: String) =
        searchSettings(index, query).map { it.id }

    private fun entry(id: String, title: String, aliases: List<String> = emptyList()) =
        NaviampSettingsSearchEntry(NaviampSettingId(id), title, "", "", aliases, null)

    @Test fun crossfadeRanksTheTitleThenAliasesInCatalogOrder() = runTest {
        assertEquals(
            listOf(
                NaviampSettingIds.PlaybackCrossfadeLength,
                NaviampSettingIds.PlaybackTransition,
                NaviampSettingIds.PlaybackAlbumDefaults,
                NaviampSettingIds.AudioQualitySampleRateMatching,
            ),
            results(index(), "crossfade"),
        )
    }

    @Test fun normalizeAndReplayGainLeadWithLoudnessLeveling() = runTest {
        val index = index()
        listOf("normalize", "ReplayGain", "volume leveling").forEach { query ->
            assertEquals(NaviampSettingIds.PlaybackLoudnessLeveling, results(index, query).first(), query)
        }
    }

    @Test fun bufferAndPrefetchFindThePrefetchSettings() = runTest {
        val index = index()
        val prefetch = listOf(NaviampSettingIds.CachePrefetchUnmetered, NaviampSettingIds.CachePrefetchMetered)
        assertEquals(prefetch, results(index, "buffer"))
        assertEquals(prefetch, results(index, "prefetch").take(2))
    }

    @Test fun dacAndOutputLeadWithTheOutputDevice() = runTest {
        val index = index()
        listOf("DAC", "output").forEach { query ->
            assertEquals(NaviampSettingIds.AudioQualityOutputDevice, results(index, query).first(), query)
        }
    }

    @Test fun wifiIsFoundHoweverItIsSpelled() = runTest {
        val index = index()
        val expected = results(index, "Wi-Fi")
        assertEquals(
            listOf(
                NaviampSettingIds.AudioQualityWifi,
                NaviampSettingIds.AudioQualityUpgradeCached,
                NaviampSettingIds.CachePrefetchUnmetered,
            ),
            expected,
        )
        assertEquals(expected, results(index, "wifi"))
        assertEquals(expected, results(index, "wi fi"))
        assertEquals(expected, results(index, "  WI‐FI  "))
    }

    @Test fun aWiFiNameInsideTextWithoutSpacesIsFoundHoweverItIsSpelled() {
        val index = listOf(entry("a", "モバイルWi-Fi設定"))
        listOf("Wi-Fi", "wifi", "wi fi").forEach { assertEquals(1, searchSettings(index, it).size, it) }
    }

    @Test fun spacesInAQueryDoNotJoinTheMiddleOfAWord() {
        val index = listOf(entry("a", "Sound access"))
        assertTrue(searchSettings(index, "dac").isEmpty())
    }

    @Test fun matchesRankByWhereTheyOccur() {
        val index = listOf(
            NaviampSettingsSearchEntry(NaviampSettingId("path"), "A", "Gain › B", "", emptyList(), null),
            entry("alias", "B", aliases = listOf("gain")),
            entry("contains", "Regain"),
            entry("word", "Replay gain"),
            entry("prefix", "Gain level"),
            entry("exact", "Gain"),
        )
        assertEquals(
            listOf("exact", "prefix", "word", "contains", "alias", "path"),
            searchSettings(index, "gain").map { it.id.value },
        )
    }

    @Test fun aMatchOnAnOptionRanksAfterEverythingElse() {
        val index = listOf(
            NaviampSettingsSearchEntry(NaviampSettingId("option"), "A", "", "", emptyList(), null, listOf("Gain")),
            NaviampSettingsSearchEntry(NaviampSettingId("path"), "B", "Gain", "", emptyList(), null),
            entry("alias", "C", aliases = listOf("gain")),
        )
        assertEquals(listOf("alias", "path", "option"), searchSettings(index, "gain").map { it.id.value })
    }

    @Test fun emptyPunctuationOnlyAndOverlongQueriesReturnNothing() = runTest {
        val index = index()
        listOf("", "   ", "!!!", " - ", "a".repeat(500), "crossfade ".repeat(50)).forEach { query ->
            assertTrue(searchSettings(index, query).isEmpty(), query.take(20))
        }
    }

    @Test fun unavailableSettingsAreNotIndexed() = runTest {
        val mobile = desktop.copy(capabilities = desktop.capabilities.copy(showMobileNetworkQuality = true))
        assertNull(index().find { it.id == NaviampSettingIds.DownloadsMobileData })
        assertTrue(index(mobile).any { it.id == NaviampSettingIds.DownloadsMobileData })
    }

    @Test fun hiddenAndDisabledSettingsAreIndexedWithTheirParent() = runTest {
        val context = desktop.copy(cache = CacheSettings(audioCachingEnabled = false))
        val byId = index(context).associateBy { it.id }
        assertEquals(
            NaviampSettingIds.PlaybackTransition,
            byId.getValue(NaviampSettingIds.PlaybackCrossfadeLength).dependsOn,
        )
        assertEquals(
            NaviampSettingIds.CacheEnabled,
            byId.getValue(NaviampSettingIds.CachePrefetchMetered).dependsOn,
        )
    }

    @Test fun televisionIndexesOnlyItsOwnSettings() = runTest {
        val indexed = index(desktop.copy(television = true)).map { it.id }
        assertTrue(indexed.isNotEmpty())
        assertTrue(indexed.all { NaviampSettingsCatalog.definition(it)?.televisionCategory != null })
        assertFalse(NaviampSettingIds.AudioQualityOutputDevice in indexed)
    }

    @Test fun theSwipeActionsEntryRowIsNotIndexedButItsSlotsAre() = runTest {
        val indexed = index().map { it.id }
        assertEquals(NaviampSettingsCatalog.available(desktop).map { it.id }, indexed)
        assertEquals(10, indexed.count { it.value.startsWith("now_playing.swipe_") })
    }

    @Test fun pathIsTheCategoryThenTheSection() = runTest {
        val transition = index().first { it.id == NaviampSettingIds.PlaybackTransition }
        assertEquals("Playback › Between songs", transition.path)
        assertEquals("How one track leads into the next.", transition.summary)
        assertEquals(listOf("transition", "gapless", "crossfade"), transition.aliases)
    }

    @Test fun privateSettingsCarryOnlyTitleAndPath() = runTest {
        val context = desktop.copy(connectAvailable = true, host = desktop.host.copy(trustedDevices = true))
        val entries = buildSettingsSearchIndex(context) { "text" }
        val private = entries.filter { NaviampSettingsCatalog.definition(it.id)!!.private }
        assertTrue(private.any { it.id == NaviampSettingIds.LibraryFanartTvKey })
        private.forEach {
            assertEquals("text", it.title, it.id.value)
            assertEquals("text › text", it.path, it.id.value)
            assertEquals("", it.summary, it.id.value)
            assertEquals(emptyList(), it.aliases, it.id.value)
            assertEquals(emptyList(), it.optionLabels, it.id.value)
        }
    }

    @Test fun storedValuesNeverReachTheIndex() = runTest {
        val context = desktop.copy(
            interfaceSettings = InterfaceSettings(
                appBackgroundStyle = AppBackgroundStyle.SingleColor,
                singleColorHex = "#123456",
                installedFontFamily = "Stored Typeface",
            ),
            playback = PlaybackSettings(
                outputDevice = AudioOutputDevicePreference(AudioOutputDeviceMode.Pinned, "stored-id", "Stored Speaker"),
            ),
        )
        val entries = buildSettingsSearchIndex(context) { it.key }
        val text = entries.joinToString { "${it.title} ${it.path} ${it.summary} ${it.aliases} ${it.optionLabels}" }
        listOf("123456", "Stored Typeface", "Stored Speaker", "stored-id").forEach {
            assertFalse(it in text, it)
        }
    }

    @Test fun germanTitlesMatchWithAndWithoutUmlauts() = runTest {
        val index = index(words = mapOf(Res.string.settings3_crossfade_length_title to "Überblenden"))
        listOf("überblenden", "uberblenden", "ÜBERBLENDEN").forEach {
            assertEquals(listOf(NaviampSettingIds.PlaybackCrossfadeLength), results(index, it), it)
        }
    }

    @Test fun everyChoiceListsItsOptions() {
        val full = desktop.copy(connectAvailable = true)
        NaviampSettingsCatalog.definitions.filter { it.control == NaviampSettingControl.Choice }.forEach {
            assertTrue(it.options(full).isNotEmpty(), it.id.value)
        }
        assertTrue(NaviampSettingsCatalog.definitions.filter { it.private }.all { it.options(full).isEmpty() })
    }

    @Test fun choiceOptionsAreSearchableAsTheyAreWorded() = runTest {
        val index = index(
            words = mapOf(
                Res.string.settings_gapless_title to "Lückenlos",
                Res.string.settings_minutes_short to "%1\$d min",
                Res.string.settings_quality_kbps to "%1\$d kbps",
            ),
        )
        assertEquals(
            listOf(NaviampSettingIds.PlaybackTransition, NaviampSettingIds.PlaybackAlbumDefaults),
            results(index, "lückenlos"),
        )
        assertEquals(listOf(NaviampSettingIds.PlaybackSleepTimerFade), results(index, "10 min"))
        assertTrue(NaviampSettingIds.AudioQualityWifi in results(index, "320 kbps"))
    }

    @Test fun anOptionThisDeviceDoesNotOfferIsNotSearchable() = runTest {
        val context = desktop.copy(capabilities = desktop.capabilities.copy(gapless = false))
        val words = mapOf(Res.string.settings_gapless_title to "Gapless", Res.string.settings3_transition_title to "Transition")
        val transition = index(context, words).first { it.id == NaviampSettingIds.PlaybackTransition }
        assertFalse("Gapless" in transition.optionLabels)
    }

    @Test fun oneLetterMatchesOnlyTheStartOfATitleOrOfOneOfItsWords() {
        val index = listOf(
            NaviampSettingsSearchEntry(NaviampSettingId("path"), "A", "Gain", "Gain", emptyList(), null),
            entry("alias", "B", aliases = listOf("gain")),
            entry("contains", "Regain"),
            entry("word", "Replay gain"),
            entry("prefix", "Gain level"),
            entry("exact", "G"),
        )
        assertEquals(listOf("exact", "prefix", "word"), searchSettings(index, "g").map { it.id.value })
        assertEquals(
            listOf("prefix", "word", "contains", "alias", "path"),
            searchSettings(index, "ga").map { it.id.value },
        )
    }

    @Test fun oneChineseJapaneseOrKoreanCharacterMatchesAnywhere() {
        val index = listOf(
            NaviampSettingsSearchEntry(NaviampSettingId("path"), "A", "淡化", "", emptyList(), null),
            entry("alias", "B", aliases = listOf("淡入")),
            entry("title", "交叉淡化"),
            entry("kana", "クロスフェード"),
            entry("hangul", "크로스페이드"),
        )
        assertEquals(listOf("title", "alias", "path"), searchSettings(index, "淡").map { it.id.value })
        assertEquals(listOf("kana"), searchSettings(index, "フ").map { it.id.value })
        assertEquals(listOf("hangul"), searchSettings(index, "페").map { it.id.value })
    }

    @Test fun normalizationFoldsCaseSpacingPunctuationAndLatinDiacritics() {
        assertEquals("wifi wired", normalizeSettingsSearchText("  Wi-Fi /  wired! "))
        assertEquals("yazi tipi", normalizeSettingsSearchText("YAZI TİPİ"))
        assertEquals("yazi tipi", normalizeSettingsSearchText("Yazı tipi"))
        assertEquals("cikis aygiti", normalizeSettingsSearchText("Çıkış aygıtı"))
        assertEquals("glosnosc zrodlo", normalizeSettingsSearchText("Głośność źródło"))
        assertEquals("l egaliseur francais", normalizeSettingsSearchText("L’égaliseur français"))
        assertEquals("grosse ubergange", normalizeSettingsSearchText("Größe Übergänge"))
        assertEquals("transicion configuracao", normalizeSettingsSearchText("Transición configuração"))
        assertEquals("uber", normalizeSettingsSearchText("u\u0308ber"))
    }

    @Test fun nonLatinTextIsMatchedAsTyped() {
        listOf("クロスフェードの長さ", "交叉淡化时长", "크로스페이드 길이", "Длительность кроссфейда", "क्रॉसफ़ेड", "مدة المزج").forEach {
            assertEquals(it.lowercase(), normalizeSettingsSearchText(it), it)
        }
        val index = listOf(entry("ja", "クロスフェードの長さ"), entry("zh", "交叉淡化时长"))
        assertEquals(listOf("ja"), searchSettings(index, "フェード").map { it.id.value })
        assertEquals(listOf("zh"), searchSettings(index, "淡化").map { it.id.value })
    }
}
