package app.glaud.speech

private val NUMBERS = listOf("zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
private val FILLERS = setOf("um", "uh", "hmm", "mm", "mmhmm", "uhhuh", "ah", "er", "eh")

/** Words as spoken, without the differences in writing style that should not count as mistakes. */
fun plainWords(text: String): List<String> = text.lowercase()
    .replace(Regex("\\[[^]]*]"), " ") // [LAUGHTER] and the like
    .replace("by-product", "by product").replace("byproduct", "by product")
    .replace(Regex("['’]"), "").replace("%", " percent ").replace(Regex("[^a-z0-9 ]"), " ")
    .split(Regex("\\s+")).filter { it.isNotEmpty() && it !in FILLERS }
    .map { word -> word.toIntOrNull()?.let(NUMBERS::getOrNull) ?: if (word == "ok") "okay" else word }

class WordErrors(val words: Int, val missing: Int, val added: Int, val wrong: Int) {
    val rate = (missing + added + wrong).toDouble() / words
    override fun toString() = "%.1f%% word errors (%d words: %d missing, %d added, %d wrong)".format(rate * 100, words, missing, added, wrong)
}

fun compareWords(expected: List<String>, actual: List<String>): WordErrors {
    // Each cell holds the total errors so far and how many of them are missing and added words.
    var row = Array(actual.size + 1) { intArrayOf(it, 0, it) }
    for (word in expected) {
        val next = arrayOfNulls<IntArray>(actual.size + 1)
        next[0] = intArrayOf(row[0][0] + 1, row[0][1] + 1, 0)
        for (j in 1..actual.size) {
            val same = row[j - 1][0] + if (word == actual[j - 1]) 0 else 1
            val missing = row[j][0] + 1
            val added = next[j - 1]!![0] + 1
            next[j] = when (minOf(same, missing, added)) {
                same -> intArrayOf(same, row[j - 1][1], row[j - 1][2])
                missing -> intArrayOf(missing, row[j][1] + 1, row[j][2])
                else -> intArrayOf(added, next[j - 1]!![1], next[j - 1]!![2] + 1)
            }
        }
        @Suppress("UNCHECKED_CAST")
        row = next as Array<IntArray>
    }
    val (total, missing, added) = row.last()
    return WordErrors(expected.size, missing, added, total - missing - added)
}
