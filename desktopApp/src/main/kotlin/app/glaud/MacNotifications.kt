package app.glaud

import app.glaud.audio.CaptureHelper
import app.glaud.data.attempt
import java.io.File
import java.lang.foreign.Arena
import java.lang.foreign.FunctionDescriptor
import java.lang.foreign.Linker
import java.lang.foreign.SymbolLookup
import java.lang.foreign.ValueLayout.ADDRESS
import java.lang.foreign.ValueLayout.JAVA_BOOLEAN
import java.lang.invoke.MethodHandle

/** Shows notifications with `native/notify`, because macOS does not always take them from Java. A click on one leaves [showRequest]. */
internal class MacNotifications(showRequest: File) {
    private var notify: MethodHandle? = null
    val isLoaded: Boolean get() = notify != null

    init {
        val library = File(CaptureHelper.programs, "libglaud-notify.dylib")
        if (library.exists()) attempt {
            val functions = SymbolLookup.libraryLookup(library.toPath(), Arena.global())
            fun function(name: String, type: FunctionDescriptor) = Linker.nativeLinker().downcallHandle(functions.find(name).get(), type)
            Arena.ofConfined().use { function("glaud_ask", FunctionDescriptor.ofVoid(ADDRESS)).invokeWithArguments(it.allocateFrom(showRequest.path)) }
            notify = function("glaud_notify", FunctionDescriptor.of(JAVA_BOOLEAN, ADDRESS, ADDRESS, JAVA_BOOLEAN))
        }
    }

    /** False if macOS did not take it, so that Java can try. */
    fun show(title: String, text: String, sound: Boolean): Boolean {
        var taken = false
        attempt {
            Arena.ofConfined().use { taken = notify?.invokeWithArguments(it.allocateFrom(title), it.allocateFrom(text), sound) == true }
        }
        return taken
    }
}
