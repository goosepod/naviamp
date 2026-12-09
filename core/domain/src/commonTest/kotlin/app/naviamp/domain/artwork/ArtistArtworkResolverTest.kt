package app.naviamp.domain.artwork

import app.naviamp.domain.ArtistInfo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ArtistArtworkResolverTest {
    private fun info(logo: String? = null, backdrops: List<String> = emptyList()) =
        ArtistInfo(null, null, null, null, logoUrl = logo, backdropUrls = backdrops)

    @Test fun providerLogoAndBackdropWin() {
        val resolved = resolveArtistArtwork(info("logo", listOf("bd0", "bd1")), "info", "cover", showLogos = true)
        assertEquals("logo", resolved.logoUrl)
        assertEquals(ArtistArtworkSource.Provider, resolved.logoSource)
        assertEquals("bd0", resolved.backdropUrl)
        assertEquals("bd1", resolved.backdropFallbackUrl)
        assertEquals(ArtistArtworkSource.Provider, resolved.backdropSource)
    }

    @Test fun logosOffHidesLogo() {
        val resolved = resolveArtistArtwork(info("logo", listOf("bd0")), null, "cover", showLogos = false)
        assertNull(resolved.logoUrl)
        assertNull(resolved.logoSource)
        assertEquals("bd0", resolved.backdropUrl)
        assertEquals("cover", resolved.backdropFallbackUrl)
    }

    @Test fun backdropFallsBackToInformationThenCover() {
        val fromInformation = resolveArtistArtwork(null, "info", "cover", showLogos = true)
        assertEquals("info", fromInformation.backdropUrl)
        assertEquals(ArtistArtworkSource.ArtistInformation, fromInformation.backdropSource)
        assertEquals("cover", fromInformation.backdropFallbackUrl)

        val fromCover = resolveArtistArtwork(null, null, "cover", showLogos = true)
        assertEquals("cover", fromCover.backdropUrl)
        assertEquals(ArtistArtworkSource.ServerCover, fromCover.backdropSource)
        assertNull(fromCover.backdropFallbackUrl)
    }

    @Test fun blankValuesCountAsAbsent() {
        val resolved = resolveArtistArtwork(info(" ", listOf("")), "", "cover", showLogos = true)
        assertNull(resolved.logoUrl)
        assertEquals("cover", resolved.backdropUrl)
        assertEquals(ArtistArtworkSource.ServerCover, resolved.backdropSource)
        assertNull(resolved.backdropFallbackUrl)
    }

    @Test fun fallbackIsDistinct() {
        val resolved = resolveArtistArtwork(info(backdrops = listOf("x")), "x", "y", showLogos = true)
        assertEquals("x", resolved.backdropUrl)
        assertEquals("y", resolved.backdropFallbackUrl)
    }

    @Test fun nothingAvailable() {
        assertEquals(
            ResolvedArtistArtwork(null, null, null, null, null),
            resolveArtistArtwork(null, null, null, showLogos = true),
        )
    }
}
