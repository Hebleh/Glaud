package app.glaud

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Keeps track of what the phone has to spare, see [Capacity.ofPhone]. */
class PhoneCapacity(private val app: Application, scope: CoroutineScope) : BroadcastReceiver() {
    private data class State(
        val inFront: Boolean = false, val charging: Boolean = false, val batteryLow: Boolean = false, val warm: Boolean = false, val hot: Boolean = false,
    ) {
        val capacity get() = Capacity.ofPhone(inFront, charging, batteryLow, warm, hot)
    }

    private val power = app.getSystemService(PowerManager::class.java)
    private val state = MutableStateFlow(State().withBattery())
    val now: StateFlow<Capacity> = state.map { it.capacity }.stateIn(scope, SharingStarted.Eagerly, state.value.capacity)

    /** Whether Glaud is on screen. */
    val onScreen = MutableStateFlow(false)

    init {
        app.registerReceiver(this, IntentFilter(Intent.ACTION_BATTERY_CHANGED).apply { addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED) })
        scope.launch {
            onScreen.collectLatest { on ->
                if (!on) delay(5.seconds) // it may only have been a glance at something else, and starting over takes a moment too
                state.update { it.copy(inFront = on) }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) = state.update { it.withBattery() }

    private fun State.withBattery(): State {
        val battery = app.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return this
        val degrees = battery.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) / 10
        return copy(
            charging = battery.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0,
            batteryLow = battery.getBooleanExtra(BatteryManager.EXTRA_BATTERY_LOW, false) || power.isPowerSaveMode,
            // Once it is, it has to cool down a little. Otherwise the work would keep stopping and starting.
            warm = degrees >= if (warm) WARM - 2 else WARM,
            hot = degrees >= if (hot) HOT - 2 else HOT,
        )
    }

    private companion object {
        /** Degrees Celsius of the battery. In a pocket it has about 33, and at 38 a phone feels warm in the hand. */
        const val WARM = 38
        const val HOT = 42
    }
}

/** Goes on with what had to wait until the phone has more to spare. By then Android may have put Glaud to sleep, or closed it. */
class WaitingWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        running = true
        try {
            val glaud = applicationContext.glaud
            glaud.resumeWork()
            // Android stops a worker after ten minutes. Longer work goes on in the service, if this phone lets it start.
            withTimeoutOrNull(9.minutes) { glaud.processor.isBusy.first { !it } }
            glaud.processor.jobs.value.minOfOrNull { it.step }?.let { plan(applicationContext, it) }
            return Result.success()
        } finally {
            running = false
        }
    }

    companion object {
        @Volatile private var running = false

        /** Called when [first] is the first thing that has to wait. */
        fun waitFor(context: Context, first: Step) {
            if (!running) plan(context, first)
        }

        private fun plan(context: Context, first: Step) {
            val isText = first == Step.Transcribe
            val request = OneTimeWorkRequestBuilder<WaitingWorker>()
                .setConstraints(Constraints(requiresCharging = !isText, requiresBatteryNotLow = isText))
                .setInitialDelay(15, TimeUnit.MINUTES) // long over when a phone is plugged in at night, but it may also have to cool down
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork("waiting", if (running) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE, request)
        }
    }
}
