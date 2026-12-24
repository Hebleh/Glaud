package app.glaud.eval

import app.glaud.Transcript
import app.glaud.ai.ChatServer
import app.glaud.ai.LanguageModel
import app.glaud.ai.OwnServers
import app.glaud.ai.PassageSearch
import app.glaud.ai.Summarizer
import app.glaud.ai.buildQuestionPrompt
import app.glaud.ai.packagedLlama
import app.glaud.ai.local.LlamaServer
import app.glaud.ai.local.LocalModel
import app.glaud.ai.plainFormulas
import app.glaud.audio.OggOpusReader
import app.glaud.audio.importAudioFile
import app.glaud.speech.Transcriber
import app.glaud.speech.sherpaModels
import app.glaud.store.Library
import app.glaud.store.OwnServer
import app.glaud.store.Recording
import app.glaud.store.RecordingKind
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.jsonObject

/**
 * Runs one recording through everything the app does and keeps the results, to judge changes on real recordings.
 * See docs/DEVELOPING.md. Arguments: audio file, output folder, then any of these options:
 * `steps=transcribe,summarize`, `kind=Meeting`, `reference=words.txt`, `facts=facts.txt`, `ask=question`,
 * `model=phone`, `model=computer` or `model=some.gguf` to choose what the packaged llama.cpp runs, on `device=none` for
 * the processor alone, `server=http://127.0.0.1:1234/v1` with `model=`, `key=` and `context=16384` for another server,
 * `request={"temperature":0.7}` for other settings than the model's own.
 */
fun main(args: Array<String>) {
    val models = File(System.getProperty("glaud.models"))
    val audio = File(args[0])
    val out = File(args[1]).apply { mkdirs() }
    val options = args.drop(2).map { it.substringBefore('=') to it.substringAfter('=') }
    fun option(name: String) = options.lastOrNull { it.first == name }?.second
    val steps = option("steps")?.split(",") ?: listOf("transcribe", "summarize")
    val kind = RecordingKind.valueOf(option("kind") ?: "Class")
    val transcriptFile = File(option("transcript") ?: "$out/transcript.json")

    if ("transcribe" in steps) {
        val opus = File(out, "audio.opus")
        importAudioFile(audio, opus)
        val length = OggOpusReader.durationMs(opus) / 1e3
        val (transcript, took) = timed { Transcriber(sherpaModels(models, threads = 4), emptyList()).transcribe(opus, labelSpeakers = true) }
        println("== transcribed %.0f s in %.0f s (%.1fx), %d speakers".format(length, took, length / took, transcript.speakers.size))
        transcriptFile.writeText(Library.JSON.encodeToString(Transcript.serializer(), transcript))
        File(out, "transcript.txt").writeText(transcript.toText())
    }
    val transcript = Library.JSON.decodeFromString(Transcript.serializer(), transcriptFile.readText())
    option("reference")?.let {
        println("== ${compareWords(plainWords(File(it).readText()), plainWords(transcript.segments.joinToString(" ") { s -> s.text }))}")
    }
    val questions = options.filter { it.first == "ask" }.map { it.second }
    if ("summarize" in steps || questions.isNotEmpty()) runBlocking {
        val recording = Recording("20260101-000000-eval", audio.nameWithoutExtension, kind, 0)
        val context = option("context")?.toInt() ?: 24_576
        val request = option("request")?.let { Library.JSON.parseToJsonElement(it).jsonObject }
        val model = option("model") ?: "computer"
        val server = option("server")
        val opened = when {
            server == null -> {
                val local = if (model == "computer") LocalModel.computer else LocalModel.phone
                val file = if (model.endsWith(".gguf")) File(model) else File(models, local.files.files.first().path)
                val arguments = local.arguments + option("device")?.let { listOf("--device", it) }.orEmpty()
                LlamaServer(packagedLlama, threads = option("threads")?.toInt() ?: 4)
                    .open(file, LocalModel(local.files, local.maxContextTokens, request ?: local.request, arguments), context)
            }
            request != null -> ChatServer(server, option("key").orEmpty(), model, context, request, limitAnswers = true)
            else -> OwnServers.open(OwnServer(server, model, option("key").orEmpty(), context))
        }
        Logged(opened, out).use { llm ->
            if ("summarize" in steps) {
                val (summary, took) = timed { Summarizer(llm).summarize(recording, transcript) }
                File(out, "summary.md").writeText(summary)
                val found = option("facts")?.let { "facts ${checkFacts(File(it).readLines(), summary)}" }.orEmpty()
                println("== summarized in %.0f s, %d words. $found".format(took, plainWords(summary).size))
            }
            val search = PassageSearch(PassageSearch.passagesOf(recording, transcript))
            for (question in questions) println("== $question\n   ${plainFormulas(llm.generate(buildQuestionPrompt(question, search.find(question)), 300))}")
        }
    }
    System.exit(0)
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
fun checkFacts(facts: List<String>, summary: String): String {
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

private inline fun <T> timed(block: () -> T): Pair<T, Double> {
    val started = System.nanoTime()
    return block() to (System.nanoTime() - started) / 1e9
}
