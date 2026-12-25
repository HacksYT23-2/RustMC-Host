package dev.rustmchost

/** Ordering for version names like 0.4.3, v0.4.3-beta.1. No Android dependencies. */
object Versions {
    private val pattern = Regex("^v?(\\d{1,6}(?:\\.\\d{1,6}){0,3})(?:-([0-9A-Za-z.-]+))?$")

    fun valid(version: String) = pattern.matches(version)

    fun compare(a: String, b: String): Int {
        val x = requireNotNull(pattern.matchEntire(a)) { "Bad version: $a" }
        val y = requireNotNull(pattern.matchEntire(b)) { "Bad version: $b" }
        val left = x.groupValues[1].split('.').map { it.toInt() }
        val right = y.groupValues[1].split('.').map { it.toInt() }
        for (i in 0 until maxOf(left.size, right.size)) {
            val result = left.getOrElse(i) { 0 }.compareTo(right.getOrElse(i) { 0 })
            if (result != 0) return result
        }
        val p = x.groupValues[2]
        val q = y.groupValues[2]
        // A final release is newer than any pre-release of the same number.
        if (p.isEmpty() || q.isEmpty()) return q.length.coerceAtMost(1) - p.length.coerceAtMost(1)
        val first = p.split('.')
        val second = q.split('.')
        for (i in 0 until minOf(first.size, second.size)) {
            val m = first[i].toLongOrNull()
            val n = second[i].toLongOrNull()
            val result = when {
                m != null && n != null -> m.compareTo(n)
                m != null -> -1
                n != null -> 1
                else -> first[i].compareTo(second[i])
            }
            if (result != 0) return result
        }
        return first.size.compareTo(second.size)
    }
}
