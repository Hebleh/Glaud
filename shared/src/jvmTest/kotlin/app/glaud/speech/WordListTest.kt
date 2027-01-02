package app.glaud.speech

import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class WordListTest {
    private val folder = Files.createTempDirectory("glaud").toFile()
    private val tokens = folder.resolve("tokens.txt").apply { writeText("<unk> 0\n▁C 1\nim 2\na 3\nc 4\nC 5\ni 6\nm 7\nM 8\nn 9\nN 10\n' 11\n") }

    @AfterTest
    fun cleanUp() {
        folder.deleteRecursively()
    }

    private fun textOf(vararg words: String) = WordList.of(words.toList(), tokens)?.text

    @Test
    fun aWordCanAlsoStartASentence() {
        assertEquals("Cima/mimic/Mimic", textOf("Cima", "mimic"))
        assertEquals("Mac Cain/Man/Can'n/Mim", textOf("Mac-Cain", "Mac/Cain:", " Man, ", "Can’n", "Mim"))
    }

    /** The engine drops the whole list if it does not know a single letter in it. */
    @Test
    fun whatTheModelCannotWriteIsLeftOut() {
        assertEquals("Cima", textOf("Cima", "能量", "🙂", "", "Zug"))
        assertEquals(null, textOf("能量"))
        assertEquals(null, textOf())
    }

    @Test
    fun piecesAreRankedByTheirNumber() {
        val lines = WordList.of(listOf("Cima"), tokens)!!.pieces.readLines()
        assertEquals(listOf("<unk>\t0", "▁C\t-1", "im\t-2"), lines.take(3))
        assertEquals(12, lines.size)
    }
}
