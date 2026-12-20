package app.naviamp.tools.apiv1diff

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OpenApiDiffTest {
    private fun spec(json: String): JsonObject = Json.parseToJsonElement(json) as JsonObject

    private val tracksOnly = """
        {"paths":{"/tracks":{"get":{"operationId":"listTracks","x-stability-level":"alpha"}}}}
    """.trimIndent()

    @Test
    fun detectsAddedAndRemovedOperations() {
        val new = spec(
            """
            {"paths":{
              "/tracks":{"get":{"operationId":"listTracks","x-stability-level":"alpha"}},
              "/playlists":{"get":{"operationId":"listPlaylists","x-stability-level":"alpha"}}
            }}
            """.trimIndent(),
        )
        val diff = diffSpecs(spec(tracksOnly), new)

        assertEquals(listOf("GET /playlists"), diff.addedOperations.map { "${it.method} ${it.path}" })
        assertTrue(diff.removedOperations.isEmpty())
    }

    @Test
    fun detectsStabilityPromotion() {
        val promoted = spec(
            """{"paths":{"/tracks":{"get":{"operationId":"listTracks","x-stability-level":"beta"}}}}""",
        )
        val diff = diffSpecs(spec(tracksOnly), promoted)

        assertEquals("listTracks", diff.promotedOperations.single().operationId)
        assertContains(diff.render(), "PROMOTED")
    }

    @Test
    fun detectsSchemaFieldAndRequiredChanges() {
        val old = spec(
            """
            {"components":{"schemas":{"Track":{"properties":{"id":{},"year":{}},"required":["id"]}}}}
            """.trimIndent(),
        )
        val new = spec(
            """
            {"components":{"schemas":{"Track":{"properties":{"id":{},"year":{},"rating":{}},"required":["id","year"]}}}}
            """.trimIndent(),
        )
        val diff = diffSpecs(old, new)

        assertEquals(listOf("rating"), diff.addedFields["Track"])
        assertEquals(listOf("year"), diff.requiredChanges["Track"]!!.first)
        assertTrue(diff.requiredChanges["Track"]!!.second.isEmpty())
    }

    @Test
    fun identicalSpecsRenderNoChanges() {
        val a = spec(tracksOnly)
        assertEquals("No changes.", diffSpecs(a, a).render())
    }

    @Test
    fun addedAndRemovedSchemasAreReported() {
        val old = spec("""{"components":{"schemas":{"Gone":{"properties":{}},"Kept":{"properties":{}}}}}""")
        val new = spec("""{"components":{"schemas":{"Kept":{"properties":{}},"Fresh":{"properties":{}}}}}""")
        val diff = diffSpecs(old, new)

        assertEquals(listOf("Fresh"), diff.addedSchemas)
        assertEquals(listOf("Gone"), diff.removedSchemas)
        assertContains(diff.render(), "ADDED schema Fresh")
        assertContains(diff.render(), "REMOVED schema Gone")
    }

    @Test
    fun propertyTypeAndNullabilityChangesAreReported() {
        val old = spec(
            """
            {"components":{"schemas":{"Track":{"properties":{
              "duration":{"type":"number"},
              "total":{"type":"integer","nullable":true},
              "album":{"${'$'}ref":"#/components/schemas/Album"},
              "same":{"type":"string"}
            }}}}}
            """.trimIndent(),
        )
        val new = spec(
            """
            {"components":{"schemas":{"Track":{"properties":{
              "duration":{"type":"string"},
              "total":{"type":"integer","nullable":false},
              "album":{"${'$'}ref":"#/components/schemas/Release"},
              "same":{"type":"string"}
            }}}}}
            """.trimIndent(),
        )
        val diff = diffSpecs(old, new)

        assertEquals(3, diff.changedFields.getValue("Track").size)
        val rendered = diff.render()
        assertContains(rendered, "CHANGED field Track.duration: type=number nullable=false ref=- -> type=string nullable=false ref=-")
        assertContains(rendered, "CHANGED field Track.total: type=integer nullable=true ref=- -> type=integer nullable=false ref=-")
        assertContains(rendered, "CHANGED field Track.album")
    }

    @Test
    fun removedOperationsAndFieldsAreReported() {
        val old = spec(
            """
            {"paths":{"/tracks":{"get":{"operationId":"listTracks"}}},
             "components":{"schemas":{"Track":{"properties":{"id":{},"year":{}}}}}}
            """.trimIndent(),
        )
        val new = spec("""{"components":{"schemas":{"Track":{"properties":{"id":{}}}}}}""")
        val diff = diffSpecs(old, new)

        assertEquals(listOf("GET /tracks"), diff.removedOperations.map { "${it.method} ${it.path}" })
        assertEquals(listOf("year"), diff.removedFields["Track"])
        assertContains(diff.render(), "REMOVED operation")
        assertContains(diff.render(), "REMOVED fields Track: year")
    }

    @Test
    fun fieldsBecomingOptionalAreReported() {
        val old = spec("""{"components":{"schemas":{"Track":{"properties":{"id":{},"year":{}},"required":["id","year"]}}}}""")
        val new = spec("""{"components":{"schemas":{"Track":{"properties":{"id":{},"year":{}},"required":["id"]}}}}""")
        val diff = diffSpecs(old, new)

        assertEquals(listOf("year"), diff.requiredChanges["Track"]!!.second)
        assertContains(diff.render(), "OPTIONAL now Track: year")
    }

    @Test
    fun operationAddedAtBetaExitsAsPromoted() {
        val new = spec(
            """
            {"paths":{
              "/tracks":{"get":{"operationId":"listTracks","x-stability-level":"alpha"}},
              "/albums":{"get":{"operationId":"listAlbums","x-stability-level":"beta"}}
            }}
            """.trimIndent(),
        )
        val diff = diffSpecs(spec(tracksOnly), new)

        assertEquals(listOf("listAlbums"), diff.promotedOperations.map { it.operationId })
        assertContains(diff.render(), "ADDED operation GET /albums (listAlbums) [beta] PROMOTED")
    }
}
