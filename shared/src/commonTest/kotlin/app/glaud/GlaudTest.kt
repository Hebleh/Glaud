package app.glaud

import app.glaud.speech.speechModelFiles
import app.glaud.store.Library
import app.glaud.store.RecordingKind
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.StandardOpenOption
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking

/** The whole app, on a device that has nothing to spare. So work only piles up, and the speech model can be a fake. */
class GlaudTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val nothing = MutableStateFlow(Capacity(inFront = false, text = false, extras = false))

    @AfterTest
    fun cleanUp() {
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        root.deleteRecursively()
    }

    private fun open(): Glaud {
        for (file in speechModelFiles.files) {
            val path = File(root, "models/${file.path}").toPath()
            if (!Files.exists(Files.createDirectories(path.parent).resolve(path.fileName))) {
                Files.newByteChannel(path, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE, StandardOpenOption.SPARSE).use {
                    it.position(file.bytes - 1).write(ByteBuffer.allocate(1)) // the right length, without filling the disk
                }
            }
        }
        return Glaud(root, Device(isPhone = true, threads = 1, memoryBytes = 0, root, nothing), scope) { error("nothing is played here") }
    }

    private fun Library.record(change: Library.(id: String) -> Unit): String {
        val id = create(RecordingKind.Class).id
        update(id) { it.copy(durationMs = 1_000) }
        change(id)
        return id
    }

    /** As after the phone has closed Glaud, or when it is on the charger at last. */
    @Test
    fun goesOnWithWhatIsUnfinished() {
        val text = Transcript(listOf(Segment(0, 1_000, "Hello")))
        val library = Library(root)
        val untranscribed = library.record { }
        val continued = library.record { saveTranscript(it, text); checkpointFile(it).writeText("") }
        val withoutSpeakers = library.record { saveTranscript(it, text); unlabelledFile(it).writeText("") }
        library.record { saveTranscript(it, text) } // complete
        library.record { id -> update(id) { it.copy(error = "It is damaged") } }
        library.record { id -> update(id) { it.copy(attempts = Processor.MAX_ATTEMPTS) } }

        val glaud = open()
        glaud.resumeWork()
        glaud.resumeWork() // which changes nothing
        val jobs = glaud.processor.jobs.value
        assertEquals(mapOf(untranscribed to Step.Transcribe, continued to Step.Transcribe, withoutSpeakers to Step.LabelSpeakers), jobs.associate { it.recordingId to it.step })
        assertEquals(3, jobs.size)
    }

    @Test
    fun addsSpeakersEvenIfItOnlyTranscribesWhenAsked() {
        val library = Library(root)
        library.updateSettings { it.copy(transcribeAutomatically = false) }
        library.record { }
        val withoutSpeakers = library.record { saveTranscript(it, Transcript(listOf(Segment(0, 1_000, "Hello")))); unlabelledFile(it).writeText("") }
        val glaud = open()
        glaud.resumeWork()
        assertEquals(listOf(withoutSpeakers to Step.LabelSpeakers), glaud.processor.jobs.value.map { it.recordingId to it.step })
    }
}
