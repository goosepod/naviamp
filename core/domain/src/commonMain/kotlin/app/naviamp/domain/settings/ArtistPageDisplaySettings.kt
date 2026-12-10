package app.naviamp.domain.settings

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** How the shared artist page presents its header. Standard is the long-standing layout. */
@Serializable(with = ArtistPageStyleSerializer::class)
enum class ArtistPageStyle { Standard, Immersive }

/** Portable artist page presentation; exported, imported and synced with the interface settings. */
@Serializable
data class ArtistPageDisplaySettings(
    val style: ArtistPageStyle = ArtistPageStyle.Standard,
    /** Use the artist's logo in place of the name when one is available (Immersive only). */
    val showArtistLogos: Boolean = true,
    /**
     * The user's own fanart.tv personal API key, sent as `client_key` alongside the project key so
     * newer images appear sooner. Blank means none. Synced by owner decision.
     */
    val fanartTvPersonalKey: String = "",
) {
    fun normalized(): ArtistPageDisplaySettings = copy(fanartTvPersonalKey = fanartTvPersonalKey.trim())

    /** The personal key is a credential and never appears in logs. */
    override fun toString(): String =
        "ArtistPageDisplaySettings(style=$style, showArtistLogos=$showArtistLogos, " +
            "fanartTvPersonalKey=${if (fanartTvPersonalKey.isBlank()) "<none>" else "<redacted>"})"
}

/** Styles added by newer versions import as Standard instead of failing the whole interface section. */
internal object ArtistPageStyleSerializer : KSerializer<ArtistPageStyle> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("app.naviamp.domain.settings.ArtistPageStyle", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: ArtistPageStyle) = encoder.encodeString(value.name)

    override fun deserialize(decoder: Decoder): ArtistPageStyle {
        val name = decoder.decodeString()
        return ArtistPageStyle.entries.firstOrNull { it.name == name } ?: ArtistPageStyle.Standard
    }
}
