package app.naviamp.domain.settings

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ConnectionFormValidationTest {
    @Test
    fun apiKeyNeedsServerAndKeyButNotUsername() {
        val mode = app.naviamp.domain.source.SubsonicAuthApiKey
        assertEquals(
            "connection_server_url_required",
            connectionFormError("", "", "", false, authenticationMode = mode, apiKey = "key"),
        )
        assertEquals(
            "connection_api_key_required",
            connectionFormError("https://music.example.test", "", "", false, authenticationMode = mode),
        )
        assertNull(connectionFormError("https://music.example.test", "", "", false, authenticationMode = mode, apiKey = "key"))
    }

    @Test
    fun formErrorRequiresServerUsernameAndFirstPassword() {
        assertEquals(
            "connection_server_url_username_required",
            connectionFormError("", "demo", "secret", hasSavedConnectionForLogin = false),
        )
        assertEquals(
            "connection_password_first_time_required",
            connectionFormError("https://music.example.test", "demo", "", hasSavedConnectionForLogin = false),
        )
        assertNull(
            connectionFormError("https://music.example.test", "demo", "", hasSavedConnectionForLogin = true),
        )
    }
}
