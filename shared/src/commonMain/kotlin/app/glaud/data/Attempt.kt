package app.glaud.data

/** Runs something that may fail without anyone needing to know, such as closing a broken device. */
fun attempt(block: () -> Unit) {
    try {
        block()
    } catch (_: Exception) {
    }
}
