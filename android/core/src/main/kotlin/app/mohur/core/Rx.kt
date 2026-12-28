package app.mohur.core

import java.util.regex.Pattern

/** Precompiled, case-insensitive pattern. */
internal class Rx(pattern: String) {
    private val re = Pattern.compile(pattern, Pattern.CASE_INSENSITIVE)

    class Hit(val start: Int, val end: Int, private val groups: List<String?>) {
        fun group(i: Int) = groups.getOrNull(i)
    }

    fun first(s: String): Hit? = re.matcher(s).let { if (it.find()) it.hit() else null }
    fun all(s: String): List<Hit> = buildList { val m = re.matcher(s); while (m.find()) add(m.hit()) }
    fun test(s: String) = re.matcher(s).find()
    fun replace(s: String, by: String): String = re.matcher(s).replaceAll(by)

    private fun java.util.regex.Matcher.hit() = Hit(start(), end(), (0..groupCount()).map { group(it) })
}

/** FNV-1a over the words of a text, so spacing and capitals make no difference. */
internal fun fingerprint(text: String): Long {
    var h = 0xcbf29ce484222325uL
    for (b in text.lowercase().split(whitespace).filter { it.isNotEmpty() }.joinToString(" ").encodeToByteArray()) {
        h = (h xor (b.toLong() and 0xff).toULong()) * 0x100000001b3uL
    }
    return h.toLong()
}

internal val whitespace = Regex("\\s+")

/** The same for one text on every phone it is moved to. */
fun messageId(date: Long, text: String) = "$date:${fingerprint(text).toULong().toString(16)}"
