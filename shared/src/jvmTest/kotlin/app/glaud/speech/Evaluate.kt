package app.glaud.speech

import app.glaud.audio.OggOpusReader
import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.importAudioFile
import app.glaud.data.Transcript
import app.glaud.store.Library
import app.glaud.store.readTerms
import java.io.File

/**
 * Transcribes one recording and keeps the result in a folder, to judge changes on real recordings. Takes the audio, the
 * folder, and if there are any, a text with what was really said and one with names and terms.
 */
fun main(args: Array<String>) {
    val out = File(args[1]).apply { mkdirs() }
    val audio = File(out, "audio.opus")
    if (!audio.exists()) importAudioFile(File(args[0]), audio)
    val durationMs = OggOpusReader.durationMs(audio)
    val totalSamples = (durationMs * SAMPLE_RATE / 1000).coerceAtLeast(1)
    val checkpoint = Checkpoint(File(out, "transcript.partial"))
    val reused = checkpoint.load().nextSample >= totalSamples
    val transcriber = Transcriber(sherpaModels(File(System.getProperty("glaud.models")), threads = 2), emptyList())

    val wordStarted = System.nanoTime()
    transcriber.transcribe(audio, labelSpeakers = false, checkpoint = checkpoint)
    val wordSeconds = (System.nanoTime() - wordStarted) / 1e9
    val speakerStarted = System.nanoTime()
    val usual = transcriber.transcribe(audio, labelSpeakers = true, checkpoint = checkpoint)
    val speakerSeconds = (System.nanoTime() - speakerStarted) / 1e9
    println("== %.0f s audio; words %.1f s%s; speakers %.1f s; %d speakers".format(
        durationMs / 1000.0, wordSeconds, if (reused) " (reused)" else "", speakerSeconds, usual.speakers.size,
    ))
    val said = args.getOrNull(2)?.let { plainWords(File(it).readText()) }
    fun score(transcript: Transcript) = said?.let { println("== ${compareWords(it, plainWords(transcript.segments.joinToString(" ") { s -> s.text }))}") }
    score(usual)
    val terms = args.getOrNull(3)?.let { readTerms(File(it).readText()) }.orEmpty()
    val transcript = if (terms.isEmpty()) usual else {
        val termsStarted = System.nanoTime()
        val corrected = transcriber.transcribe(audio, labelSpeakers = false, checkpoint = checkpoint, terms = terms)
        println("== listened for %d names and terms in %.1f s".format(terms.size, (System.nanoTime() - termsStarted) / 1e9))
        val before = transcriber.transcribe(audio, labelSpeakers = false, checkpoint = checkpoint)
        for ((old, new) in before.segments.zip(corrected.segments)) if (old.text != new.text) println("- ${old.text}\n+ ${new.text}")
        corrected.also(::score)
    }
    File(out, "transcript.json").writeText(Library.JSON.encodeToString(Transcript.serializer(), transcript))
    File(out, "transcript.txt").writeText(transcript.toText())
    System.exit(0)
}
