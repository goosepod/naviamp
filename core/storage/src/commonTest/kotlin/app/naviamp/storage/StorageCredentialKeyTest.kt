package app.naviamp.storage

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class StorageCredentialKeyTest {
    @Test
    fun existingKeyIsReturnedWithoutPreparingOrWriting() {
        val store = FakeKeyStore(stored = "abc")

        assertContentEquals("abc".encodeToByteArray(), load(store))
        assertEquals(listOf("read"), store.calls)
    }

    @Test
    fun firstRunCreatesAndStoresOneKey() {
        val store = FakeKeyStore()

        assertContentEquals("new".encodeToByteArray(), load(store))
        assertEquals("new", store.stored)
        assertContentEquals("new".encodeToByteArray(), load(store))
    }

    @Test
    fun unavailableOrLockedStoreNeverCreatesAKeyAndRecovers() {
        StorageCredentialServiceFailure.entries.forEach { reason ->
            val store = FakeKeyStore(stored = "abc", failure = reason)

            repeat(2) {
                assertEquals(reason, assertFailsWith<StorageCredentialServiceException> { load(store) }.reason)
            }
            assertEquals(listOf("read", "read"), store.calls)

            store.failure = null
            assertContentEquals("abc".encodeToByteArray(), load(store))
            assertEquals("abc", store.stored)
        }
    }

    @Test
    fun aKeyThatAppearsOnceTheStoreIsOpenIsKept() {
        // A closed keyring can hide its items, which reads as "no key" until it is unlocked.
        val store = FakeKeyStore(stored = "abc", hiddenUntilPrepared = true)

        assertContentEquals("abc".encodeToByteArray(), load(store))
        assertEquals(listOf("read", "prepare", "read"), store.calls)
        assertEquals("abc", store.stored)
    }

    @Test
    fun failingToOpenTheStoreWritesNothing() {
        val store = FakeKeyStore(stored = "abc", hiddenUntilPrepared = true, prepareFails = true)

        assertFailsWith<StorageCredentialServiceException> { load(store) }
        assertEquals(listOf("read", "prepare"), store.calls)
        assertEquals("abc", store.stored)
    }

    @Test
    fun aPresentButInvalidKeyIsReportedAndNeverReplaced() {
        listOf(false, true).forEach { hidden ->
            val store = FakeKeyStore(stored = "damaged", hiddenUntilPrepared = hidden)

            repeat(2) {
                assertEquals(
                    StorageCredentialServiceFailure.InvalidKey,
                    assertFailsWith<StorageCredentialServiceException> { load(store) }.reason,
                )
            }
            assertEquals("damaged", store.stored)
            assertEquals(false, "write" in store.calls)

            // Restoring the entry is enough to continue.
            store.stored = "abc"
            assertContentEquals("abc".encodeToByteArray(), load(store))
        }
    }

    private fun load(store: StorageCredentialKeyStore): ByteArray = loadOrCreateStorageCredentialKey(
        store = store,
        decode = { value -> value.encodeToByteArray().takeUnless { value == "damaged" } },
        generate = { "new".encodeToByteArray() },
        encode = ByteArray::decodeToString,
    )
}

private class FakeKeyStore(
    var stored: String? = null,
    var failure: StorageCredentialServiceFailure? = null,
    private var hiddenUntilPrepared: Boolean = false,
    private val prepareFails: Boolean = false,
) : StorageCredentialKeyStore {
    val calls = mutableListOf<String>()

    override fun read(): String? {
        calls += "read"
        failure?.let { throw StorageCredentialServiceException(it, "test") }
        return stored.takeUnless { hiddenUntilPrepared }
    }

    override fun prepareToCreate(): Boolean {
        calls += "prepare"
        if (prepareFails) throw StorageCredentialServiceException(StorageCredentialServiceFailure.Locked, "test")
        hiddenUntilPrepared = false
        return true
    }

    override fun write(value: String) {
        calls += "write"
        stored = value
    }
}
