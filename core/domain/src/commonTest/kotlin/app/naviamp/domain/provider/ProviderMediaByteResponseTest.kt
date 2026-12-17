package app.naviamp.domain.provider

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ProviderMediaByteResponseTest {
    @Test fun onlyAnUnrangedUnsizedResponseThatRefusesRangesIsALiveTranscode() {
        assertTrue(ProviderMediaByteResponse(200, "audio/mpeg", null, null, "none").isLiveTranscode)
        assertTrue(ProviderMediaByteResponse(200, "audio/mpeg", null, null, " None ").isLiveTranscode)
        // A server or proxy that ignores a range for an original file still sends its length.
        assertFalse(ProviderMediaByteResponse(200, "audio/mpeg", 1_000, null, "none").isLiveTranscode)
        assertFalse(ProviderMediaByteResponse(200, "audio/mpeg", null, null, null).isLiveTranscode)
        assertFalse(ProviderMediaByteResponse(200, "audio/mpeg", null, null, "bytes").isLiveTranscode)
        assertFalse(ProviderMediaByteResponse(206, "audio/mpeg", 1, "bytes 0-0/1000", "bytes").isLiveTranscode)
    }
}
