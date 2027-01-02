package app.glaud.store

import app.glaud.data.Folder
import app.glaud.data.KnownVoice
import app.glaud.data.Person
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.Segment
import app.glaud.data.Speaker
import app.glaud.data.Talking
import app.glaud.data.Transcript
import app.glaud.data.recognize
import app.glaud.data.withNamesFrom
import java.io.File
import java.nio.file.Files
import kotlin.math.sqrt
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Who a voice belongs to, and which names a transcript gets from that. */
class VoicesTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val library = Library(root)

    // Three people who sound nothing alike, and one who resembles Ana.
    private val lee = listOf(1f, 0f, 0f, 0f)
    private val ana = listOf(0f, 1f, 0f, 0f)
    private val ben = listOf(0f, 0f, 1f, 0f)
    private fun like(voice: List<Float>, likeness: Float) = voice.map { it * likeness }.toMutableList().also { it[3] = sqrt(1 - likeness * likeness) }

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun transcriptOf(vararg voices: List<Float>) =
        Transcript(voices.mapIndexed { i, _ -> Segment(i * 10_000L, i * 10_000L + 9_000, "Hello", i) }, voices.mapIndexed { i, voice -> Speaker(i, voiceprint = voice) })

    private fun Transcript.names() = speakers.map { it.name }

    private fun record(transcript: Transcript, change: (Recording) -> Recording = { it }): String {
        val id = library.create(RecordingKind.Class).id
        library.update(id) { change(it.copy(durationMs = 60_000)) }
        library.finishTranscript(id, transcript)
        return id
    }

    private fun namesIn(id: String) = library.transcript(id)?.names()

    @Test
    fun whoeverSoundsAlikeGetsTheName() {
        val voices = listOf(KnownVoice("Dr. Lee", lee), KnownVoice("Ana", ben), KnownVoice("Ana", ana))
        assertEquals(listOf("Ana", null, "Dr. Lee"), transcriptOf(like(ana, 0.7f), like(ben, 0.3f), lee).recognize(voices).names())
        assertEquals(listOf("Ana", "Ana"), transcriptOf(like(ana, 0.6f), like(ana, 0.8f)).recognize(voices).names(), "noise can turn one voice into two")
        val saidSo = transcriptOf(ana, ana).let { it.copy(speakers = listOf(it.speakers[0].copy(name = "Cleo"), it.speakers[1].copy(name = ""))) }
        assertEquals(listOf("Cleo", ""), saidSo.recognize(voices).names(), "someone knew better")
    }

    @Test
    fun aTapNamesWhoeverIsTalking() {
        val transcript = transcriptOf(lee, ana, ben) // for nine seconds each, from 0, 10 and 20 seconds on
        assertEquals(listOf(null, "Ana", null), transcript.withNamesFrom(listOf(Talking(12_000, "Ana"))).names())
        assertEquals(listOf(null, null, null), transcript.withNamesFrom(listOf(Talking(10_500, "Ana"))).names(), "two were talking around that moment")
        assertEquals(listOf(null, null, null), transcript.withNamesFrom(listOf(Talking(90_000, "Ana"))).names(), "nobody was")
        val taps = listOf(Talking(4_000, "Dr. Lee"), Talking(8_000, "Dr. Lee"), Talking(6_000, "Ana"), Talking(16_000, "Ana"), Talking(17_000, "Ana"))
        assertEquals(listOf("Dr. Lee", "Ana", null), transcript.withNamesFrom(taps).names(), "one of them was a mistake")
    }

    @Test
    fun aNameCountsForEveryRecording() {
        val old = record(transcriptOf(like(ana, 0.9f), lee))
        val new = record(transcriptOf(ana))
        library.nameSpeaker(new, 0, " Ana ")
        assertEquals(listOf("Ana", null), namesIn(old))
        assertEquals(listOf<String?>(null, null), library.writtenTranscript(old)?.names(), "nobody said so about this one")

        library.nameSpeaker(new, 0, "Cleo")
        assertEquals(listOf("Cleo", null), namesIn(old), "that was a mistake, and it does not stay anywhere")
        assertEquals(listOf("Cleo"), Library(root).voices.all.value.map { it.name })

        library.nameSpeaker(old, 0, "")
        assertEquals(listOf("", null), namesIn(old))
        assertEquals("Speaker 1", library.transcript(old)?.speakers?.first()?.label)
        assertEquals(listOf("Cleo"), namesIn(new))
        library.nameSpeaker(new, 0, "")
        assertEquals(emptyList(), library.voices.all.value, "nobody knows that voice any more")
    }

    @Test
    fun aTapIsEnoughToLearnAVoice() {
        val lecture = record(transcriptOf(lee, ana)) { it.copy(talking = listOf(Talking(5_000, "Dr. Lee"), Talking(15_000, "Ana"))) }
        assertEquals(listOf("Dr. Lee", "Ana"), library.writtenTranscript(lecture)?.names())
        assertEquals(listOf("Ana", null, "Dr. Lee"), namesIn(record(transcriptOf(like(ana, 0.8f), ben, like(lee, 0.8f)))))

        // The user knows better, also after the transcript is written again.
        library.nameSpeaker(lecture, 1, "Cleo")
        library.finishTranscript(lecture, transcriptOf(like(lee, 0.99f), like(ana, 0.99f)))
        assertEquals(listOf("Dr. Lee", "Cleo"), namesIn(lecture))
        assertEquals(setOf("Dr. Lee", "Cleo"), library.voices.all.value.map { it.name }.toSet())
    }

    @Test
    fun givenNamesOutliveTheTextWithoutSpeakers() {
        val id = record(transcriptOf(lee, ana))
        library.nameSpeaker(id, 0, "Dr. Lee")
        val before = library.writtenTranscript(id)
        library.saveTranscript(id, Transcript(listOf(Segment(0, 1_000, "Hello")))) // the text comes first
        library.finishTranscript(id, transcriptOf(ana, lee), before)
        assertEquals(listOf(null, "Dr. Lee"), library.writtenTranscript(id)?.names())
    }

    @Test
    fun anotherNameCountsEverywhere() {
        library.folders.save(Folder("Biology", people = listOf(Person("Dr. Lea"))))
        val said = record(transcriptOf(lee, ana)) { it.copy(folder = library.folders.find("Biology"), talking = listOf(Talking(5_000, "Dr. Lea"))) }
        val recognized = record(transcriptOf(ana, lee))
        library.renamePerson("Dr. Lea", "Dr. Lee")
        for (now in listOf(library, Library(root))) {
            assertEquals("Dr. Lee", now.folders.find("Biology")?.people?.single()?.name)
            assertEquals("Dr. Lee", now.get(said)?.talking?.single()?.name)
            assertEquals(listOf("Dr. Lee", null), now.writtenTranscript(said)?.names())
            assertEquals(listOf(null, "Dr. Lee"), now.transcript(recognized)?.names())
        }
    }

    @Test
    fun theLatestWordOnAVoiceCounts() {
        val voices = library.voices
        voices.learn(listOf(KnownVoice("Ana", ana, 5), KnownVoice("Dr. Lee", lee, 5)))
        voices.learn(listOf(KnownVoice("Ben", ana, 4), KnownVoice("Prof. Lee", lee, 6))) // from another device
        assertEquals(setOf("Ana" to ana, "Prof. Lee" to lee), voices.all.value.map { it.name to it.voiceprint }.toSet())

        voices.learn((1..9).map { KnownVoice("ana", like(ana, 0.5f + it / 100f), 10L + it) })
        assertEquals((15L..19L).toList(), voices.all.value.filter { it.name == "ana" }.map { it.namedAtMs }.sorted(), "nobody needs more than the last few")
        assertNull(voices.all.value.find { it.name == "Ana" })
        voices.forget("Ana")
        assertEquals(listOf("Prof. Lee"), Voices(root).all.value.map { it.name })
        voices.learn(listOf(KnownVoice(" ", ben), KnownVoice("Ben", emptyList())))
        assertEquals(1, voices.all.value.size)
    }

    @Test
    fun aForgottenVoiceDoesNotComeBackFromAnotherDevice() {
        val other = Voices(File(root, "other").apply { mkdirs() })
        val said = listOf(KnownVoice("Ana", ana, 5), KnownVoice("Ana", like(ana, 0.9f), 6), KnownVoice("Ben", ben, 5), KnownVoice("Dr. Lee", lee, 5))
        for (voices in listOf(library.voices, other)) voices.learn(said)
        library.voices.forget("ana")
        library.voices.forget(ben)
        library.voices.rename("Dr. Lee", "Prof. Lee")
        for (i in 1..2) {
            library.voices.learn(other.withForgotten)
            other.learn(library.voices.withForgotten)
        }
        for (now in listOf(library.voices, other, Voices(root))) assertEquals(listOf("Prof. Lee"), now.all.value.map { it.name })

        val later = System.currentTimeMillis() + 1_000
        other.learn(listOf(KnownVoice("Ana", like(ana, 0.8f), later), KnownVoice("Ben", ben, later)))
        library.voices.learn(other.withForgotten)
        assertEquals(setOf("Ana", "Ben", "Prof. Lee"), library.voices.all.value.map { it.name }.toSet(), "someone said it again")
    }
}
