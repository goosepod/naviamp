package app.naviamp.domain.smartplaylist

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class SmartPlaylistDefinitionTest {
    @Test
    fun buildsNavidromeRecentlyPlayedJson() {
        val json = Json.parseToJsonElement(
            SmartPlaylistTemplates.recentlyPlayed(days = 30, limit = 100).toNspJson(),
        ).jsonObject

        assertEquals("Recently Played", json["name"]?.jsonPrimitive?.content)
        assertEquals("-lastplayed", json["sort"]?.jsonPrimitive?.content)
        assertEquals(100, json["limit"]?.jsonPrimitive?.int)

        val rule = json["all"]?.jsonArray?.single()?.jsonObject
        val inTheLast = rule?.get("inTheLast")?.jsonObject
        assertEquals(30, inTheLast?.get("lastplayed")?.jsonPrimitive?.int)
    }

    @Test
    fun buildsNestedAnyRulesForEightiesTemplate() {
        val json = SmartPlaylistTemplates.topSongsFromTheEighties().toJsonElement()
        val allRules = json["all"]?.jsonArray.orEmpty()
        val anyRules = allRules.first().jsonObject["any"]?.jsonArray.orEmpty()

        assertEquals(true, anyRules[0].jsonObject["is"]?.jsonObject?.get("loved")?.jsonPrimitive?.boolean)
        assertEquals(3, anyRules[1].jsonObject["gt"]?.jsonObject?.get("rating")?.jsonPrimitive?.int)
        assertEquals("-year", json["sort"]?.jsonPrimitive?.content)
    }

    @Test
    fun supportsPlaylistReferencesAndMultipleSortFields() {
        val definition = SmartPlaylistDefinition(
            name = "Referenced Playlist",
            rules = listOf(
                SmartPlaylistCondition(
                    SmartPlaylistOperator.InPlaylist,
                    "id",
                    SmartPlaylistValue.Text("playlist-1"),
                ),
            ),
            sort = listOf(
                SmartPlaylistSort(SmartPlaylistFields.Year, descending = true),
                SmartPlaylistSort(SmartPlaylistFields.Title),
            ),
            limitPercent = 10,
            isPublic = true,
        )
        val json = definition.toJsonElement()
        val reference = json["all"]
            ?.jsonArray
            ?.single()
            ?.jsonObject
            ?.get("inPlaylist")
            ?.jsonObject
            ?.get("id")

        assertEquals("playlist-1", reference?.jsonPrimitive?.content)
        assertEquals("-year,title", json["sort"]?.jsonPrimitive?.content)
        assertEquals(10, json["limitPercent"]?.jsonPrimitive?.int)
        assertEquals(true, json["public"]?.jsonPrimitive?.boolean)
    }

    @Test
    fun buildsRulesObjectForNativeNavidromeApi() {
        val rules = SmartPlaylistTemplates.recentlyPlayed(days = 7, limit = 25).toRulesJsonElement()

        assertEquals(null, rules["name"])
        assertEquals(7, rules["all"]?.jsonArray?.single()?.jsonObject?.get("inTheLast")?.jsonObject?.get("lastplayed")?.jsonPrimitive?.int)
        assertEquals("-lastplayed", rules["sort"]?.jsonPrimitive?.content)
        assertEquals(25, rules["limit"]?.jsonPrimitive?.int)
    }

    @Test
    fun rejectsInvalidLimits() {
        assertFailsWith<IllegalArgumentException> {
            SmartPlaylistDefinition(
                name = "Invalid",
                rules = listOf(
                    SmartPlaylistCondition(
                        SmartPlaylistOperator.Is,
                        SmartPlaylistFields.Loved,
                        SmartPlaylistValue.Flag(true),
                    ),
                ),
                limit = 10,
                limitPercent = 10,
            )
        }
    }

    @Test
    fun createsSafeDefaultFileName() {
        val definition = SmartPlaylistTemplates.favorites()
            .copy(name = "Favorites: 80s / New Wave!")

        assertEquals("favorites-80s-new-wave.nsp", definition.defaultFileName())
    }

    @Test
    fun buildsRecentlyAddedTemplate() {
        val json = SmartPlaylistTemplates.recentlyAdded(days = 14, limit = 50).toJsonElement()
        val inTheLast = json["all"]
            ?.jsonArray
            ?.single()
            ?.jsonObject
            ?.get("inTheLast")
            ?.jsonObject

        assertEquals(14, inTheLast?.get("dateadded")?.jsonPrimitive?.int)
        assertEquals("-dateadded", json["sort"]?.jsonPrimitive?.content)
        assertEquals(50, json["limit"]?.jsonPrimitive?.int)
    }

    @Test
    fun buildsGenreRadioSeedTemplate() {
        val json = SmartPlaylistTemplates.genreRadioSeedList(genre = "Shoegaze", limit = 40).toJsonElement()
        val rules = json["all"]?.jsonArray.orEmpty()
        val anyRules = rules[1].jsonObject["any"]?.jsonArray.orEmpty()

        assertEquals("Shoegaze", rules[0].jsonObject["contains"]?.jsonObject?.get("genre")?.jsonPrimitive?.content)
        assertEquals(true, anyRules[0].jsonObject["is"]?.jsonObject?.get("loved")?.jsonPrimitive?.boolean)
        assertEquals("random", json["sort"]?.jsonPrimitive?.content)
        assertEquals(40, json["limit"]?.jsonPrimitive?.int)
    }

    @Test
    fun buildsHighRatedTemplateAsFourStarsOrBetter() {
        val json = SmartPlaylistTemplates.highRated(minimumRating = 4).toJsonElement()
        val ratingThreshold = json["all"]
            ?.jsonArray
            ?.single()
            ?.jsonObject
            ?.get("gt")
            ?.jsonObject
            ?.get("rating")
            ?.jsonPrimitive
            ?.int

        assertEquals(3, ratingThreshold)
    }

    @Test
    fun recommendedTemplatesMatchRoadmapCandidates() {
        assertEquals(
            listOf(
                "Recently Played",
                "Never Played",
                "High Rated",
                "Favorite Albums",
                "Recently Added but Unplayed",
                "Long-Unheard Favorites",
            ),
            SmartPlaylistTemplates.recommended.map { it.definition.name },
        )
    }

    @Test
    fun buildsRecentlyAddedButUnplayedTemplate() {
        val json = SmartPlaylistTemplates.recentlyAddedButUnplayed(days = 90, limit = 250).toJsonElement()
        val rules = json["all"]?.jsonArray.orEmpty()

        assertEquals(90, rules[0].jsonObject["inTheLast"]?.jsonObject?.get("dateadded")?.jsonPrimitive?.int)
        assertEquals(0, rules[1].jsonObject["is"]?.jsonObject?.get("playcount")?.jsonPrimitive?.int)
        assertEquals("-dateadded", json["sort"]?.jsonPrimitive?.content)
        assertEquals(250, json["limit"]?.jsonPrimitive?.int)
    }

    @Test
    fun importsV062MissingOperatorForCustomTagOrRoleFields() {
        val definition = SmartPlaylistDefinition.fromNspJson(
            """
            {
              "name": "Needs Mood",
              "all": [
                { "isMissing": { "mood": true } }
              ]
            }
            """.trimIndent(),
        )
        val rule = definition.toJsonElement()["all"]
            ?.jsonArray
            ?.single()
            ?.jsonObject
            ?.get("isMissing")
            ?.jsonObject

        assertEquals(true, rule?.get("mood")?.jsonPrimitive?.boolean)
    }

    @Test
    fun normalizesImportedStringBooleansForBooleanFields() {
        val definition = SmartPlaylistDefinition.fromNspJson(
            """
            {
              "name": "String Favorite",
              "all": [
                { "is": { "loved": "true" } }
              ]
            }
            """.trimIndent(),
        )
        val value = definition.toJsonElement()["all"]
            ?.jsonArray
            ?.single()
            ?.jsonObject
            ?.get("is")
            ?.jsonObject
            ?.get("loved")
            ?.jsonPrimitive
            ?.boolean

        assertEquals(true, value)
    }

    @Test
    fun refreshDelayRoundTripsFromNestedNativeRulesWithoutNormalization() {
        val definition = SmartPlaylistDefinition.fromNspJson(
            """
            {
              "name": "Daily Albums",
              "rules": {
                "all": [{ "inTheLast": { "albumdateadded": 30 } }],
                "sort": "-albumdateadded,album,discnumber,tracknumber",
                "refreshDelay": "1.0d12h"
              }
            }
            """.trimIndent(),
        )

        assertEquals("1.0d12h", definition.refreshDelay)
        assertEquals("1.0d12h", definition.toRulesJsonElement()["refreshDelay"]?.jsonPrimitive?.content)
        assertEquals(SmartPlaylistFields.AlbumDateAdded, (definition.rules.single() as SmartPlaylistCondition).field)
    }

    @Test
    fun refreshDelayValidationMatchesNavidromeDurationExtensions() {
        listOf("0", "+0", "12h", "1d", "1w", "1d12h", "1.5d", "500ms", ".5h").forEach { value ->
            assertEquals(true, SmartPlaylistRefreshDelay.isValid(value), value)
        }
        listOf("", "-1h", "1 day", ".5d", "1.d", "1x", "1d 12h").forEach { value ->
            assertEquals(false, SmartPlaylistRefreshDelay.isValid(value), value)
        }
    }
}
