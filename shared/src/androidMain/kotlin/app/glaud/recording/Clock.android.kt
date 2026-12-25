package app.glaud.recording

import android.os.SystemClock

internal actual fun steadyClockMs(): Long = SystemClock.elapsedRealtime()
