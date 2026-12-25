package app.glaud.eval

import app.glaud.Transcript
import app.glaud.audio.OggOpusReader
import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.importAudioFile
import app.glaud.speech.Checkpoint
import app.glaud.speech.Transcriber
import app.glaud.speech.sherpaModels
import app.glaud.store.Library
import java.io.File

/**
 * Transcribes one recording exactly like the app does and keeps the results, to judge changes on real recordings.
 * Arguments: audio file, output folder, and optionally a text file with what was really said. See docs/DEVELOPING.md.
 */
fun main(args: Array<String>) {
    val out = File(args[1]).apply { mkdirs() }
    val audio = File(out, "audio.opus")
    if (!audio.exists()) importAudioFile(File(args[0]), audio)
    val durationMs = OggOpusReader.durationMs(audio)
    val totalSamples = (durationMs * SAMPLE_RATE / 1000).coerceAtLeast(1)
    val wordsFile = File(out, "words.checkpoint")
    val speakersFile = File(out, "speakers.checkpoint")
    val wordsCheckpoint = Checkpoint(wordsFile)
    val speakersCheckpoint = Checkpoint(speakersFile)
    val transcriber = Transcriber(sherpaModels(File(System.getProperty("glaud.models")), threads = 2), emptyList())
    val wordsDone = wordsCheckpoint.words().nextSample >= totalSamples
    var wordSeconds = 0.0
    if (!wordsDone) {
        val resumingSpeakers = speakersFile.exists()
        val checkpoint = if (resumingSpeakers) speakersCheckpoint else wordsCheckpoint
        val started = System.nanoTime()
        transcriber.transcribe(audio, labelSpeakers = false, checkpoint = checkpoint)
        wordSeconds = (System.nanoTime() - started) / 1e9
        if (resumingSpeakers) speakersCheckpoint.copyWordsTo(wordsFile)
    }
    if (!speakersFile.exists()) wordsFile.copyTo(speakersFile)
    val speakerStarted = System.nanoTime()
    val transcript = transcriber.transcribe(audio, labelSpeakers = true, checkpoint = speakersCheckpoint)
    val speakerSeconds = (System.nanoTime() - speakerStarted) / 1e9
    println(
        "== %.0f s audio; words %.1f s%s; speakers %.1f s; %d speakers".format(
            durationMs / 1000.0, wordSeconds, if (wordsDone) " (reused)" else "", speakerSeconds, transcript.speakers.size,
        ),
    )
    File(out, "transcript.json").writeText(Library.JSON.encodeToString(Transcript.serializer(), transcript))
    File(out, "transcript.txt").writeText(transcript.toText())
    args.getOrNull(2)?.let {
        println("== ${compareWords(plainWords(File(it).readText()), plainWords(transcript.segments.joinToString(" ") { s -> s.text }))}")
    }
    System.exit(0)
}
