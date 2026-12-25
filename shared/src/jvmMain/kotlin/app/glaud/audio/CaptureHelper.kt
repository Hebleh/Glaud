package app.glaud.audio

import app.glaud.audio.SAMPLE_RATE
import app.glaud.audio.OggOpusReader
import app.glaud.audio.OggOpusWriter
import app.glaud.audio.PcmSource
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.TargetDataLine
import kotlin.concurrent.thread
import kotlin.math.abs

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

