package com.streamnext.app.data.extractor

/**
 * Dean Edwards p,a,c,k,e,d JavaScript unpacker supporting radices up to 95 (matching StreamFlix).
 * Optimized with O(1) ASCII lookup tables and integer Horner's method (zero heap allocations per token).
 */
class JsUnpacker(private val packedJS: String?) {

    fun detect(): Boolean {
        val js = packedJS ?: return false
        return DETECT_REGEX.containsMatchIn(js)
    }

    fun unpackAll(): List<String> {
        val js = packedJS ?: return emptyList()
        val results = mutableListOf<String>()
        PACKED_REGEX.findAll(js).forEach { match ->
            unpackMatch(match)?.let { results.add(it) }
        }
        return results
    }

    fun unpack(): String? {
        val js = packedJS ?: return null
        val match = PACKED_REGEX.find(js) ?: return null
        return unpackMatch(match)
    }

    private fun unpackMatch(match: MatchResult): String? {
        return runCatching {
            val payload = match.groupValues[1].replace("\\'", "'")
            val radix = match.groupValues[2].trim().toIntOrNull() ?: 36
            val count = match.groupValues[3].trim().toIntOrNull() ?: 0
            val symtab = match.groupValues[4].split("|")
            if (symtab.size != count) return null

            val unbase = Unbase(radix)
            val decoded = StringBuilder(payload)
            var replaceOffset = 0
            WORD_REGEX.findAll(payload).forEach { wordMatch ->
                val word = wordMatch.value
                val x = unbase.unbaseOrNull(word) ?: return@forEach
                val replacement = symtab.getOrNull(x)
                if (!replacement.isNullOrEmpty()) {
                    val start = wordMatch.range.first + replaceOffset
                    val end = wordMatch.range.last + 1 + replaceOffset
                    decoded.replace(start, end, replacement)
                    replaceOffset += replacement.length - word.length
                }
            }
            decoded.toString()
        }.getOrNull()
    }

    private class Unbase(private val radix: Int) {
        private val lookupTable: IntArray? = when {
            radix <= 36 -> null
            radix <= 62 -> ASCII_TABLE_62
            radix <= 95 -> ASCII_TABLE_95
            else -> null
        }

        fun unbaseOrNull(str: String): Int? {
            if (str.isEmpty()) return null
            val table = lookupTable ?: return str.toIntOrNull(radix.coerceIn(2, 36))
            var total = 0
            for (i in str.indices) {
                val code = str[i].code
                if (code >= 128) return null
                val digit = table[code]
                if (digit < 0 || digit >= radix) return null
                if (total > (Int.MAX_VALUE - digit) / radix) return null
                total = total * radix + digit
            }
            return total
        }

        companion object {
            private const val ALPHABET_62 =
                "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
            private const val ALPHABET_95 =
                " !\"#$%&'()*+,-./0123456789:;<=>?@ABCDEFGHIJKLMNOPQRSTUVWXYZ[\\]^_`abcdefghijklmnopqrstuvwxyz{|}~"

            private val ASCII_TABLE_62 = buildAsciiLookup(ALPHABET_62)
            private val ASCII_TABLE_95 = buildAsciiLookup(ALPHABET_95)

            private fun buildAsciiLookup(alphabet: String): IntArray {
                val table = IntArray(128) { -1 }
                for (i in alphabet.indices) {
                    val code = alphabet[i].code
                    if (code < 128) table[code] = i
                }
                return table
            }
        }
    }

    companion object {
        private val DETECT_REGEX = Regex("""eval\(\s*function\s*\(\s*p\s*,\s*a\s*,\s*c\s*,\s*k\s*,\s*e\s*,\s*[rd]""")
        private val PACKED_REGEX = Regex(
            """\}\s*\('(.*?)',\s*(\d+),\s*(\d+),\s*'(.*?)'\.split\('\|'\)""",
            setOf(RegexOption.DOT_MATCHES_ALL)
        )
        private val WORD_REGEX = Regex("""\b\w+\b""")
    }
}
