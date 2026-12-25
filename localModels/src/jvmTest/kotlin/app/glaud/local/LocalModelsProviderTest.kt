package app.glaud.local

import app.glaud.work.Device
import app.glaud.work.LocalModels
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertIs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking

/** The real provider must be found through the service file, not by a direct constructor call. */
class LocalModelsProviderTest {
    @Test
    fun findsTheRealLocalModels() {
        val root = Files.createTempDirectory("glaud").toFile()
        val scope = CoroutineScope(Dispatchers.Default)
        try {
            val models = LocalModels.find(root, Device(isPhone = false, threads = 2, memoryBytes = 0, programs = root), scope)
            assertIs<OnDeviceModels>(models, "META-INF/services must name the real provider")
        } finally {
            runBlocking { scope.coroutineContext[Job]!!.cancelAndJoin() }
            root.deleteRecursively()
        }
    }
}
