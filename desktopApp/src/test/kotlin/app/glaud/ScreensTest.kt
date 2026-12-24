package app.glaud

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.glaud.audio.CaptureHelper
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import app.glaud.store.Mark
import app.glaud.store.OwnServer
import app.glaud.store.RecordingKind
import app.glaud.sync.Pairing
import app.glaud.ui.App
import app.glaud.ui.AppModel
import app.glaud.ui.Platform
import app.glaud.ui.Tab
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue
import org.jetbrains.skia.EncodedImageFormat

/** Draws every screen without opening a window and saves them to build/screens for a look. */
class ScreensTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val app = DesktopApp(root)

    @AfterTest
    fun cleanUp() {
        app.close()
        root.deleteRecursively()
    }

    private fun addLecture(): String {
        val library = app.glaud.library
        val id = library.create(RecordingKind.Class, Instant.parse("2026-09-01T09:00:00Z"), "Biology 101: Photosynthesis").id
        OggOpusWriter(library.audioFile(id)).use { it.write(ShortArray(SAMPLE_RATE * 2)) }
        library.update(id) { it.copy(durationMs = 4_980_000, marks = listOf(Mark(65_000))) }
        library.saveTranscript(
            id,
            Transcript(
                listOf(
                    Segment(0, 60_000, "Good morning everyone. Today we are going to look at how plants turn light into chemical energy.", 0),
                    Segment(61_000, 80_000, "The Calvin cycle does not need light directly, and that will be on the midterm exam.", 0),
                    Segment(81_000, 90_000, "Does it still happen at night?", 1),
                ),
                listOf(Speaker(0, "Dr. Lee"), Speaker(1)),
            ),
        )
        library.saveSummary(
            id,
            "## Overview\nPhotosynthesis turns light into chemical energy in two stages.\n\n## Key ideas\n* **Light-dependent reactions:** " +
                "happen in the thylakoid membrane and release oxygen.\n* **Calvin cycle:** turns carbon dioxide into glucose in the stroma.\n\n" +
                "## To do and exam hints\n- [ ] Lab report, due Friday\n- [ ] Read chapter 7",
        )
        library.create(RecordingKind.Meeting, Instant.parse("2026-08-31T15:00:00Z"), "Study group").let { r -> library.update(r.id) { it.copy(durationMs = 1_800_000) } }
        return id
    }

    private fun draw(name: String, width: Int, height: Int, model: AppModel = app.model) {
        ImageComposeScene(width, height, Density(1.5f)) { App(model) }.use { scene ->
            var time = 0L
            repeat(20) { scene.render(time); time += 50_000_000 } // let animations settle
            val image = scene.render(time)
            val target = File("build/screens/$name.png").apply { parentFile.mkdirs() }
            target.writeBytes(image.encodeToData(EncodedImageFormat.PNG)!!.bytes)
            assertTrue(target.length() > 5_000, "$name looks blank")
        }
    }

    @Test
    fun drawsEveryScreen() {
        draw("empty", 630, 1290)
        val id = addLecture()
        draw("phone-list", 630, 1290)
        app.model.open(id)
        draw("phone-recording", 630, 1290)
        draw("computer-recording", 1680, 1110)
        app.model.tab = Tab.Ask
        draw("phone-ask", 630, 1290)
        app.model.tab = Tab.Settings
        draw("computer-settings", 1680, 3000)
        app.model.serverModels = listOf(OwnServer("http://127.0.0.1:1234/v1", "gemma-4-31b"), OwnServer("http://127.0.0.1:1234/v1", "qwen4-35b-a3b"))
        val home = Pairing("Home PC", listOf("192.168.1.5"), 47_800, "a".repeat(64), "b".repeat(43), relay = "c".repeat(40))
        app.glaud.library.updateSettings { it.copy(computer = home) }
        draw("computer-settings-choosing", 1680, 3000)
        app.model.useServerModel(OwnServer("http://127.0.0.1:1234/v1", "gemma-4-31b"))
        draw("computer-settings-connected", 1680, 3000)
        // As if other devices could connect, which a test must not really allow.
        val receiving = AppModel(app.glaud, object : Platform by app { override fun pairing() = home }).apply { tab = Tab.Settings }
        app.glaud.library.updateSettings { it.copy(computer = null) }
        draw("computer-settings-receiving", 1680, 3000, receiving)
    }

    @Test
    fun relayScriptIsReadyToPaste() {
        val script = app.relayScript()
        assertTrue(Regex("const SECRET = '[0-9a-f]{64}';").containsMatchIn(script), script.take(600))
        assertTrue("function doPost(" in script)
    }

    @Test
    fun qrCodeIsReadable() {
        val rows = app.qrCode("glaud://pair?n=PC&h=192.168.1.5&p=47800&f=${"a".repeat(64)}&t=${"b".repeat(43)}")
        assertTrue(rows.size >= 21 && rows.all { it.size == rows.size })
        assertTrue(rows[0].take(7).all { it }) // finder pattern
    }

    @Test
    fun helperIsBundled() = assertTrue(CaptureHelper.isAvailable, "Rust is not installed, so calls cannot be recorded")
}
