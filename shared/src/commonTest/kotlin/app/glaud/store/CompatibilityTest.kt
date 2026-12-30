package app.glaud.store

import app.glaud.data.RecordingKind
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals

/** Files written before the packages were organised still have their original serializer names, and some have parts that Glaud no longer needs. */
class CompatibilityTest {
    @Test
    fun opensFilesFromTheOldPackages() {
        val root = Files.createTempDirectory("glaud").toFile()
        try {
            val id = "20260101-090000-abcd"
            val folder = File(root, "recordings/$id").apply { mkdirs() }
            folder.resolve("recording.json").writeText("""{"id":"$id","title":"Old class","kind":"Class","createdAtMs":1767262800000,"answeredMeetings":[12000]}""")
            folder.resolve("transcript.json").writeText("""{"segments":[{"startMs":0,"endMs":1000,"text":"Hello","speaker":0}],"speakers":[{"id":0,"name":"A","voiceprint":[1.0]}]}""")
            File(root, "settings.json").writeText("""{"computer":{"name":"PC","hosts":["127.0.0.1"],"port":47800,"fingerprint":"${"0".repeat(64)}","token":"${"x".repeat(32)}"}}""")
            File(root, "voices.json").writeText("""[{"name":"A","voiceprint":[1.0]}]""")
            val library = Library(root)
            assertEquals("Old class", library.get(id)?.title)
            assertEquals(RecordingKind.Class, library.get(id)?.kind)
            assertEquals("Hello", library.transcript(id)?.segments?.single()?.text)
            assertEquals("PC", library.settings.value.computer?.name)
            assertEquals(listOf("A"), library.voices.all.value.map { it.name })
        } finally {
            root.deleteRecursively()
        }
    }
}
