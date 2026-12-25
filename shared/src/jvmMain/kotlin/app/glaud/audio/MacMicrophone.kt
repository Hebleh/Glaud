package app.glaud.audio

import java.util.concurrent.TimeUnit
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** A microphone as macOS describes it. [connection] is a word such as `builtin`, `usb`, `bluetooth` or `virtual`. */
internal data class MacMicrophone(val name: String, val connection: String, val isChosen: Boolean)

private val notPluggedIn = setOf("bluetooth", "virtual", "unknown") // macOS says "unknown" for Bluetooth LE, among others

/**
 * What to use for a class instead of the microphone that is chosen in macOS, or null if that one is fine. AirPods hear
 * whoever wears them and not the professor, and a virtual microphone belongs to an app and hears no room at all. The phone
 * does the same. One that is plugged in is there on purpose.
 */
internal fun List<MacMicrophone>.betterForClass(): MacMicrophone? {
    val chosen = find { it.isChosen } ?: return null
    return if (chosen.connection in notPluggedIn) find { it.connection == "builtin" } else null
}

/** Takes about 0.2 seconds. Empty if macOS does not answer soon, because a recording must not wait for this. */
internal fun macMicrophones(): List<MacMicrophone> = try {
    val process = ProcessBuilder("system_profiler", "-json", "SPAudioDataType").redirectError(ProcessBuilder.Redirect.DISCARD).start()
    try {
        if (process.waitFor(2, TimeUnit.SECONDS)) parseMicrophones(process.inputReader().readText()) else emptyList()
    } finally {
        process.destroy()
    }
} catch (_: Exception) {
    emptyList()
}

internal fun parseMicrophones(report: String): List<MacMicrophone> =
    Json.parseToJsonElement(report).jsonObject.getValue("SPAudioDataType").jsonArray
        .flatMap { it.jsonObject.getValue("_items").jsonArray }.map { it.jsonObject }
        .filter { "coreaudio_device_input" in it }
        .map { device ->
            fun text(key: String) = device[key]?.jsonPrimitive?.content.orEmpty()
            MacMicrophone(
                name = text("_name"),
                connection = text("coreaudio_device_transport").removePrefix("coreaudio_device_type_"),
                isChosen = text("coreaudio_default_audio_input_device") == "spaudio_yes",
            )
        }
