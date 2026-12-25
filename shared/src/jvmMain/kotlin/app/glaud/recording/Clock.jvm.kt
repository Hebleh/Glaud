package app.glaud.recording

/** The clock on the wall, because Java's other one stops while a Mac sleeps. */
internal actual fun steadyClockMs(): Long = System.currentTimeMillis()
