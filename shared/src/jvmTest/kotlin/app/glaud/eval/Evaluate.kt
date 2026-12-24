package app.glaud.eval

import app.glaud.Transcript
import app.glaud.ai.LiteRtModel
import app.glaud.ai.PassageSearch
import app.glaud.ai.Summarizer
import app.glaud.ai.buildQuestionPrompt
import app.glaud.ai.plainFormulas
import app.glaud.audio.OggOpusReader
import app.glaud.audio.importAudioFile
import app.glaud.speech.Transcriber
import app.glaud.speech.sherpaModels
import app.glaud.store.Library
import app.glaud.store.Recording
import app.glaud.store.RecordingKind
import java.io.File
import kotlinx.coroutines.runBlocking

/**
 * Runs one audio file through everything the app does and keeps the results, to judge changes on real recordings.
 * See docs/DEVELOPING.md. Arguments: audio file, output folder, then any of `kind=Meeting`,
 * `reference=words.txt`, `steps=transcribe,summarize`, `model=E4B` and `ask=question`.
 */
fun main(args: Array<String>) {
    val models = File(System.getProperty("glaud.models"))
    val audio = File(args[0])
    val out = File(args[1]).apply { mkdirs() }
    val options = args.drop(2).map { it.substringBefore('=') to it.substringAfter('=') }
    fun option(name: String) = options.lastOrNull { it.first == name }?.second
    val steps = option("steps")?.split(",") ?: listOf("transcribe", "summarize")
    val kind = RecordingKind.valueOf(option("kind") ?: "Class")
    val transcriptFile = File(out, "transcript.json")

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
        val model = File(models, "gemma").listFiles().orEmpty().first { it.extension == "litertlm" && (option("model") ?: "E2B") in it.name }
        val recording = Recording("20260101-000000-eval", audio.nameWithoutExtension, kind, 0)
        LiteRtModel.open(model, contextTokens = 8_192, cpuThreads = 4, allowGpu = false).use { llm ->
            if ("summarize" in steps) {
                val (summary, took) = timed { Summarizer(llm, 8_192).summarize(recording, transcript) }
                println("== summarized in %.0f s with ${model.name}".format(took))
                File(out, "summary.md").writeText(summary)
            }
            val search = PassageSearch(PassageSearch.passagesOf(recording, transcript))
            for (question in questions) println("== $question\n   ${plainFormulas(llm.generate(buildQuestionPrompt(question, search.find(question)), 300))}")
        }
    }
    System.exit(0)
}

private inline fun <T> timed(block: () -> T): Pair<T, Double> {
    val started = System.nanoTime()
    return block() to (System.nanoTime() - started) / 1e9
}
