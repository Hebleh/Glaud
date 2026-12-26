package app.glaud.speech

import java.io.File

/**
 * Names and terms in the way that sherpa-onnx wants them. It cuts them into the pieces that the speech model writes, and
 * prefers those whenever they fit the sound about as well as anything else.
 */
internal class WordList private constructor(
    /** Separated by slashes. */
    val text: String,
    /** All pieces of the model, each with its rank. */
    val pieces: File,
) {
    companion object {
        /** Tested from 3 to 8. More does not find more of them, it only makes the model skip more of the rest. */
        const val STRENGTH = 3f

        /** How many ways to go on with a sentence are followed at the same time. */
        const val PATHS = 4

        /** Null if the model cannot write any of the [terms], such as those in Chinese. */
        fun of(terms: List<String>, tokens: File): WordList? {
            val known = tokens.readLines().map { it.substringBeforeLast(' ') }
            val letters = known.flatMapTo(HashSet()) { it.toList() }
            // A single letter that the model does not know would make it ignore the whole list, and other signs have a meaning there.
            val usable = terms.map { term -> term.replace('’', '\'').map { if (it.isLetterOrDigit() || it == '\'') it else ' ' }.joinToString("").trim().replace(Regex(" +"), " ") }
                .filter { term -> term.isNotEmpty() && term.all { it == ' ' || it in letters } }
                .flatMap { listOf(it, it.replaceFirstChar(Char::uppercaseChar)) }.distinct() // it can start a sentence, too
            if (usable.isEmpty()) return null
            // The model numbers its pieces in the order in which it joins them. That is all it takes to cut a word like it does.
            val ranks = File(tokens.path + ".ranks")
            ranks.writeText(known.withIndex().joinToString("\n", postfix = "\n") { (rank, piece) -> "$piece\t${-rank}" })
            return WordList(usable.joinToString("/"), ranks)
        }
    }
}

/**
 * Takes the [terms] over from a [second] look at the same sound, and nothing else. Listening for them makes the model
 * skip or garble other words now and then, so wherever it has none of them to offer, the [first] text stays as it is.
 */
internal fun takeTerms(first: List<Word>, second: List<Word>, terms: List<String>): List<Word> {
    val wanted = terms.map(::lettersOf).filter { it.isNotEmpty() }
    val result = ArrayList<Word>()
    var a = 0
    var b = 0
    for ((i, j) in inBoth(first.map { lettersOf(it.text) }, second.map { lettersOf(it.text) }) + (first.size to second.size)) {
        val old = first.subList(a, i)
        val new = second.subList(b, j)
        val length = old.sumOf { lettersOf(it.text).length }
        val isAlike = new.sumOf { lettersOf(it.text).length } in (length + 1) / 2..length * 2 // otherwise something was skipped or made up
        if (old.isNotEmpty() && isAlike && wanted.any { new.contains(it) && !old.contains(it) }) {
            val time = old.first().startMs..old.last().endMs
            result += new.map { Word(it.text, it.startMs.coerceIn(time), it.endMs.coerceIn(time)) }
        } else {
            result += old
        }
        if (i < first.size) result += first[i]
        a = i + 1
        b = j + 1
    }
    return result
}

private fun lettersOf(text: String) = text.lowercase().filter(Char::isLetterOrDigit)

/** Whether a [term] comes up as whole words, however they are joined. */
private fun List<Word>.contains(term: String) = indices.any { start ->
    var letters = ""
    var next = start
    while (next < size && letters.length < term.length) letters += lettersOf(this[next++].text)
    letters == term
}

/** The words that both have, as pairs of positions, when as few words as possible are replaced, added or left out in between. */
private fun inBoth(a: List<String>, b: List<String>): List<Pair<Int, Int>> {
    val changes = Array(a.size + 1) { i -> IntArray(b.size + 1) { j -> maxOf(a.size - i, b.size - j) } } // from here to the end
    fun ifPaired(i: Int, j: Int) = changes[i + 1][j + 1] + if (a[i] == b[j]) 0 else 1
    for (i in a.indices.reversed()) for (j in b.indices.reversed()) changes[i][j] = minOf(ifPaired(i, j), changes[i + 1][j] + 1, changes[i][j + 1] + 1)
    val pairs = ArrayList<Pair<Int, Int>>()
    var i = 0
    var j = 0
    while (i < a.size && j < b.size) when (changes[i][j]) {
        ifPaired(i, j) -> {
            if (a[i] == b[j]) pairs += i to j
            i++
            j++
        }
        changes[i + 1][j] + 1 -> i++
        else -> j++
    }
    return pairs
}
