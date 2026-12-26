package app.glaud.local

import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.glaud.Glaud
import app.glaud.audio.PcmSink
import app.glaud.calendar.CalendarEvent
import app.glaud.data.Folder
import app.glaud.data.Recording
import app.glaud.data.RecordingKind
import app.glaud.data.Segment
import app.glaud.data.Transcript
import app.glaud.picture.PicturesForChat
import app.glaud.prompt.Passage
import app.glaud.store.ChatApp
import app.glaud.ui.App
import app.glaud.ui.AppModel
import app.glaud.ui.Platform
import app.glaud.ui.Tab
import app.glaud.work.Device
import app.glaud.work.LocalModels
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.jetbrains.skia.EncodedImageFormat
import org.junit.Assume.assumeFalse

/** The module as the base app sees it. */
class OnDeviceModelsTest {
    private val root = Files.createTempDirectory("glaud").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val device = Device(isPhone = false, threads = 2, memoryBytes = 16_000_000_000, programs = root)
    private val recording = Recording("20260901-090000-abcd", "Biology 101", RecordingKind.Class, 1_756_700_000_000)
    private val transcript = Transcript(listOf(Segment(0, 1_000, "The cell makes energy.")))

    @AfterTest
    fun cleanUp() {
        runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
        root.deleteRecursively()
    }

    private fun find() = assertIs<OnDeviceModels>(LocalModels.find(root, device, scope), "is it still listed in META-INF/services?")

    @Test
    fun theAppFindsThem() = runBlocking<Unit> {
        val models = find()
        assertFalse(models.ready.value)
        assertContains(assertFailsWith<IllegalStateException> { models.summarize(recording, transcript) {} }.message.orEmpty(), "chat app")
    }

    /** Nobody answers at this address. */
    private val away = OwnServer("http://127.0.0.1:9/v1", "big")

    @Test
    fun anOwnServerIsRememberedAndCountsAsReady() = runBlocking {
        find().use(away)
        val models = find()
        assertEquals(away, models.server.value)
        assertTrue(models.ready.value)
        assertFailsWith<IOException> { models.answer("Why?", listOf(Passage(recording, 0, "Because."))) {} }
        models.use(null)
        withTimeout(30_000) { models.ready.first { !it } }
        Unit
    }

    @Test
    fun removesModelsThatWereReplaced() {
        for (name in listOf(
            "models/gemma/old.litertlm",
            "models/summary/old.gguf",
            "models/summary/gemma-4-e4b-q4.gguf",
            "models/summary/ternary-bonsai-2.5-27b.gguf",
            "models/parakeet/tokens.txt",
        )) {
            File(root, name).apply { parentFile.mkdirs() }.writeText("x")
        }
        find()
        assertEquals(setOf("tokens.txt"), File(root, "models").walk().filter { it.isFile }.map { it.name }.toSet())
    }

    /** What the graphics driver says can change from one start to the next. A download of 5 GB must not depend on it. */
    @Test
    fun keepsAndUsesWhicheverCurrentModelIsHere() {
        assertEquals(null, find().begun())
        for (model in LocalModel.all) {
            val part = File(root, "models/${model.file.path}.part").apply { parentFile.mkdirs(); writeText("x") }
            assertEquals(model.name, find().begun()?.model?.name)
            assertTrue(part.delete(), "${model.name} is gone")
        }
    }

    /** Asking the engine what it can use took 5.6 seconds on a Mac that had not used it for a while, on the thread that draws the screen. */
    @Test
    fun startingDoesNotWaitForTheEngine() = runBlocking {
        assumeFalse(System.getProperty("os.name").startsWith("Windows")) // this needs a program that is a script
        val asked = File(root, "asked")
        File(root, "llama/llama-server").apply { parentFile.mkdirs(); writeText("#!/bin/sh\ntouch '$asked'\necho '  Vulkan0: Small (4096 MiB, 4000 MiB free)'\n"); setExecutable(true) }
        val models = find()
        assertEquals(null, models.begun())
        assertFalse(models.ready.value)
        assertFalse(asked.exists())
        assertEquals(LocalModel.phone.name, models.best().model.name)
        assertTrue(asked.exists())
    }

    /** Draws the settings without opening a window and saves them to build/screens for a look. */
    @Test
    fun drawsItsSettings() {
        val glaud = Glaud(root, device, scope) { NoSpeaker }
        val models = assertIs<OnDeviceModels>(glaud.localModels)
        val app = AppModel(glaud, NoPlatform).apply { tab = Tab.Settings }
        fun draw(name: String) = ImageComposeScene(1680, 2400, Density(1.5f)) { App(app) }.use { scene ->
            var time = 0L
            repeat(20) { scene.render(time); time += 50_000_000; Thread.sleep(20) } // let animations settle, and the best model be found
            File("build/screens/$name.png").apply { parentFile.mkdirs() }.writeBytes(scene.render(time).encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        draw("nothing-set-up")
        models.offered = listOf(OwnServer("http://127.0.0.1:1234/v1", "gemma-4-31b"), OwnServer("http://127.0.0.1:1234/v1", "qwen4-35b-a3b"))
        draw("choosing")
        models.use(models.offered!!.first())
        draw("connected")
    }

    private object NoSpeaker : PcmSink {
        override fun write(samples: ShortArray) = Unit
        override fun close() = Unit
    }

    private object NoPlatform : Platform {
        override val isPhone = false
        override fun startRecording(kind: RecordingKind, folder: Folder?) = Unit
        override fun importAudio() = Unit
        override fun choosePictures() = Unit
        override fun pastePictures() = false
        override fun openChat(text: String, app: ChatApp) = ""
        override fun saveOrShareFile(name: String, text: String, pictures: Map<String, File>) = Unit
        override fun shareForChat(name: String, pictures: PicturesForChat, app: ChatApp?, text: (String?) -> String) = Unit
        override fun openChatWithAudio(name: String, audio: File, prompt: String, pictures: PicturesForChat?, app: ChatApp) = Unit
        override fun openCalendar(event: CalendarEvent) = Unit
        override fun continueRecording(id: String) = Unit
        override fun copy(text: String) = Unit
    }
}
