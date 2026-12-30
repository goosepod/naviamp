package app.naviamp.domain.settings

import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.descriptors.StructureKind
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

@Serializable
data class SettingsSyncRuntimeState(
    val lastLocalUpdateEpochMillis: Long = 0L,
    /** The version of the shared file this device last read or wrote; 0 before the first sync. */
    val lastAppliedSyncUpdateEpochMillis: Long = 0L,
    /** This device's settings as of that sync, which shows what has changed here since. */
    val settingsAtLastSync: SettingsSyncDocument? = null,
) {
    fun normalized(): SettingsSyncRuntimeState =
        copy(
            lastLocalUpdateEpochMillis = lastLocalUpdateEpochMillis.coerceAtLeast(0L),
            lastAppliedSyncUpdateEpochMillis = lastAppliedSyncUpdateEpochMillis.coerceAtLeast(0L),
        )
}

/** What one sync has to do: write [documentToWrite] if there is one, then finish the plan. */
class SettingsSyncPlan internal constructor(
    val kind: SettingsSyncOperationKind,
    val documentToWrite: SettingsSyncDocument? = null,
    /** This device's settings when the plan was made. */
    internal val local: SettingsSyncDocument? = null,
    /** The version of the shared file once the plan is finished. */
    internal val version: Long = 0L,
    internal val documentToApply: SettingsSyncDocument? = null,
)

data class SettingsSyncOperationResult(
    val kind: SettingsSyncOperationKind,
    /** What was applied to this device, if its settings changed. */
    val appliedDocument: SettingsSyncDocument? = null,
    /** An import needs the user's password because no saved connection already holds credentials. */
    val needsCredentials: Boolean = false,
)

enum class SettingsSyncOperationKind {
    Imported,
    Exported,
    NoOp,
    UnsupportedSyncFile,

    /** Both sides have settings and nothing shows which are wanted, so the listener has to say. */
    NeedsSetupChoice,
}

/**
 * Decides what a sync does. The shared file counts as changed when its version is not the one this
 * device last saw, so devices whose clocks disagree still notice each other's changes.
 */
class SettingsSyncCoordinator(
    private val state: () -> SettingsSyncRuntimeState,
    private val saveState: (SettingsSyncRuntimeState) -> Unit,
    private val nowEpochMillis: () -> Long,
    private val buildLocalDocument: (Long) -> SettingsSyncDocument,
    private val applyDocument: (SettingsSyncDocument) -> Unit,
    private val persistenceTransaction: (() -> Unit) -> Unit = { it() },
    private val afterDocumentApplied: (SettingsSyncDocument) -> Unit = {},
    private val importNeedsCredentials: (SettingsSyncDocument) -> Boolean = { it.serverProfiles.isNotEmpty() },
) {
    private fun nextTimestamp(after: Long = state().lastLocalUpdateEpochMillis): Long =
        nowEpochMillis().coerceAtLeast(maxOf(after, state().lastLocalUpdateEpochMillis) + 1L)

    fun markLocalChanged() {
        saveState(state().copy(lastLocalUpdateEpochMillis = nextTimestamp()).normalized())
    }

    /** For another folder, or cleared data: the last sync no longer shows what changed here. */
    fun forgetLastSync() {
        saveState(state().copy(lastAppliedSyncUpdateEpochMillis = 0L, settingsAtLastSync = null))
    }

    val hasSynced: Boolean get() = state().lastAppliedSyncUpdateEpochMillis > 0L

    /**
     * Plans how this device and the shared file, [synced], come together; null when there is no file
     * yet. The file is written before anything is applied here, so a failed write changes nothing.
     */
    fun planSync(synced: SettingsSyncDocument?): SettingsSyncPlan {
        if (synced == null) return planExport()
        if (!synced.isSupported()) return SettingsSyncPlan(SettingsSyncOperationKind.UnsupportedSyncFile)
        val runtime = state()
        val local = buildLocalDocument(nextTimestamp(after = synced.updatedAtEpochMillis))
        val fileChanged = runtime.lastAppliedSyncUpdateEpochMillis == 0L ||
            synced.updatedAtEpochMillis != runtime.lastAppliedSyncUpdateEpochMillis
        val base = when {
            runtime.settingsAtLastSync != null -> runtime.settingsAtLastSync
            // Earlier versions recorded when they last synced, but not the settings of that moment.
            !fileChanged || local.hasSameSettingsAs(synced) -> synced
            runtime.lastLocalUpdateEpochMillis <= runtime.lastAppliedSyncUpdateEpochMillis -> local
            else -> return SettingsSyncPlan(SettingsSyncOperationKind.NeedsSetupChoice)
        }
        val combined = synced.withLocalChanges(base = base, local = local)
        val write = combined.takeUnless { it.hasSameSettingsAs(synced) }?.copy(
            updatedAtEpochMillis = local.updatedAtEpochMillis,
            lastWriterDeviceId = local.lastWriterDeviceId,
        )
        val apply = combined.takeIf { fileChanged && (it.preferences != local.preferences || it.serversMissingFrom(local).isNotEmpty()) }
        return SettingsSyncPlan(
            kind = when {
                write != null -> SettingsSyncOperationKind.Exported
                apply != null -> SettingsSyncOperationKind.Imported
                else -> SettingsSyncOperationKind.NoOp
            },
            documentToWrite = write,
            local = local,
            version = (write ?: synced).updatedAtEpochMillis,
            documentToApply = apply,
        )
    }

    /** Writes this device's settings over [replacing], unless a newer Naviamp version wrote it. */
    fun planExport(replacing: SettingsSyncDocument? = null): SettingsSyncPlan {
        if (replacing?.isSupported() == false) return SettingsSyncPlan(SettingsSyncOperationKind.UnsupportedSyncFile)
        val local = buildLocalDocument(nextTimestamp(after = replacing?.updatedAtEpochMillis ?: 0L))
        return SettingsSyncPlan(
            kind = SettingsSyncOperationKind.Exported,
            documentToWrite = local,
            local = local,
            version = local.updatedAtEpochMillis,
        )
    }

    /** Applies and records [plan] once its document, if any, is written. */
    fun finish(plan: SettingsSyncPlan): SettingsSyncOperationResult {
        val planned = plan.local ?: return SettingsSyncOperationResult(plan.kind)
        val combined = plan.documentToApply
        if (combined == null) {
            markSynced(plan.version, planned)
            return SettingsSyncOperationResult(plan.kind)
        }
        // A setting may have changed here since the plan was made, while the file was written.
        val now = buildLocalDocument(plan.version)
        val document = combined.withLocalChanges(base = planned, local = now).let {
            // A sync only adds servers. How this device reaches one it already has, with its own
            // certificates and sign-in, changes only when the listener imports.
            it.copy(serverProfiles = it.serversMissingFrom(now))
        }
        return apply(document) {
            // Leaves out what changed meanwhile, so the next sync still sends it.
            markSynced(plan.version, buildLocalDocument(plan.version).withLocalChanges(base = now, local = planned))
        }.copy(kind = plan.kind)
    }

    /** Replaces this device's settings with the shared file's. */
    fun applySyncedDocument(document: SettingsSyncDocument): SettingsSyncOperationResult = apply(document) {
        markSynced(document.updatedAtEpochMillis, buildLocalDocument(document.updatedAtEpochMillis))
    }

    /** Applies settings that did not come from the shared file, which still has to receive them. */
    fun applyOtherDocument(document: SettingsSyncDocument): SettingsSyncOperationResult = apply(document, ::markLocalChanged)

    private fun apply(document: SettingsSyncDocument, record: () -> Unit): SettingsSyncOperationResult {
        if (!document.isSupported()) return SettingsSyncOperationResult(SettingsSyncOperationKind.UnsupportedSyncFile)
        persistenceTransaction {
            applyDocument(document)
            record()
        }
        afterDocumentApplied(document)
        return SettingsSyncOperationResult(
            kind = SettingsSyncOperationKind.Imported,
            appliedDocument = document,
            needsCredentials = importNeedsCredentials(document),
        )
    }

    private fun markSynced(version: Long, settings: SettingsSyncDocument) {
        saveState(
            state().copy(
                lastLocalUpdateEpochMillis = version,
                lastAppliedSyncUpdateEpochMillis = version,
                settingsAtLastSync = settings,
            ).normalized(),
        )
    }

    private fun SettingsSyncDocument.isSupported() = schemaVersion <= CurrentSettingsSyncSchemaVersion
}

private fun SettingsSyncDocument.hasSameSettingsAs(other: SettingsSyncDocument): Boolean =
    preferences == other.preferences && serversByAccount() == other.serversByAccount()

/** A server on its provider, address and user. Devices order their servers and assign ids themselves. */
private data class SettingsSyncAccount(val providerId: String, val url: String, val username: String)

private fun SettingsSyncServerProfile.account() = SettingsSyncAccount(providerId, primaryUrl, username)

private fun SettingsSyncDocument.serversByAccount(): Map<SettingsSyncAccount, Set<SettingsSyncServerProfile>> =
    serverProfiles.groupBy({ it.account() }, { it.copy(id = "") }).mapValues { it.value.toSet() }

private fun SettingsSyncDocument.serversMissingFrom(other: SettingsSyncDocument): List<SettingsSyncServerProfile> {
    val accounts = other.serverProfiles.map { it.account() }.toSet()
    return serverProfiles.filter { it.account() !in accounts }
}

/**
 * This shared document with every setting and server that [local] changed since [base]. Another list
 * is one setting. What the shared file does not mention, because an earlier version without the
 * setting wrote it, keeps the value it has here.
 */
internal fun SettingsSyncDocument.withLocalChanges(
    base: SettingsSyncDocument,
    local: SettingsSyncDocument,
): SettingsSyncDocument {
    val serializer = SettingsSyncPreferences.serializer()
    fun SettingsSyncDocument.json() = SettingsSyncJson.format.encodeToJsonElement(serializer, preferences.normalized())
    val shared = json().keepingUnmentioned(serializer.descriptor, readFrom?.get("preferences"), local.json())
    val combined = requireNotNull(combine(base.json(), local.json(), shared))
    val localServers = local.serversByAccount()
    val changedAccounts = (base.serversByAccount().let { before -> (before.keys + localServers.keys).filter { before[it] != localServers[it] } }).toSet()
    return copy(
        serverProfiles = serverProfiles.filter { it.account() !in changedAccounts } +
            local.serverProfiles.filter { it.account() in changedAccounts },
        preferences = SettingsSyncJson.format.decodeFromJsonElement(serializer, combined).normalized(),
    )
}

/** This value with each property that [mentioned] lacks taken from [local]. A map entry it lacks was removed. */
private fun JsonElement.keepingUnmentioned(
    type: SerialDescriptor,
    mentioned: JsonElement?,
    local: JsonElement?,
): JsonElement {
    if (type.kind != StructureKind.CLASS || this !is JsonObject || mentioned !is JsonObject || local !is JsonObject) return this
    return JsonObject(
        mapValues { (name, value) ->
            val index = type.getElementIndex(name)
            when {
                name !in mentioned -> local[name] ?: value
                index < 0 -> value
                else -> value.keepingUnmentioned(type.getElementDescriptor(index), mentioned[name], local[name])
            }
        },
    )
}

/** Null stands for an entry that is not there, such as one removed from a map. */
private fun combine(base: JsonElement?, local: JsonElement?, shared: JsonElement?): JsonElement? = when {
    local == base -> shared
    base is JsonObject && local is JsonObject && shared is JsonObject -> JsonObject(
        buildMap {
            (shared.keys + local.keys).forEach { key ->
                combine(base[key], local[key], shared[key])?.let { put(key, it) }
            }
        },
    )
    else -> local
}
