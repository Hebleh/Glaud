package app.glaud.work

import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertNull
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking

/** Listed in `META-INF/services` of these tests, as the localModels module is in the real app. */
class BrokenProvider : LocalModels.Provider {
    override fun create(root: File, device: Device, scope: CoroutineScope): LocalModels = throw NoClassDefFoundError("something is missing")
}

class LocalModelsTest {
    @Test
    fun brokenOnesCountAsNone() {
        val root = Files.createTempDirectory("glaud").toFile()
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            assertNull(LocalModels.find(root, Device(isPhone = false, threads = 1, memoryBytes = 0, root), scope))
        } finally {
            runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
            root.deleteRecursively()
        }
    }
}
