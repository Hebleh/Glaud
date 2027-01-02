package app.glaud.local

import app.glaud.data.Recording
import app.glaud.data.Transcript
import app.glaud.data.formatTimestamp
import app.glaud.prompt.GROUP_HEADING
import app.glaud.prompt.buildSummaryPrompt
import app.glaud.prompt.pictureLabel
import app.glaud.prompt.tasksHeading
import app.glaud.prompt.transcriptLines

/**
 * Summarizes a recording in one go if it fits the model, and in parts otherwise. Tasks and deadlines are asked for
 * separately, because losing one of those is the worst mistake a summary can make.
 */
class Summarizer(private val model: LanguageModel) {
    suspend fun summarize(whole: Recording, transcript: Transcript, onProgress: (Float) -> Unit = {}): String {
        val lines = transcriptLines(transcript, whole)
        // Small models write about every term on the list, also about those that nobody mentioned.
        val recording = whole.copy(folder = whole.folder?.let { folder -> folder.copy(terms = folder.terms.filter { isSaid(it, lines) }) })
        val room = model.contextTokens - PROMPT_TOKENS - ANSWER_TOKENS - mostTokens(recording.terms.joinToString())
        var pieces = pieces(lines, room)
        if (transcript.segments.isEmpty() || pieces.isEmpty()) return "" // models make something up from pictures alone
        val calls = if (pieces.size == 1) 2 else pieces.size * 2 + 1
        var finished = 0
        suspend fun ask(prompt: String, maxTokens: Int): String {
            // Reading takes most of the time on a phone, writing on a computer. Half each is close enough for a progress bar.
            fun report(done: Float) = onProgress(((finished + done) / calls).coerceAtMost(1f))
            val answer = model.generate(
                prompt, maxTokens,
                onReading = { report(it / 2) }, onText = { report(0.5f + (it.length / 4f / maxTokens).coerceAtMost(1f) / 2) },
            )
            finished++
            report(0f)
            return answer
        }

        val tasks = ArrayList<String>()
        var round = 0 // from the second one on, the pieces are notes instead of the transcript
        while (pieces.size > 1) {
            check(round < 4) { "The recording is too long to summarize" }
            val notes = pieces.mapIndexed { i, piece ->
                if (round == 0) tasks += tasksIn(ask(buildTasksPrompt(recording, piece), TASK_TOKENS))
                "Part ${i + 1}:\n" + ask(buildPartPrompt(recording, piece, i + 1, pieces.size), PART_TOKENS)
            }
            pieces = pieces(notes.flatMap { it.lines() }, room)
            round++
        }
        val text = pieces.single()
        if (round == 0) tasks += tasksIn(ask(buildTasksPrompt(recording, text), TASK_TOKENS))
        val summary = ask(if (round == 0) buildSummaryPrompt(recording, text) else buildCombinePrompt(recording, text), ANSWER_TOKENS)
        onProgress(1f)
        return plainFormulas(withPictures(withTasks(withoutEmptyDiscussion(normalizeHeadings(summary)), tasks, tasksHeading(recording.kind)), recording, transcript))
    }

    /** As few pieces of up to [room] tokens as possible. A word takes up to twice as many in some languages as in English, so the model counts. */
    private suspend fun pieces(lines: List<String>, room: Int): List<String> {
        val text = lines.joinToString("\n")
        return split(lines, (room.toLong() * estimateTokens(text) / model.count(text).coerceAtLeast(1)).toInt())
    }

    internal companion object {
        const val PROMPT_TOKENS = 500
        const val ANSWER_TOKENS = 2_500
        const val PART_TOKENS = 900
        const val TASK_TOKENS = 500
        const val QUOTE_LENGTH = 160

        /** Whether [lines] have the word [term] or its plural. A "reaction" is no ion, and "based on" is no base. */
        private fun isSaid(term: String, lines: List<String>): Boolean {
            val word = Regex("(?<![\\p{L}\\p{N}])" + Regex.escape(term) + "(?:e?s)?(?![\\p{L}\\p{N}])", RegexOption.IGNORE_CASE)
            return lines.any(word::containsMatchIn)
        }

        /** The list items in an answer to [buildTasksPrompt], filtered and deduplicated. */
        fun tasksIn(answer: String): List<String> = answer.lines().map { it.trim() }
            .filter { Regex("(?:[-*]|\\d+[.)]) .+").matches(it) }
            .map { "- [ ] " + it.replace(Regex("^(?:[-*]|\\d+[.)])\\s+(?:\\[[ xX]?]\\s*)?"), "") }
            .filterNot { NOTHING.matches(it.removePrefix("- [ ] ")) || DONE.containsMatchIn(it) }
            .distinctBy { task -> task.replace(TIME, "").lowercase().filter(Char::isLetterOrDigit) } // the same one, mentioned again later

        /** How models say that there is nothing to list, although they were asked not to list that. What "will" be is a hint about an exam. */
        private val NOTHING = Regex("\\W*(?:none|nothing|n/a|no (?!.*\\bwill\\b)(?:\\w+ ){0,8}(?:mentioned|assigned|given|stated|discussed)\\b.*)\\W*", RegexOption.IGNORE_CASE)

        /** What was done in this meeting is no task any more. A next meeting still is one, so this has to be exact. */
        private val DONE = Regex("\\(during (?:the|this|the first|the current) meeting\\)", RegexOption.IGNORE_CASE)
        private val TIME = Regex("\\(\\d{1,2}:\\d{2}(?::\\d{2})?\\)\\s*$")

        /** Promotes top-level H1 headings (`# `) to H2 (`## `) outside fenced code blocks. */
        fun normalizeHeadings(summary: String): String {
            var inCode = false
            return summary.lines().joinToString("\n") { line ->
                if (line.trimStart().startsWith("```")) {
                    inCode = !inCode
                    line
                } else if (!inCode && line.startsWith("# ") && line.length > 2) {
                    "#$line"
                } else {
                    line
                }
            }
        }

        private val noDiscussion = Regex(
            """\W*((none|nothing|n/a|not applicable)( \w+){0,2}\W*|(there (is|was|were) )?no ((\w+ ){0,2}(discussion|conversation)|group (work|activity))\b.*)""", RegexOption.IGNORE_CASE,
        )

        /** Small models would rather write that there was no discussion than leave out its heading. In doubt it stays. */
        fun withoutEmptyDiscussion(summary: String): String {
            val lines = summary.lines()
            val from = lines.indexOfFirst { it.startsWith("#") && GROUP_HEADING in it }.takeIf { it >= 0 } ?: return summary
            val to = (from + 1..lines.lastIndex).firstOrNull { lines[it].startsWith("#") } ?: lines.size
            val said = lines.subList(from + 1, to).filter { it.isNotBlank() }
            val isEmpty = said.isEmpty() || said.size == 1 && noDiscussion.matches(said.single())
            return if (isEmpty) (lines.take(from) + lines.drop(to)).joinToString("\n") else summary
        }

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

        /** Adds the pictures that [summary] does not mention, with what was being said. Models know where they belong, but tend to leave them out. */
        fun withPictures(summary: String, recording: Recording, transcript: Transcript): String {
            val missing = recording.pictures.mapIndexed { index, picture -> "(${pictureLabel(index + 1)})" to picture.atMs }.filter { (label, _) -> label !in summary }
            if (missing.isEmpty()) return summary
            return summary.trimEnd() + "\n\n## Pictures\n" + missing.joinToString("\n") { (label, atMs) ->
                val said = (transcript.segments.lastOrNull { it.startMs <= atMs } ?: transcript.segments.first()).text.trim()
                val quote = if (said.length <= QUOTE_LENGTH) said else said.take(QUOTE_LENGTH).substringBeforeLast(' ') + "…"
                "- $label ${formatTimestamp(atMs)}: “$quote”"
            }
        }

        /** For models that cannot count: what English takes, with some room. */
        fun estimateTokens(text: String) = (text.length * 10 + text.count { it.code >= 0x2E80 } * 20) / 30 + 1

        /** Room for [text] in every language Glaud can write. The hardest one, Maltese, has 2.1 characters per token. */
        fun mostTokens(text: String) = maxOf(text.length / 2, estimateTokens(text))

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
