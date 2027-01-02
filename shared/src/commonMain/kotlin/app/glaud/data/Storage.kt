package app.glaud.data

import java.io.File
import java.io.FileDescriptor
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

private val isMac = System.getProperty("os.name").orEmpty().startsWith("Mac")

/**
 * Waits until everything that was [written] to this file is on the storage itself, so that it also survives a dead battery.
 *
 * On a Mac, `sync` ends in the memory of the storage, and only a channel goes all the way. It is one of its own, because Java
 * closes the channel of a thread that is interrupted, as when a recording stops. That must not close the recording's file.
 */
fun File.forceOntoStorage(written: FileDescriptor) {
    written.sync()
    if (isMac) attempt { FileChannel.open(toPath(), StandardOpenOption.WRITE).use { it.force(true) } }
}
