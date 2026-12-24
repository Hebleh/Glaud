package app.glaud.ai

import app.glaud.Transcript
import app.glaud.store.Recording

/** Summarizes recordings of any length within a small model's limited context. */
class Summarizer(private val model: LanguageModel, contextTokens: Int) {
    private val inputTokens = contextTokens - PROMPT_TOKENS - ANSWER_TOKENS

    suspend fun summarize(recording: Recording, transcript: Transcript, onProgress: (Float) -> Unit = {}): String {
        var pieces = split(transcriptLines(transcript, recording.marks, recording.gaps), inputTokens)
        if (pieces.isEmpty()) return ""
        var stage: Stage = Stage.Whole
        var round = 0
        while (pieces.size > 1) {
            check(round++ < 4) { "The recording is too long to summarize" }
            val total = pieces.size
            val notes = pieces.mapIndexed { i, piece ->
                val note = model.generate(buildSummaryPrompt(recording, piece, Stage.Part(i + 1, total)), PART_TOKENS)
                onProgress((i + 1f) / (total + 1))
                "Part ${i + 1}:\n$note"
            }
            pieces = split(notes.flatMap { it.lines() }, inputTokens)
            stage = Stage.Combine
        }
        return plainFormulas(model.generate(buildSummaryPrompt(recording, pieces.single(), stage), ANSWER_TOKENS)).also { onProgress(1f) }
    }

    internal companion object {
        const val PROMPT_TOKENS = 500
        const val ANSWER_TOKENS = 1_500
        const val PART_TOKENS = 700

        /** Deliberately pessimistic: English averages four characters per token, timestamps and other languages fewer. */
        fun estimateTokens(text: String) = (text.length * 10 + text.count { it.code >= 0x2E80 } * 20) / 30 + 1

        /** Packs whole lines into evenly sized pieces, so the last one is not a tiny leftover. */
        fun split(lines: List<String>, maxTokens: Int): List<String> {
            val fitting = lines.flatMap { line ->
                if (estimateTokens(line) <= maxTokens) listOf(line) else line.chunked(maxTokens)
            }
            val total = fitting.sumOf { estimateTokens(it) }
            if (total == 0 || fitting.all { it.isBlank() }) return emptyList()
            val target = total / ((total + maxTokens - 1) / maxTokens)
            val pieces = ArrayList<String>()
            val current = StringBuilder()
            var tokens = 0
            for (line in fitting) {
                val cost = estimateTokens(line)
                if (current.isNotEmpty() && (tokens + cost > maxTokens || tokens >= target)) {
                    pieces += current.toString()
                    current.clear()
                    tokens = 0
                }
                if (current.isNotEmpty()) current.append('\n')
                current.append(line)
                tokens += cost
            }
            pieces += current.toString()
            return pieces
        }
    }
}
