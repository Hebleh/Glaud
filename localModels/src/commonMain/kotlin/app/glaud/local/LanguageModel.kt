package app.glaud.local

import java.io.Closeable

interface LanguageModel : Closeable {
    /** How much it can read and write in one go. */
    val contextTokens: Int

    /** How many tokens [text] takes. Only an estimate, unless the model can count. */
    suspend fun count(text: String): Int = Summarizer.estimateTokens(text)

    /**
     * Answers one prompt. [onReading] tells how much of the prompt it has read, from 0 to 1, and [onText] receives the
     * answer so far as it is written.
     */
    suspend fun generate(prompt: String, maxTokens: Int, onReading: (Float) -> Unit = {}, onText: (String) -> Unit = {}): String
}
