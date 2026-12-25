package app.glaud.speech

import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class CheckpointTest {
    @Test
    fun keepsOnlyWordsWhenAnOldSpeakerEntryIsPresent() {
        val file = Files.createTempFile("glaud-checkpoint", ".partial").toFile()
        try {
            file.writeText("{\"next\":16000,\"words\":[{\"text\":\"Hello\",\"startMs\":0,\"endMs\":1000}],\"voices\":[{\"print\":[1],\"turns\":[]}]}\n")
            val progress = Checkpoint(file).load()
            assertEquals(16_000, progress.nextSample)
            assertEquals(listOf("Hello"), progress.words.map { it.text })
            assertFalse("voices" in file.readText())
        } finally {
            file.delete()
        }
    }
}
