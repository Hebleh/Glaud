package app.glaud

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.glaud.audio.CaptureHelper
import app.glaud.audio.OggOpusReader
import app.glaud.data.Pairing
import app.glaud.data.Picture
import app.glaud.data.RecordingKind
import app.glaud.picture.PicturesForChat
import app.glaud.prompt.pictureIn
import app.glaud.store.ChatApp
import app.glaud.ui.AppModel
import app.glaud.ui.Platform
import app.glaud.ui.Tab
import java.awt.Color
import java.awt.datatransfer.Clipboard
import java.awt.datatransfer.ClipboardOwner
import java.awt.datatransfer.DataFlavor
import java.awt.datatransfer.StringSelection
import java.awt.datatransfer.Transferable
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.FileTime
import java.text.Normalizer
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.imageio.ImageIO
import kotlin.coroutines.ContinuationInterceptor
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue

/** Every screen, and what its buttons do. */
class ScreensTest : DrawnScreens() {
    @Test
    fun drawsEveryScreen() {
        draw("empty", 630, 1290)
        val id = addLecture()
        draw("phone-list", 630, 1290)
        app.model.open(id)
        draw("phone-recording", 630, 1290)
        File(root, "recordings/$id/summary.md").run { val text = readText(); delete(); draw("phone-transcript", 630, 1290); writeText(text) }
        draw("computer-recording", 1680, 1110)
        app.model.tab = Tab.Ask
        draw("phone-ask", 630, 1290)
        app.model.tab = Tab.Settings
        draw("computer-settings", 1680, 3000)
        val home = Pairing("Home PC", listOf("192.168.1.5"), 47_800, "a".repeat(64), "b".repeat(43), relay = "c".repeat(40))
        app.glaud.library.updateSettings { it.copy(computer = home) }
        draw("computer-settings-paired", 1680, 3000)
        // As if other devices could connect, which a test must not really allow.
        val receiving = AppModel(app.glaud, object : Platform by app { override fun pairing() = home }).apply { tab = Tab.Settings }
        app.glaud.library.updateSettings { it.copy(computer = null) }
        draw("computer-settings-receiving", 1680, 3000, receiving)
    }

    @Test
    fun firefoxPictureAddressStillAddsPicture() {
        val id = addLecture()
        app.model.open(id)
        assertTrue(app.pictures.add(Copied(board("Firefox"), DataFlavor.imageFlavor, " https://example.com/board.png ")))
        assertTrue(app.pictures.add(Copied(board("Firefox HTTP"), DataFlavor.imageFlavor, "http://example.com/board.png")))
        waitForPictures(id, 2)
        assertFalse(app.pictures.add(Copied(board("A1"), DataFlavor.imageFlavor, "copied cells")))
        assertFalse(app.pictures.add(Copied(board("A1"), DataFlavor.imageFlavor, "https://example.com/a b")))
    }

    @Test
    fun picturesShowWhereTheyBelong() {
        val id = addLecture() // from 9:00 to 10:23 UTC
        app.model.open(id)
        val name = DateTimeFormatter.ofPattern("'Screenshot 'yyyy-MM-dd' at 'HH.mm.ss'.png'").withZone(ZoneId.systemDefault()).format(Instant.parse("2026-09-01T09:01:10Z"))
        val file = File(root, name).apply { ImageIO.write(board("6 CO₂ + 6 H₂O → …"), "png", this) }
        assertTrue(app.pictures.add(Copied(listOf(file, File(root, "settings.json")), DataFlavor.javaFileListFlavor)))
        waitForPictures(id, 1)
        assertEquals(70_000, app.glaud.library.get(id)!!.pictures.single().atMs)
        assertTrue(app.pictures.add(Copied(board("Calvin cycle"), DataFlavor.imageFlavor)), "a picture without a file")
        waitForPictures(id, 2)
        assertFalse(app.pictures.add(Copied(board("A1"), DataFlavor.imageFlavor, "copied cells")), "text stays text")
        assertFalse(app.pictures.add(Copied(listOf(File(root, "notes.txt")), DataFlavor.javaFileListFlavor)))
        // Nothing in this one says when it was taken, and it was copied here later.
        val copied = File(root, "board.png").apply { ImageIO.write(board("ATP"), "png", this) }
        copied.setLastModified(Instant.parse("2026-09-01T09:01:15Z").toEpochMilli())
        Files.setAttribute(copied.toPath(), "creationTime", FileTime.from(Instant.now()))
        assertTrue(app.pictures.add(Copied(listOf(copied), DataFlavor.javaFileListFlavor)))
        waitForPictures(id, 3)
        assertEquals(75_000, app.glaud.library.get(id)!!.pictures.maxOf { it.atMs })
        app.glaud.library.removePicture(id, app.glaud.library.get(id)!!.pictures.last().file)
        app.glaud.library.movePicture(id, app.glaud.library.get(id)!!.pictures.first().file, 85_000)

        draw("phone-pictures", 630, 1290)
        draw("computer-pictures", 1680, 1110)
        File(root, "recordings/$id/summary.md").delete()
        draw("phone-transcript-pictures", 630, 1290)
    }

    /** What a chat app gets, and how, on a system that hands over short texts directly. */
    @Test
    fun handsOverEverythingThatBelongsToARecording() {
        val id = addLecture()
        val handedOver = ArrayList<String>()
        var tooLong = false
        fun asksForDates(text: String) = text.also { assertTrue("## For my calendar" in it) }
        val model = AppModel(app.glaud, object : Platform by app {
            override fun openChat(text: String, app: ChatApp) = "Sent as text".also { handedOver += "text for ${app.label}, ${pictureLines(asksForDates(text))} pictures" }
            override fun takesAsText(text: String, app: ChatApp) = !tooLong
            override fun takesPicturesWithAudio(app: ChatApp) = app != ChatApp.Gemini
            override fun shareForChat(name: String, pictures: PicturesForChat, app: ChatApp?, text: (String?) -> String) {
                handedOver += "$name for ${app?.label ?: "anyone"}, ${pictureLines(asksForDates(text(pictures.about)))} pictures"
            }
            override fun openChatWithAudio(name: String, audio: File, prompt: String, pictures: PicturesForChat?, app: ChatApp) {
                handedOver += "sound for ${app.label}, " + if ("I took pictures" in asksForDates(prompt)) "with pictures" else "without"
            }
        })
        fun getsAfter(action: (String) -> Unit): String = handedOver.apply { clear() }.let { action(id); it.single() }
        assertEquals("text for Gemini, 0 pictures", getsAfter(model::sendToChat))
        assertEquals("Sent as text", model.message)
        tooLong = true
        assertEquals("Biology 101: Photosynthesis, 1 Sep 2026 for Gemini, 0 pictures", getsAfter(model::sendToChat))
        tooLong = false
        app.glaud.library.addPicture(id, byteArrayOf(1), "jpg", atMs = 70_000, takenAtMs = null)
        assertEquals("Biology 101: Photosynthesis, 1 Sep 2026 for Gemini, 1 pictures", getsAfter(model::sendToChat))
        assertEquals("Biology 101: Photosynthesis, 1 Sep 2026 for anyone, 1 pictures", getsAfter(model::sendFileToChat))
        assertEquals("sound for Gemini, without", getsAfter(model::sendAudioToChat))
        assertTrue("the pictures stay here" in model.message!!)
        app.glaud.library.updateSettings { it.copy(chatApp = ChatApp.Claude) }
        assertEquals("sound for Claude, with pictures", getsAfter(model::sendAudioToChat))
    }

    private fun prepareExport(name: String): File {
        val folders = ArrayList<File>()
        val prepared = CountDownLatch(1)
        val prepare: (File) -> List<File> = { folder ->
            folders += folder
            File(folder, name).writeText(name)
            prepared.countDown()
            error("stop before the real clipboard and browser")
        }
        app.chat.copyFiles(ChatApp.Gemini, prepare)
        assertTrue(prepared.await(5, TimeUnit.SECONDS))
        return folders.single()
    }

    @Test
    fun handoversKeepRecentExportFolders() {
        val exports = File(root, "exports")
        val old = File(exports, (System.currentTimeMillis() - 2 * 60 * 60 * 1_000).toString()).apply { mkdirs() }
        File(old, "old.txt").writeText("old")
        val oldFile = File(exports, "old-transcript.txt").apply { writeText("old") }
        val first = prepareExport("first.txt")
        val second = prepareExport("second.txt")
        assertTrue(File(first, "first.txt").exists())
        assertTrue(File(second, "second.txt").exists())
        assertFalse(old.exists())
        assertFalse(oldFile.exists())
    }

    private fun pictureLines(text: String) = text.lines().count { pictureIn(it) != null }

    @Test
    fun onlyFinishedRecordingsCanBeDeleted() {
        val library = app.glaud.library
        val id = addLecture()
        app.model.open(id)
        app.continueRecording(id)
        app.model.delete(id)
        draw("computer-running", 1680, 1110)
        app.glaud.recorder.stop()
        assertEquals(id, app.model.openRecording)
        assertEquals(4_980_000, library.get(id)?.durationMs)

        val playing = OggOpusReader(library.audioFile(id)) // which Windows takes as a reason to refuse
        app.model.delete(id)
        Thread.sleep(500)
        playing.close()
        runBlocking { withTimeout(30_000) { library.trash.first { it.isNotEmpty() } } }
        assertNull(library.get(id))
    }

    @Test
    fun showsWhetherTheComputerIsHeard() {
        app.startRecording(RecordingKind.Meeting)
        runBlocking { withTimeout(30_000) { app.glaud.recorder.live.first { it?.computerHeard == false } } }
        draw("computer-meeting", 1680, 1110)
        app.glaud.recorder.stop()
    }

    @Test
    fun quittingNeverEndsARecording() {
        assertFalse(app.refuseToQuit())
        app.startRecording(RecordingKind.Class)
        assertTrue(app.refuseToQuit())
        assertTrue(app.glaud.recorder.isRecording.value)
        draw("computer-refuses-to-quit", 1680, 1110)
        app.glaud.recorder.stop()
        assertFalse(app.refuseToQuit())
    }

    @Test
    fun relayScriptIsReadyToPaste() {
        val script = app.relayScript()
        assertTrue(Regex("const SECRET = '[0-9a-f]{64}';").containsMatchIn(script), script.take(600))
        assertTrue("function doPost(" in script)
    }

    @Test
    fun exportedNotesShowTheirPictures() {
        val id = addLecture()
        for (at in listOf(70_000L, 90_000L)) app.glaud.library.addPicture(id, byteArrayOf(at.toByte()), "png", atMs = at, takenAtMs = null)
        app.glaud.library.saveSummary(id, "## Key ideas\nLight becomes sugar (Picture 2).")
        val model = AppModel(app.glaud, object : Platform by app {
            override fun saveOrShareFile(name: String, text: String, pictures: Map<String, File>) = app.chat.saveNotes(File(root, "My notes.md"), text, pictures)
        })
        model.exportNotes(id)
        val notes = File(root, "My notes/My notes.md").readText()
        val links = Regex("!?\\[Picture (\\d)]\\(<(.+?)>\\)").findAll(notes).map { it.groupValues[1] to it.groupValues[2] }.toList()
        assertEquals(listOf("2", "1", "2"), links.map { it.first }, "in the summary, and where they belong in the transcript:\n$notes")
        for ((number, link) in links) assertContentEquals(byteArrayOf(if (number == "1") 70_000L.toByte() else 90_000L.toByte()), File(root, "My notes/$link").readBytes())

        assertTrue(app.glaud.library.pictureFile(id, app.glaud.library.get(id)!!.pictures.first().file).delete()) // lost on its way from the phone
        File(root, "My notes").deleteRecursively()
        model.exportNotes(id)
        assertEquals(notes, File(root, "My notes/My notes.md").readText())
    }

    @Test
    fun waitsForAnotherProgramToFreeTheClipboard() {
        var busyFor = 2
        val clipboard = object : Clipboard("test") {
            override fun setContents(contents: Transferable?, owner: ClipboardOwner?) {
                check(busyFor-- <= 0) { "cannot open system clipboard" }
                super.setContents(contents, owner)
            }
        }
        assertTrue(putOnClipboard(StringSelection("a transcript"), clipboard))
        assertEquals("a transcript", clipboard.getData(DataFlavor.stringFlavor))
        busyFor = Int.MAX_VALUE
        assertFalse(putOnClipboard(StringSelection("another one"), clipboard))
    }

    /** Uses a clipboard of its own, so that a test never replaces what someone has just copied. */
    @Test
    fun copiesFilesLikeTheFinder() {
        assumeTrue(CaptureHelper.isMac)
        val files = listOf("Biology 101.txt", "你好 & #1 100%.wav", "Café 한국어.png").map { File(root, it).apply { writeText("x") } }
        assertTrue(copyOnMac(files, clipboard = "glaud-test"))
        val read = $$"""
            ObjC.import('AppKit')
            const files = $.NSPasteboard.pasteboardWithName('glaud-test').readObjectsForClassesOptions($([$.NSURL]), $())
            ObjC.deepUnwrap(files.valueForKey('path')).join('\n')
        """
        val copied = ProcessBuilder("osascript", "-l", "JavaScript", "-e", read).start().inputStream.reader().readLines()
        assertEquals(files.map { it.path }, copied.map { Normalizer.normalize(it, Normalizer.Form.NFC) })
    }

    @Test
    fun qrCodeIsReadable() {
        val rows = app.qrCode("glaud://pair?n=PC&h=192.168.1.5&p=47800&f=${"a".repeat(64)}&t=${"b".repeat(43)}")
        assertTrue(rows.size >= 21 && rows.all { it.size == rows.size })
        assertTrue(rows[0].take(7).all { it }) // finder pattern
    }

    @Test
    fun trayIconShowsWhatIsGoingOn() {
        for (color in listOf(null, Color.RED)) {
            val icon = iconWithDot(color)
            ImageIO.write(icon, "png", File("build/screens/tray-${if (color == null) "idle" else "recording"}.png").apply { parentFile.mkdirs() })
            assertEquals(color != null, icon.getRGB(icon.width * 72 / 100, icon.height * 72 / 100) == Color.RED.rgb)
        }
    }

    @Test
    fun neverKeepsRecordingsAmongTheSourceCode() {
        val home = File(root, "home")
        val usual = File(home, "Glaud")
        val other = File(home, "Glaud recordings")
        assertEquals(usual, dataFolder(home))

        val sourceCode = File(usual, "settings.gradle.kts").apply { parentFile.mkdirs(); createNewFile() }
        assertEquals(other, dataFolder(home))
        File(other, "recordings").mkdirs()
        sourceCode.delete()
        assertEquals(other, dataFolder(home), "recordings must not seem to be gone once the source code is")

        File(usual, "recordings").mkdirs()
        assertEquals(usual, dataFolder(home), "whoever already has recordings there keeps seeing them")
    }

    /** Otherwise either a class costs more than it has to, or the window stands still. */
    @Test
    fun aWindowFollowsTheRecordingOnlyWhileItIsOpen() = runBlocking(Dispatchers.Main) {
        val window = object : LifecycleOwner { override val lifecycle = LifecycleRegistry(this) }
        val isOpen = mutableStateOf(true)
        val time = MutableStateFlow(0)
        var shown = -1
        ImageComposeScene(10, 10, Density(1f), coroutineContext[ContinuationInterceptor]!!) {
            CompositionLocalProvider(LocalLifecycleOwner provides window) {
                RestsWhenClosed(isOpen.value) { shown = time.collectAsStateWithLifecycle().value }
            }
        }.use { scene ->
            suspend fun shownAfter(change: () -> Unit): Int {
                change()
                repeat(10) { Snapshot.sendApplyNotifications(); scene.render(); delay(5) }
                return shown
            }
            assertEquals(0, shownAfter { })
            assertEquals(1, shownAfter { time.value = 1; window.lifecycle.currentState = Lifecycle.State.STARTED }, "it has just appeared")
            assertEquals(1, shownAfter { isOpen.value = false }.also { shownAfter { time.value = 2 } }.let { shown }, "it is closed")
            assertEquals(2, shownAfter { isOpen.value = true }, "it was opened again")
            assertEquals(3, shownAfter { time.value = 3 })
            assertEquals(3, shownAfter { window.lifecycle.currentState = Lifecycle.State.CREATED }.also { shownAfter { time.value = 4 } }.let { shown }, "it is minimized")
        }
    }

    @Test
    fun helperIsBundled() = assertTrue(CaptureHelper.isAvailable, "Rust is not installed, so calls cannot be recorded")
}
