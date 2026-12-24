package app.glaud.audio

import android.os.SystemClock

internal actual fun steadyClockMs(): Long = SystemClock.elapsedRealtime()
