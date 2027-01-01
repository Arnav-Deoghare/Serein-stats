package com.serein.desktop.mac

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

/** An app coming to the front of a device, or leaving it. [at] is in milliseconds since 1970. */
internal data class Switch(val at: Long, val app: String, val inFront: Boolean)

/** Apple's files don't look the way they did when this was written. */
internal class UnknownFormat(message: String) : Exception(message)

/**
 * Reads the files in which macOS keeps app switches for Screen Time. Apple doesn't document them. The
 * layout is as open-source readers describe it (ccl-segb, biome-screentime-exporter, screentime).
 *
 * A file is a list of records, each with a checksum, and a table at the end that says where each
 * record ends. Older systems have a header in front of each record instead.
 */
internal fun readSwitches(file: ByteArray): List<Switch> = records(file).mapNotNull(::switchIn)

private const val LIVE = 1
private const val EMPTY = 4

private fun records(bytes: ByteArray): List<ByteArray> {
    val file = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
    fun signed(at: Int) = bytes.size >= at + 4 && String(bytes, at, 4, Charsets.ISO_8859_1) == "SEGB"
    return if (signed(0) && bytes.size >= 32) newer(file) else if (signed(52)) older(file) else emptyList()
}

private fun newer(file: ByteBuffer): List<ByteArray> {
    val count = file.getInt(4)
    val table = file.capacity() - 16L * count
    if (count < 0 || table < 32) throw UnknownFormat("The table of records doesn't fit in the file.")
    class Entry(val end: Int, val state: Int)
    val entries = (0 until count).map { Entry(file.getInt((table + 16L * it).toInt()), file.getInt((table + 16L * it + 4).toInt())) }
        .filter { it.end > 0 && it.state != EMPTY }.sortedBy { it.end }
    val found = mutableListOf<ByteArray>()
    var live = 0
    var damaged = 0
    var start = 32
    for (entry in entries) {
        val end = 32L + entry.end
        if (end > table) throw UnknownFormat("A record ends outside the file.")
        // Two entries can name the same record, such as one that was deleted after it was written.
        if (end - start < 8) continue
        if (entry.state == LIVE) {
            live++
            val record = ByteArray(end.toInt() - start - 8).also { file.get(start + 8, it) }
            if (CRC32().apply { update(record) }.value == file.getInt(start).toLong() and 0xFFFFFFFFL) found += record else damaged++
        }
        start = (end.toInt() + 3) and 3.inv()
    }
    // A record can be half written. Many of them mean that this reads the file wrongly.
    if (damaged > maxOf(3, live / 20)) throw UnknownFormat("$damaged of $live records have a wrong checksum.")
    return found
}

private fun older(file: ByteBuffer): List<ByteArray> = buildList {
    val end = minOf(file.getInt(0), file.capacity())
    var at = 56
    while (at + 32 <= end) {
        val length = file.getInt(at)
        if (length <= 0 || length > end - at - 32) break
        if (file.getInt(at + 4) == LIVE) add(ByteArray(length).also { file.get(at + 32, it) })
        at = (at + 32 + length + 7) and 7.inv()
    }
}

/** A record is a protobuf message: 3 says whether the app came or left, 4 when (in seconds since 2001), and 6 which app. */
private fun switchIn(record: ByteArray): Switch? = try {
    val message = ByteBuffer.wrap(record).order(ByteOrder.LITTLE_ENDIAN)
    var came: Long? = null
    var at: Double? = null
    var app: String? = null
    while (message.hasRemaining()) {
        val key = message.varint().toInt()
        when (key and 7) {
            0 -> message.varint().let { if (key shr 3 == 3) came = it }
            1 -> message.getDouble().let { if (key shr 3 == 4) at = it }
            2 -> ByteArray(Math.toIntExact(message.varint())).let { message.get(it); if (key shr 3 == 6) app = String(it) }
            5 -> message.getInt()
            else -> error("unknown kind of field")
        }
    }
    val seconds = at?.takeIf { it in EARLIEST..LATEST }
    if (came == null || seconds == null || app.isNullOrBlank()) null else Switch(((seconds + SECONDS_TO_2001) * 1000).toLong(), app!!, came != 0L)
} catch (e: RuntimeException) {
    null   // not a switch
}

private fun ByteBuffer.varint(): Long {
    var value = 0L
    for (shift in 0..63 step 7) {
        val next = get().toLong()
        value = value or ((next and 0x7F) shl shift)
        if (next >= 0) return value
    }
    error("a number without an end")
}

private const val SECONDS_TO_2001 = 978_307_200.0
// 2013 to 2042. Anything else isn't a time.
private const val EARLIEST = 4.0e8
private const val LATEST = 1.3e9
