package app.naviamp.provider.navidrome.v1

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonDecoder
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal val NavidromeApiV1Json: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
}

@Serializable
internal data class ApiV1ServerInfo(
    val product: String? = null,
    val serverVersion: String? = null,
    val specVersion: String? = null,
    val setupRequired: Boolean = false,
    val loginMethods: JsonObject = JsonObject(emptyMap()),
) {
    val supportsPasswordLogin: Boolean get() = "password" in loginMethods
}

internal object ApiV1CapabilitiesSerializer : KSerializer<ApiV1Capabilities> {
    private val delegate = MapSerializer(String.serializer(), Int.serializer())
    override val descriptor: SerialDescriptor = delegate.descriptor

    override fun deserialize(decoder: Decoder): ApiV1Capabilities {
        val root = (decoder as JsonDecoder).decodeJsonElement().jsonObject
        val modules = root.mapNotNull { (key, value) ->
            val version = runCatching { value.jsonObject["version"]?.jsonPrimitive?.int }.getOrNull()
            version?.let { key to it }
        }.toMap()
        return ApiV1Capabilities(modules)
    }

    /** Decode-only in practice: this encodes a flat module-to-version map, which differs from the wire format. */
    override fun serialize(encoder: Encoder, value: ApiV1Capabilities) {
        encoder.encodeSerializableValue(delegate, value.modules)
    }
}

@Serializable(with = ApiV1CapabilitiesSerializer::class)
internal data class ApiV1Capabilities(val modules: Map<String, Int>)

@Serializable
internal data class ApiV1EntityRef(val id: String, val name: String)

@Serializable
internal data class ApiV1Track(
    val id: String,
    val title: String,
    val release: ApiV1EntityRef? = null,
    val displayArtist: String? = null,
    val artists: List<ApiV1EntityRef> = emptyList(),
    val trackNumber: Int? = null,
    val discNumber: Int? = null,
    val year: Int? = null,
    val duration: Double = 0.0,
    val addedAt: String = "",
    val updatedAt: String = "",
)

@Serializable
internal data class ApiV1Release(
    val id: String,
    val name: String,
    val displayArtist: String? = null,
    val artists: List<ApiV1EntityRef> = emptyList(),
    val year: Int? = null,
    val trackCount: Int = 0,
    val duration: Double = 0.0,
    val compilation: Boolean = false,
    val explicitStatus: String = "",
    val addedAt: String = "",
    val updatedAt: String = "",
)

@Serializable
internal data class ApiV1Artist(
    val id: String,
    val name: String,
    val addedAt: String = "",
    val updatedAt: String = "",
)

@Serializable
internal data class ApiV1Page<T>(
    val items: List<T> = emptyList(),
    val total: Int? = null,
    val offset: Int = 0,
    val limit: Int = 0,
    val seed: String? = null,
)

@Serializable
internal data class ApiV1Item<T>(val item: T)

@Serializable
internal data class ApiV1AuthUser(
    val id: String,
    val username: String? = null,
    val name: String? = null,
    val isAdmin: Boolean = false,
)

@Serializable
internal data class ApiV1GrantCreated(val secret: String, val user: ApiV1AuthUser) {
    override fun toString(): String = "ApiV1GrantCreated(secret=<redacted>, user=$user)"
}
