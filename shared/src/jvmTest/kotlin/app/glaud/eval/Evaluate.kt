package app.glaud.eval

import app.glaud.Transcript
import app.glaud.audio.OggOpusReader
import app.glaud.audio.importAudioFile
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
    importAudioFile(File(args[0]), audio)
    val length = OggOpusReader.durationMs(audio) / 1e3
    val started = System.nanoTime()
    val transcript = Transcriber(sherpaModels(File(System.getProperty("glaud.models")), threads = 4), emptyList()).transcribe(audio, labelSpeakers = true)
    val took = (System.nanoTime() - started) / 1e9
    println("== transcribed %.0f s in %.0f s (%.1fx), %d speakers".format(length, took, length / took, transcript.speakers.size))
    File(out, "transcript.json").writeText(Library.JSON.encodeToString(Transcript.serializer(), transcript))
    File(out, "transcript.txt").writeText(transcript.toText())
    args.getOrNull(2)?.let {
        println("== ${compareWords(plainWords(File(it).readText()), plainWords(transcript.segments.joinToString(" ") { s -> s.text }))}")
    }
    System.exit(0)
}
