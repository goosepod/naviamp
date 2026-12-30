package app.naviamp.storage

import app.cash.sqldelight.Transacter

/**
 * Characters or bytes read from one stored value at a time. Android cannot read a row larger than
 * its 2 MB cursor window, and a character takes up to four bytes, so a part always fits.
 */
internal const val StoredPartLength = 256 * 1024L

/**
 * Reads a stored value that can grow with a library, playlist or image, in parts that every
 * platform can read. [readPart] receives a one-based start and a length for SQLite's `substr`.
 * SQLDelight types those two as text, so the queries cast them back to whole numbers.
 * Returns the rows holding the parts in order, or null when nothing is stored.
 */
internal fun <Row : Any> Transacter.readStoredParts(
    lengthOf: (Row) -> Int,
    partLength: Long = StoredPartLength,
    readPart: (start: String, length: String) -> Row?,
): List<Row>? {
    // Kotlin counts some characters as two, so a part shorter than requested is always the last one.
    fun Row.isLast() = lengthOf(this) < partLength
    fun part(start: Long) = readPart(start.toString(), partLength.toString())
    val only = part(1L) ?: return null
    if (only.isLast()) return listOf(only)
    // One transaction, so a replacement cannot be mixed into the value being read.
    return transactionWithResult {
        generateSequence(1L) { it + partLength }
            .map(::part)
            .takeWhileIncluding { it != null && !it.isLast() }
            .filterNotNull()
            .toList()
            .takeIf { it.isNotEmpty() }
    }
}

private fun <T> Sequence<T>.takeWhileIncluding(predicate: (T) -> Boolean): Sequence<T> = sequence {
    for (item in this@takeWhileIncluding) {
        yield(item)
        if (!predicate(item)) break
    }
}
