package app.glaud

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.SAMPLE_RATE
import app.glaud.data.Gap
import app.glaud.data.Mark
import app.glaud.data.RecordingKind
import app.glaud.data.Segment
import app.glaud.data.Speaker
import app.glaud.data.Transcript
import app.glaud.ui.App
import app.glaud.ui.AppModel
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.Transferable
import java.awt.image.BufferedImage
import java.io.File
import java.nio.file.Files
import java.time.Instant
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.AfterTest
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat

/** Draws screens without opening a window, and saves them to build/screens for a look. The tests are in two classes, which run side by side. */
abstract class DrawnScreens {
    protected val root = Files.createTempDirectory("glaud").toFile()
    protected val app = DesktopApp(root)

    @AfterTest
    fun cleanUp() {
        app.close()
        runBlocking { app.glaud.scope.coroutineContext[Job]!!.join() }
        root.deleteRecursively()
    }

    protected fun addLecture(): String {
        val library = app.glaud.library
        val id = library.create(RecordingKind.Class, Instant.parse("2026-09-01T09:00:00Z"), title = "Biology 101: Photosynthesis").id
        OggOpusWriter(library.audioFile(id)).use { it.write(ShortArray(SAMPLE_RATE * 2)) }
        library.update(id) { it.copy(durationMs = 4_980_000, marks = listOf(Mark(65_000)), gaps = listOf(Gap(80_500, 17_000))) }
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
        library.create(RecordingKind.Meeting, Instant.parse("2026-08-31T15:00:00Z"), title = "Study group").let { r -> library.update(r.id) { it.copy(durationMs = 1_800_000) } }
        return id
    }

    /**
     * What the screen shows after someone has [used] it. Whatever loads meanwhile arrives on the thread that draws, as in a
     * real window. Otherwise parts can be missing from the picture.
     */
    protected fun draw(name: String, width: Int, height: Int, model: AppModel = app.model, used: suspend Screen.() -> Unit = {}) = runBlocking {
        ImageComposeScene(width, height, Density(1.5f), coroutineContext[ContinuationInterceptor]!!) { App(model) }.use { scene ->
            Screen(scene).run {
                settle()
                used()
                save(name)
            }
        }
    }

    /** A drawn screen that can be used like a real one. */
    protected class Screen(private val scene: ImageComposeScene) {
        private var time = 0L

        /** Lets animations end, and pictures load. */
        suspend fun settle(frames: Int = 20) = repeat(frames) { scene.render(time); time += 50_000_000; delay(10) }

        private fun SemanticsNode.withInside(): List<SemanticsNode> = listOf(this) + children.flatMap { it.withInside() }
        private fun parts(text: String) = scene.semanticsOwners.flatMap { it.rootSemanticsNode.withInside() }.filter { part ->
            val says = part.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + part.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()
            says.any { text in it } && !part.boundsInRoot.isEmpty
        }

        fun shows(text: String) = parts(text).isNotEmpty()

        /** On the last thing that says this, because a dialog comes after everything that is under it. */
        suspend fun click(text: String) {
            val at = parts(text).lastOrNull()?.boundsInRoot?.center ?: fail("Nothing says $text")
            for (event in listOf(PointerEventType.Move, PointerEventType.Press, PointerEventType.Release)) scene.sendPointerEvent(event, at)
            settle()
        }

        /** Into the last field on the screen. */
        suspend fun type(text: String) {
            val field = scene.semanticsOwners.flatMap { it.rootSemanticsNode.withInside() }.last { SemanticsActions.SetText in it.config }
            assertTrue(field.config[SemanticsActions.SetText].action!!(AnnotatedString(text)))
            settle()
        }

        /** Turns the wheel until this comes up. How far one turn goes depends on the computer. */
        suspend fun scrollTo(text: String) {
            for (turn in 1..50) {
                if (shows(text)) return
                scene.sendPointerEvent(PointerEventType.Scroll, Offset(300f, 700f), scrollDelta = Offset(0f, 5f))
                settle(frames = 4)
            }
            fail("$text never comes up")
        }

        fun save(name: String) {
            val target = File("build/screens/$name.png").apply { parentFile.mkdirs() }
            target.writeBytes(scene.render(time).encodeToData(EncodedImageFormat.PNG)!!.bytes)
            assertTrue(target.length() > 5_000, "$name looks blank")
        }
    }

    /** As someone in front of a board would photograph it. */
    protected fun board(text: String): BufferedImage = BufferedImage(1_600, 1_200, BufferedImage.TYPE_INT_RGB).apply {
        createGraphics().run {
            setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
            color = Color(0x2C5F50)
            fillRect(0, 0, width, height)
            color = Color.WHITE
            font = Font(Font.SANS_SERIF, Font.PLAIN, 120)
            drawString(text, 120, 600)
            dispose()
        }
    }

    protected fun waitForPictures(id: String, count: Int) = runBlocking {
        withTimeout(30_000) { app.glaud.library.items.first { items -> items.find { it.recording.id == id }!!.recording.pictures.size == count } }
    }

    protected class Copied(private val what: Any, private val flavor: DataFlavor, private val text: String? = null) : Transferable {
        override fun getTransferDataFlavors() = listOfNotNull(flavor, text?.let { DataFlavor.stringFlavor }).toTypedArray()
        override fun isDataFlavorSupported(flavor: DataFlavor) = flavor in transferDataFlavors
        override fun getTransferData(flavor: DataFlavor): Any = if (flavor == DataFlavor.stringFlavor) text!! else what
    }
}
