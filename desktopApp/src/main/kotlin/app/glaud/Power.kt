package app.glaud

import app.glaud.audio.CaptureHelper
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout

/** Whether this is a laptop that is not plugged in. If that cannot be found out, it is plugged in. */
internal fun isOnBattery(): Boolean = runCatching { askComputer() }.getOrDefault(false)

/** The same, but fails if the computer does not answer. */
internal fun askComputer(): Boolean {
    if (!CaptureHelper.isMac) return powerLineStatus() == OFFLINE
    val answer = ProcessBuilder("pmset", "-g", "ps").start().inputStream.bufferedReader().readText()
    check("drawing from" in answer) { answer }
    return "'Battery Power'" in answer
}

private const val OFFLINE: Byte = 0

/** The first byte that Windows' GetSystemPowerStatus fills in. */
private fun powerLineStatus(): Byte = Arena.ofConfined().use { arena ->
    val function = SymbolLookup.libraryLookup("kernel32", arena).find("GetSystemPowerStatus").get()
    val call = Linker.nativeLinker().downcallHandle(function, FunctionDescriptor.of(ValueLayout.JAVA_INT, ValueLayout.ADDRESS))
    val status = arena.allocate(12)
    check(call.invokeWithArguments(status) as Int != 0)
    status.get(ValueLayout.JAVA_BYTE, 0)
}
