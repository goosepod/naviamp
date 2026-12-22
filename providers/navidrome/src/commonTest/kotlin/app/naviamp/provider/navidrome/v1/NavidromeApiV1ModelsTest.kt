package app.naviamp.provider.navidrome.v1

import app.naviamp.provider.navidrome.NavidromeHttpException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class NavidromeApiV1ModelsTest {
    private val specTracks = """
        {"items":[{"id":"8CVKH765t6qS0oxXsJvd2Y","title":"So What",
        "release":{"id":"2X5BgBNyjPAbR6ufzrv2IR","name":"Kind of Blue"},
        "displayArtist":"Miles Davis",
        "artists":[{"id":"4vLb4XLgaVgMsdpXHzdVIA","name":"Miles Davis"}],
        "trackNumber":1,"discNumber":1,"year":1959,"duration":562.4,
        "addedAt":"2026-12-07T03:29:33.806Z","updatedAt":"2026-11-30T18:02:11.000Z"}],
        "total":1,"offset":0,"limit":100}
    """.trimIndent()

    @Test
    fun decodesSpecTrackExample() {
        val page = NavidromeApiV1Json.decodeFromString<ApiV1Page<ApiV1Track>>(specTracks)
        val track = page.items.single()
        assertEquals("8CVKH765t6qS0oxXsJvd2Y", track.id)
        assertEquals("Kind of Blue", track.release!!.name)
        assertEquals(562.4, track.duration)
        assertEquals(1, page.total)
    }

    @Test
    fun decodesNullableFields() {
        val page = NavidromeApiV1Json.decodeFromString<ApiV1Page<ApiV1Track>>(
            """{"items":[{"id":"t","title":"T","release":null,"displayArtist":null,"artists":[],
            "duration":1.0,"addedAt":"a","updatedAt":"u"}],"total":null,"offset":0,"limit":100}""",
        )
        assertNull(page.items.single().release)
        assertNull(page.items.single().displayArtist)
        assertNull(page.total)
    }

    @Test
    fun ignoresUnknownFieldsAndEnumValues() {
        val release = NavidromeApiV1Json.decodeFromString<ApiV1Release>(
            """{"id":"r","name":"R","artists":[],"trackCount":3,"duration":10.0,"compilation":false,
            "explicitStatus":"spicy","newField":1,"addedAt":"a","updatedAt":"u"}""",
        )
        assertEquals("spicy", release.explicitStatus)
    }

    @Test
    fun capabilitiesKeepUnknownModules() {
        val caps = NavidromeApiV1Json.decodeFromString<ApiV1Capabilities>(
            """{"core":{"version":1},"playlists":{"version":2}}""",
        )
        assertEquals(mapOf("core" to 1, "playlists" to 2), caps.modules)
    }

    @Test
    fun serverInfoDetectsPasswordLogin() {
        val info = NavidromeApiV1Json.decodeFromString<ApiV1ServerInfo>(
            """{"product":"Navidrome","serverVersion":"x","specVersion":"1","setupRequired":false,
            "loginMethods":{"password":{}}}""",
        )
        assertTrue(info.supportsPasswordLogin)
        assertEquals("Navidrome", info.product)
    }

    @Test
    fun grantUserReadsUsername() {
        val grant = NavidromeApiV1Json.decodeFromString<ApiV1GrantCreated>(
            """{"secret":"ndg_abc","user":{"id":"u1","username":"alice","name":"Alice",
            "isAdmin":false,"passwordChangeable":true}}""",
        )
        assertEquals("alice", grant.user.username)
        assertEquals("Alice", grant.user.name)
    }

    @Test
    fun problemBodyMapsByCode() {
        val error = NavidromeHttpException(
            403,
            """{"title":"Forbidden","status":403,"code":"insufficient_scope"}""",
        ).toApiV1Error()
        assertIs<NavidromeApiV1Error.InsufficientScope>(error)
    }

    @Test
    fun validationCollectsFields() {
        val error = NavidromeHttpException(
            400,
            """{"title":"Bad","status":400,"code":"validation","errors":[{"field":"limit","message":"x"}]}""",
        ).toApiV1Error()
        assertEquals(listOf("limit"), assertIs<NavidromeApiV1Error.Validation>(error).fields)
    }

    @Test
    fun nonJsonUnauthorizedBodyMapsWithoutLeaking() {
        val error = NavidromeHttpException(401, "<html>secret-proxy-page</html>").toApiV1Error()
        assertIs<NavidromeApiV1Error.Unauthorized>(error)
        assertFalse(error.message.orEmpty().contains("secret-proxy-page"))
    }

    @Test
    fun notFoundMapsToNotFound() {
        assertIs<NavidromeApiV1Error.NotFound>(NavidromeHttpException(404, null).toApiV1Error())
    }

    @Test
    fun serviceUnavailableMapsToUnavailable() {
        assertIs<NavidromeApiV1Error.Unavailable>(NavidromeHttpException(503, null).toApiV1Error())
    }

    @Test
    fun unknownProblemCodeIsUnknown() {
        val error = NavidromeHttpException(
            418,
            """{"title":"Teapot","status":418,"code":"teapot"}""",
        ).toApiV1Error()
        val unknown = assertIs<NavidromeApiV1Error.Unknown>(error)
        assertEquals(418, unknown.status)
        assertEquals("teapot", unknown.code)
    }

    @Test
    fun grantToStringRedactsSecret() {
        val grant = ApiV1GrantCreated("ndg_abc", ApiV1AuthUser("u", "user", "User", false))
        assertFalse(grant.toString().contains("ndg_abc"))
        assertTrue(grant.toString().contains("secret=<redacted>"))
    }
}
