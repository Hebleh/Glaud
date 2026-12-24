package app.glaud.ai

import app.glaud.Transcript
import app.glaud.store.Recording

/**
 * Summarizes a recording in one go if it fits the model, and in parts otherwise. Tasks and deadlines are asked for
 * separately, because losing one of those is the worst mistake a summary can make.
 */
class Summarizer(private val model: LanguageModel) {
    private val inputTokens = model.contextTokens - PROMPT_TOKENS - ANSWER_TOKENS

    suspend fun summarize(recording: Recording, transcript: Transcript, onProgress: (Float) -> Unit = {}): String {
        var pieces = split(transcriptLines(transcript, recording.marks, recording.gaps), inputTokens)
        if (pieces.isEmpty()) return ""
        val calls = if (pieces.size == 1) 2 else pieces.size * 2 + 1
        var finished = 0
        suspend fun ask(content: String, stage: Stage, maxTokens: Int): String {
            // Reading takes most of the time on a phone, writing on a computer. Half each is close enough for a progress bar.
            fun report(done: Float) = onProgress(((finished + done) / calls).coerceAtMost(1f))
            val answer = model.generate(
                buildSummaryPrompt(recording, content, stage), maxTokens,
                onReading = { report(it / 2) }, onText = { report(0.5f + (it.length / 4f / maxTokens).coerceAtMost(1f) / 2) },
            )
            finished++
            report(0f)
            return answer
        }

        val tasks = ArrayList<String>()
        var stage: Stage = Stage.Whole
        var round = 0
        while (pieces.size > 1) {
            check(round++ < 4) { "The recording is too long to summarize" }
            val notes = pieces.mapIndexed { i, piece ->
                if (stage == Stage.Whole) tasks += tasksIn(ask(piece, Stage.Tasks, TASK_TOKENS))
                "Part ${i + 1}:\n" + ask(piece, Stage.Part(i + 1, pieces.size), PART_TOKENS)
            }
            pieces = split(notes.flatMap { it.lines() }, inputTokens)
            stage = Stage.Combine
        }
        if (stage == Stage.Whole) tasks += tasksIn(ask(pieces.single(), Stage.Tasks, TASK_TOKENS))
        val summary = ask(pieces.single(), stage, ANSWER_TOKENS)
        onProgress(1f)
        return plainFormulas(withTasks(summary, tasks, tasksHeading(recording.kind)))
    }

    internal companion object {
        const val PROMPT_TOKENS = 500
        const val ANSWER_TOKENS = 2_500
        const val PART_TOKENS = 900
        const val TASK_TOKENS = 500

        /** The list items in an answer to [Stage.Tasks]. */
        fun tasksIn(answer: String): List<String> = answer.lines().map { it.trim() }
            .filter { Regex("(?:[-*]|\\d+[.)]) .+").matches(it) }
            .map { "- [ ] " + it.replace(Regex("^(?:[-*]|\\d+[.)])\\s+(?:\\[[ xX]?]\\s*)?"), "") }
            .filterNot { NOTHING.matches(it.removePrefix("- [ ] ")) }

        /** How models say that there is nothing to list, although they were asked not to list that. */
        private val NOTHING = Regex("\\W*(?:none|nothing|n/a|no (?:\\w+ ){0,8}(?:mentioned|assigned|given|stated|discussed)\\b.*)\\W*", RegexOption.IGNORE_CASE)

        /** Puts [tasks] under [heading], in place of whatever the summary said there. */
        fun withTasks(summary: String, tasks: List<String>, heading: String): String {
            if (tasks.isEmpty()) return summary
            val section = "## $heading\n" + tasks.joinToString("\n")
            val lines = summary.lines()
            val from = lines.indexOfFirst { it.startsWith("#") && heading.lowercase() in it.lowercase() }
            if (from < 0) return summary.trimEnd() + "\n\n" + section
            val to = (from + 1..lines.lastIndex).firstOrNull { lines[it].startsWith("#") } ?: lines.size
            return (lines.take(from) + section.lines() + "" + lines.drop(to)).joinToString("\n").trimEnd()
        }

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
