package app.glaud.audio

import java.io.File

/** Finds the capture helper built from `native/capture`, both in development and in the installed app. */
object CaptureHelper {
    val isWindows = System.getProperty("os.name").startsWith("Windows")
    val isMac = System.getProperty("os.name").startsWith("Mac")

    /** The folder with the programs that are packaged with the app. */
    val programs = File(System.getProperty("compose.application.resources.dir") ?: ".")

    private val file: File? = File(programs, if (isWindows) "glaud-capture.exe" else "glaud-capture").takeIf { it.exists() }

    val isAvailable: Boolean get() = file != null

    fun start(vararg arguments: String): Process? = file?.let {
        it.setExecutable(true)
        ProcessBuilder(it.path, *arguments).redirectError(ProcessBuilder.Redirect.DISCARD).start()
    }
}
