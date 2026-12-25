package app.glaud

import app.glaud.audio.OggOpusReader
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import app.glaud.store.Library
import app.glaud.store.RecordingKind
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.system.exitProcess
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Shuts down the whole app while it records. It has no screen here, which must not matter to a recording either. */
class ShutdownTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val log = File(root, "log.txt")

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    @Test
    fun finishesTheRecordingFirst() {
        val library = Library(root)
        val id = library.create(RecordingKind.Class).id
        val audio = library.audioFile(id)
        OggOpusWriter(audio).use { it.write(ShortArray(SAMPLE_RATE * 2)) }
        library.setActive(id) // as if it had died while recording this, so that it goes on by itself
        val before = audio.length()

        val app = ProcessBuilder(
            ProcessHandle.current().info().command().get(), "-Djava.awt.headless=true", "-Dglaud.home=$root", "-Dglaud.fakeMicrophone=1",
            "--enable-native-access=ALL-UNNAMED", WholeApp::class.java.name,
        ).redirectErrorStream(true).redirectOutput(log).apply { environment()["CLASSPATH"] = System.getProperty("java.class.path") }.start()
        try {
            repeat(300) { if (app.isAlive && audio.length() < before + 1_000) Thread.sleep(100) }
            assertTrue(audio.length() >= before + 1_000, "It does not record: ${log.readText()}")
            if (app.supportsNormalTermination()) app.destroy() else app.outputStream.close()
            assertTrue(app.waitFor(10, TimeUnit.SECONDS), "It did not end")
        } finally {
            app.destroyForcibly()
            app.waitFor(10, TimeUnit.SECONDS)
        }

        assertFalse(library.activeFile.exists(), "It would go on with this recording the next time")
        assertContains(File(audio.parentFile, "recording.json").readText(), "\"durationMs\": ${OggOpusReader.durationMs(audio)}")
        assertEquals(null, Library(root).interrupted)
    }
}

/** Glaud, until its input is closed. Then it ends as it does when a computer shuts down, which Windows cannot do to a single program. */
object WholeApp {
    @JvmStatic
    fun main(args: Array<String>) {
        thread(isDaemon = true) {
            System.`in`.read()
            exitProcess(0)
        }
        app.glaud.main()
    }
}
