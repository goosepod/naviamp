package app.naviamp.app

import app.naviamp.domain.connect.NaviampConnectCapability
import app.naviamp.domain.connect.NaviampConnectTrustRecord
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put

/** Narrow durable-string effect. Core owns the Connect trust schema and update policy. */
fun interface NaviampConnectTrustStorageEffect {
    fun write(value: String)

    fun read(): String? = null
}

/** Core-owned durable trust repository shared by every host. */
class NaviampConnectTrustRepository(
    private val storage: NaviampConnectTrustStorageEffect,
) {
    fun load(): List<NaviampConnectTrustRecord> = loadState().records
        .distinctBy { it.peerDevice.deviceId }
        .sortedByDescending(NaviampConnectTrustRecord::pairedAtEpochMillis)

    fun selfName(): String? = loadState().selfName

    /** The trusted device the user last chose to play on; null when This device was chosen or none yet. */
    fun loadLastOutput(): String? = loadState().lastOutputDeviceId

    fun saveLastOutput(id: String?) {
        write(loadState().copy(lastOutputDeviceId = id?.takeIf(String::isNotBlank)))
    }

    fun setSelfName(name: String?): String? {
        val normalized = normalizeDeviceName(name)
        write(loadState().copy(selfName = normalized))
        return normalized
    }

    fun setAlias(trustedDeviceId: String, alias: String?): List<NaviampConnectTrustRecord> {
        val normalized = normalizeDeviceName(alias)
        val state = loadState()
        val updated = state.records.map { record ->
            if (record.trustedDeviceId == trustedDeviceId) record.copy(localAlias = normalized) else record
        }
        write(state.copy(records = updated))
        return updated
    }

    fun upsert(record: NaviampConnectTrustRecord): List<NaviampConnectTrustRecord> {
        val state = loadState()
        val previous = state.records.firstOrNull {
            it.trustedDeviceId == record.trustedDeviceId || it.peerDevice.deviceId == record.peerDevice.deviceId
        }
        val merged = record.copy(localAlias = previous?.localAlias ?: record.localAlias)
        val updated = (state.records.filterNot {
            it.trustedDeviceId == record.trustedDeviceId ||
                it.peerDevice.deviceId == record.peerDevice.deviceId
        } + merged)
            .sortedByDescending(NaviampConnectTrustRecord::pairedAtEpochMillis)
        write(state.copy(records = updated))
        return updated
    }

    fun remove(trustedDeviceId: String): List<NaviampConnectTrustRecord> {
        val state = loadState()
        val updated = state.records.filterNot { it.trustedDeviceId == trustedDeviceId }
        write(state.copy(records = updated))
        return updated
    }

    private fun loadState(): NaviampConnectTrustState {
        val value = storage.read()?.takeIf(String::isNotBlank) ?: return NaviampConnectTrustState()
        return if (value.trimStart().startsWith("[")) {
            NaviampConnectTrustState(
                records = runCatching {
                    decodeRecords(json.parseToJsonElement(value))
                }.getOrNull().orEmpty(),
            )
        } else {
            runCatching {
                val root = json.parseToJsonElement(value).jsonObject
                NaviampConnectTrustState(
                    selfName = root["selfName"]?.jsonPrimitive?.content?.takeIf(String::isNotBlank),
                    lastOutputDeviceId = (root["lastOutputDeviceId"] as? kotlinx.serialization.json.JsonPrimitive)
                        ?.takeIf { it.isString }?.content?.takeIf(String::isNotBlank),
                    records = root["records"]?.let {
                        decodeRecords(it)
                    }.orEmpty(),
                )
            }.getOrNull() ?: NaviampConnectTrustState()
        }
    }

    private fun write(state: NaviampConnectTrustState) {
        storage.write(
            buildJsonObject {
                state.selfName?.let { put("selfName", it) }
                state.lastOutputDeviceId?.let { put("lastOutputDeviceId", it) }
                put("records", encodeRecords(state.records))
            }.toString(),
        )
    }

    private companion object {
        val json = Json { ignoreUnknownKeys = true }

        /**
         * Release 2.12 and earlier cannot decode the Presence capability value and would then read
         * the whole store as empty and overwrite every trust on its next write. Presence support is
         * stored instead as an additive endpoint field, which those releases ignore.
         */
        const val PresenceSupportKey = "answersPresence"
        val PresenceCapabilityValue: JsonPrimitive =
            json.encodeToJsonElement(NaviampConnectCapability.Presence) as JsonPrimitive

        fun encodeRecords(records: List<NaviampConnectTrustRecord>): JsonArray = JsonArray(
            json.encodeToJsonElement(records).jsonArray.map { record -> record.mapEndpoint(::storePresenceSupport) },
        )

        fun decodeRecords(element: JsonElement): List<NaviampConnectTrustRecord> = json.decodeFromJsonElement(
            JsonArray(element.jsonArray.map { record -> record.mapEndpoint(::loadPresenceSupport) }),
        )

        fun JsonElement.mapEndpoint(transform: (JsonObject) -> JsonObject): JsonElement {
            val record = this as? JsonObject ?: return this
            val endpoint = record["lastKnownEndpoint"] as? JsonObject ?: return this
            return JsonObject(record + ("lastKnownEndpoint" to transform(endpoint)))
        }

        fun storePresenceSupport(endpoint: JsonObject): JsonObject {
            val advertisement = endpoint["advertisement"] as? JsonObject ?: return endpoint
            val capabilities = advertisement["capabilities"] as? JsonArray ?: return endpoint
            if (PresenceCapabilityValue !in capabilities) return endpoint
            val stored = JsonObject(advertisement + ("capabilities" to JsonArray(capabilities - PresenceCapabilityValue)))
            return JsonObject(endpoint + ("advertisement" to stored) + (PresenceSupportKey to JsonPrimitive(true)))
        }

        fun loadPresenceSupport(endpoint: JsonObject): JsonObject {
            val supported = (endpoint[PresenceSupportKey] as? JsonPrimitive)?.booleanOrNull == true
            val advertisement = endpoint["advertisement"] as? JsonObject
            val capabilities = advertisement?.get("capabilities") as? JsonArray
            if (!supported || advertisement == null || capabilities == null || PresenceCapabilityValue in capabilities) {
                return endpoint
            }
            return JsonObject(endpoint + ("advertisement" to JsonObject(advertisement + ("capabilities" to JsonArray(capabilities + PresenceCapabilityValue)))))
        }
    }
}

private data class NaviampConnectTrustState(
    val selfName: String? = null,
    val lastOutputDeviceId: String? = null,
    val records: List<NaviampConnectTrustRecord> = emptyList(),
)

internal fun normalizeDeviceName(value: String?): String? = value
    ?.trim()
    ?.also { require(it.length <= 64) { "Device names may contain at most 64 characters." } }
    ?.takeIf(String::isNotEmpty)
