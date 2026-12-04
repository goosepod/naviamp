package app.naviamp.domain.diagnostics

/** In-memory [NaviampLogFileStore] that records the largest size each file ever reached. */
class FakeNaviampLogFileStore : NaviampLogFileStore {
    val files = linkedMapOf<String, String>()
    val maxSizes = mutableMapOf<String, Long>()
    val calls = mutableListOf<String>()
    var failAll = false
    var failAppend = false

    private fun check(call: String) {
        calls += call
        if (failAll) throw IllegalStateException("store unavailable")
    }

    override fun append(name: String, text: String) {
        check("append:$name")
        if (failAppend) throw IllegalStateException("disk full")
        files[name] = (files[name] ?: "") + text
        val size = files.getValue(name).encodeToByteArray().size.toLong()
        maxSizes[name] = maxOf(maxSizes[name] ?: 0, size)
    }

    override fun read(name: String, maxBytes: Int): String? {
        check("read:$name")
        val text = files[name] ?: return null
        val bytes = text.encodeToByteArray()
        return if (bytes.size <= maxBytes) text else bytes.copyOfRange(bytes.size - maxBytes, bytes.size).decodeToString()
    }

    override fun size(name: String): Long {
        check("size:$name")
        return files[name]?.encodeToByteArray()?.size?.toLong() ?: 0
    }

    override fun rename(from: String, to: String) {
        check("rename:$from:$to")
        files.remove(from)?.let { files[to] = it }
    }

    override fun replaceAtomically(name: String, text: String) {
        check("replace:$name")
        files[name] = text
    }

    override fun delete(name: String) {
        check("delete:$name")
        files.remove(name)
    }
}
