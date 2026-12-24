package app.glaud

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/** Listed in `META-INF/services` of these tests, as the localModels module is in the real app. */
class BrokenProvider : LocalModels.Provider {
    override fun create(root: File, device: Device, scope: CoroutineScope): LocalModels = throw NoClassDefFoundError("something is missing")
}

class LocalModelsTest {
    @Test
    fun brokenOnesCountAsNone() {
        val root = Files.createTempDirectory("glaud").toFile()
        assertNull(LocalModels.find(root, Device(isPhone = false, threads = 1, memoryBytes = 0, root), CoroutineScope(Dispatchers.Default)))
        root.deleteRecursively()
    }
}
