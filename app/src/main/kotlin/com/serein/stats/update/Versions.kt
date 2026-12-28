package com.serein.stats.update

/**
 * Compares Serein versions: "1.0.0-202612121200" (stable), "1.0.0-dev.202612121130" (test build)
 * and plain "1.0.0". The base version (1.0.0, number by number) decides first; within the same
 * base the later timestamp (yyyyMMddHHmm) wins, whether it's a test build or not. A plain base
 * with no timestamp is the oldest of its base.
 */
object Versions {
    /** Test builds from develop are the "-dev." ones. */
    fun isTestBuild(version: String): Boolean = "-dev" in version

    /** The highest of [versions], leaving out test builds unless [testBuilds] is set. */
    fun newest(versions: List<String>, testBuilds: Boolean): String? =
        versions.filter { testBuilds || !isTestBuild(it) }.maxWithOrNull(::compare)

    fun isNewer(a: String, b: String): Boolean = compare(a, b) > 0

    fun compare(a: String, b: String): Int {
        val (baseA, timeA) = split(a)
        val (baseB, timeB) = split(b)
        for (i in 0 until maxOf(baseA.size, baseB.size)) {
            val d = baseA.getOrElse(i) { 0L }.compareTo(baseB.getOrElse(i) { 0L })
            if (d != 0) return d
        }
        return timeA.compareTo(timeB)
    }

    /** The base version's numbers, and the timestamp after it (0 if there is none). */
    private fun split(v: String): Pair<List<Long>, Long> {
        val clean = v.trim().removePrefix("v").removePrefix("V")
        val numbers = clean.substringBefore('-').split('.')
            .map { part -> part.takeWhile { it.isDigit() }.toLongOrNull() ?: 0L }
        val time = clean.substringAfter('-', "").split('.', '-')
            .lastOrNull { it.isNotEmpty() && it.all(Char::isDigit) }?.toLongOrNull() ?: 0L
        return numbers to time
    }
}
