package app.naviamp.android

import android.app.SearchManager
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import androidx.test.platform.app.InstrumentationRegistry
import app.naviamp.domain.playback.NamedMediaKind
import org.junit.Test
import org.xmlpull.v1.XmlPullParser
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AndroidNamedMediaAppActionInstrumentedTest {
    @Test fun appActionsKeepTheStructuredTitleAndMediaType() {
        fun request(action: String) = androidVoicePlayRequest(
            Intent(action).putExtra(AppActionMediaName, "The Album Leaf"),
        )
        assertEquals(NamedMediaKind.Artist, request(AppActionPlayArtist)?.structuredKind)
        assertEquals("The Album Leaf", request(AppActionPlayArtist)?.query)
        assertEquals(NamedMediaKind.ArtistRadio, request(AppActionPlayArtistRadio)?.structuredKind)
        assertEquals(NamedMediaKind.Album, request(AppActionPlayAlbum)?.structuredKind)
        assertEquals(NamedMediaKind.Playlist, request(AppActionPlayPlaylist)?.structuredKind)
        assertEquals("", androidVoicePlayRequest(Intent(AppActionPlayArtist))?.query)
        assertNull(androidVoicePlayRequest(Intent("unknown")))
    }

    @Test fun mediaSearchExtrasBecomeSharedHints() {
        val intent = Intent(MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH)
            .putExtra(SearchManager.QUERY, "Discovery")
            .putExtra(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Albums.ENTRY_CONTENT_TYPE)
            .putExtra(MediaStore.EXTRA_MEDIA_ALBUM, "Discovery")
            .putExtra(MediaStore.EXTRA_MEDIA_ARTIST, "Daft Punk")
        val request = androidVoicePlayRequest(intent)
        assertEquals("Discovery", request?.query)
        assertEquals(NamedMediaKind.Album, request?.hints?.focus)
        assertEquals("Discovery", request?.hints?.album)
        assertEquals("Daft Punk", request?.hints?.artist)
        assertNull(request?.structuredKind)
        val genre = Bundle().apply {
            putString(MediaStore.EXTRA_MEDIA_FOCUS, MediaStore.Audio.Genres.ENTRY_CONTENT_TYPE)
        }
        assertEquals(NamedMediaKind.Genre, androidVoicePlayRequest("jazz", genre).hints.focus)
        assertNull(androidVoicePlayRequest(null, null).hints.focus)
        assertEquals("", androidVoicePlayRequest(null, null).query)
    }

    @Test fun packagedCapabilitiesTargetTheInstalledApp() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val names = mutableSetOf<String>()
        context.resources.getXml(R.xml.shortcuts).use { parser ->
            while (parser.eventType != XmlPullParser.END_DOCUMENT) {
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "capability") {
                    parser.getAttributeValue("http://schemas.android.com/apk/res/android", "name")?.let(names::add)
                }
                if (parser.eventType == XmlPullParser.START_TAG && parser.name == "intent") {
                    assertEquals(context.packageName,
                        parser.getAttributeValue("http://schemas.android.com/apk/res/android", "targetPackage"))
                }
                parser.next()
            }
        }
        assertEquals(4, names.size)
        assertTrue(names.all { it.startsWith("custom.actions.intent.PLAY_") })
    }
}
