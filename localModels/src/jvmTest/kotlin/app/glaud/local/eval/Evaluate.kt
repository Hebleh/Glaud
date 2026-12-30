package app.glaud.local.eval

import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.Transcript
import app.glaud.local.ChatServer
import app.glaud.local.LanguageModel
import app.glaud.local.LlamaServer
import app.glaud.local.LocalModel
import app.glaud.local.OwnServer
import app.glaud.local.OwnServers
import app.glaud.local.Summarizer
import app.glaud.local.packagedLlama
import app.glaud.local.plainFormulas
import app.glaud.prompt.PassageSearch
import app.glaud.prompt.buildQuestionPrompt
import app.glaud.store.Library
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject

/**
 * Summarizes one transcript exactly like the app does and scores the result, to compare models, settings and wording. If
 * the `recording.json` is next to it, its marks, gaps and pictures count as well.
 * Arguments: `transcript.json`, output folder, then any of these options:
 * `facts=facts.txt`, `kind=Meeting`, `ask=question`, `model=phone`, `model=computer` or `model=some.gguf` for the packaged
 * llama.cpp, `device=none` to use the processor alone, `threads=4`, `server=http://127.0.0.1:1234/v1` with `model=`, `key=`
 * and `context=16384` for another server, `request={"temperature":0.7}` for other settings than the model's own.
 */
fun main(args: Array<String>) {
    val transcript = Library.JSON.decodeFromString(Transcript.serializer(), File(args[0]).readText())
    val out = File(args[1]).apply { mkdirs() }
    val options = args.drop(2).map { it.substringBefore('=') to it.substringAfter('=') }
    fun option(name: String) = options.lastOrNull { it.first == name }?.second
    val saved = File(args[0]).resolveSibling("recording.json").takeIf { it.exists() }?.readText()
    val recording = saved?.let { Library.JSON.decodeFromString(Recording.serializer(), it) }
        ?: Recording("20260101-000000-eval", "Recording", RecordingKind.valueOf(option("kind") ?: "Class"), createdAtMs = System.currentTimeMillis())
    runBlocking {
        Logged(open(::option), out).use { model ->
            val started = System.nanoTime()
            val summary = Summarizer(model).summarize(recording, transcript)
            val took = (System.nanoTime() - started) / 1e9
            File(out, "summary.md").writeText(summary)
            val score = option("facts")?.let { " facts ${checkFacts(File(it).readLines(), summary)}" }.orEmpty()
            println("== summarized in %.0f s, %d words.$score".format(took, summary.split(Regex("\\s+")).size))
            val search = PassageSearch(PassageSearch.passagesOf(recording, transcript))
            for ((_, question) in options.filter { it.first == "ask" }) {
                println("== $question\n   ${plainFormulas(model.generate(buildQuestionPrompt(question, search.find(question)), 300))}")
            }
        }
    }
    System.exit(0)
}

private suspend fun open(option: (String) -> String?): LanguageModel {
    val name = option("model") ?: "computer"
    val contextTokens = option("context")?.toInt() ?: 24_576
    val request = option("request")?.let { Library.JSON.parseToJsonElement(it).jsonObject }
    val server = option("server")
    if (server != null) {
        return if (request == null) OwnServers.open(OwnServer(server, name, option("key").orEmpty(), contextTokens))
        else ChatServer(server, option("key").orEmpty(), name, contextTokens, request, limitAnswers = true)
    }
    val known = if (name == "computer") LocalModel.computer else LocalModel.phone
    val file = if (name.endsWith(".gguf")) File(name) else File(System.getProperty("glaud.models"), known.file.path)
    val arguments = known.arguments + option("device")?.let { listOf("--device", it) }.orEmpty()
    return LlamaServer(packagedLlama, option("threads")?.toInt() ?: 4)
        .open(file, LocalModel(known.name, known.file, known.maxContextTokens, request ?: known.request, arguments), contextTokens)
}

/** Keeps everything the model was asked and answered. */
private class Logged(private val model: LanguageModel, private val out: File) : LanguageModel by model {
    private var calls = 0

    override suspend fun generate(prompt: String, maxTokens: Int, onReading: (Float) -> Unit, onText: (String) -> Unit): String {
        val name = "call-${++calls}"
        File(out, "$name-prompt.txt").writeText(prompt)
        return model.generate(prompt, maxTokens, onReading, onText).also { File(out, "$name-answer.txt").writeText(it) }
    }
}

/** Each line is `name: pattern`, with a pattern that a good summary matches. Lines starting with `!` name mistakes it should not make. */
private fun checkFacts(facts: List<String>, summary: String): String {
    val checks = facts.filter { ": " in it && !it.startsWith("#") }.map { line ->
        val found = Regex(line.substringAfter(": "), setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).containsMatchIn(summary)
        Triple(line.substringBefore(": ").removePrefix("!"), line.startsWith("!"), found)
    }
    val wanted = checks.filterNot { it.second }
    val missed = wanted.filterNot { it.third }.map { it.first }
    val mistakes = checks.filter { it.second && it.third }.map { it.first }
    return "${wanted.size - missed.size}/${wanted.size}" + (if (missed.isEmpty()) "" else ", missed: ${missed.joinToString()}") +
        if (mistakes.isEmpty()) "" else ", WRONG: ${mistakes.joinToString()}"
}
