package app.glaud

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import app.glaud.data.Pairing
import java.net.Inet4Address
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Writes the transcript of a recording here if the paired computer has not done it after a while. [SyncWorker] sees to that
 * as well, but without a network it never starts.
 */
class LateWorker(context: Context, parameters: WorkerParameters) : Worker(context, parameters) {
    override fun doWork(): Result {
        applicationContext.glaud.resumeWork()
        return Result.success()
    }

    companion object {
        /** For a recording that has just ended. */
        fun plan(context: Context) {
            val request = OneTimeWorkRequestBuilder<LateWorker>().setInitialDelay(Glaud.WAIT_FOR_COMPUTER_MS + 60_000, TimeUnit.MILLISECONDS).build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}

/**
 * Sends waiting recordings to the paired computer and collects the notes, see [Glaud.sync]. Tries again later if the
 * computer cannot be reached. Android stops a worker after ten minutes, so long jobs take several turns.
 */
class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        running = true
        try {
            val done = applicationContext.glaud.sync(::discover)
            // Not Result.retry(), which waits longer after each attempt. Someone who has just come home should not wait hours.
            if (!done) start(applicationContext, delayMinutes = 15)
            return Result.success()
        } finally {
            running = false
        }
    }

    /** Asks the local network where the computer is now, in case its address changed since pairing. */
    private suspend fun discover(pairing: Pairing): String? {
        val nsd = applicationContext.getSystemService(NsdManager::class.java)
        val found = CompletableDeferred<NsdServiceInfo>()
        val address = CompletableDeferred<String>()
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(service: NsdServiceInfo) {
                if (service.serviceName == Pairing.serviceName(pairing.fingerprint)) found.complete(service)
            }
            override fun onServiceLost(service: NsdServiceInfo) = Unit
            override fun onDiscoveryStarted(type: String) = Unit
            override fun onDiscoveryStopped(type: String) = Unit
            override fun onStartDiscoveryFailed(type: String, error: Int) = Unit
            override fun onStopDiscoveryFailed(type: String, error: Int) = Unit
        }
        nsd.discoverServices(Pairing.SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        try {
            return withTimeoutOrNull(5.seconds) {
                val service = found.await()
                val callback = object : NsdManager.ServiceInfoCallback {
                    override fun onServiceUpdated(info: NsdServiceInfo) {
                        info.hostAddresses.filterIsInstance<Inet4Address>().firstOrNull()?.hostAddress?.let(address::complete)
                    }
                    override fun onServiceLost() = Unit
                    override fun onServiceInfoCallbackRegistrationFailed(error: Int) = Unit
                    override fun onServiceInfoCallbackUnregistered() = Unit
                }
                nsd.registerServiceInfoCallback(service, applicationContext.mainExecutor, callback)
                try {
                    address.await()
                } finally {
                    nsd.unregisterServiceInfoCallback(callback)
                }
            }
        } finally {
            nsd.stopServiceDiscovery(listener)
        }
    }

    companion object {
        @Volatile private var running = false

        /** Starts now, or as soon as the network allows it. */
        fun start(context: Context, delayMinutes: Long = 0) {
            val mobile = context.glaud.library.settings.value.useMobileData
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints(requiredNetworkType = if (mobile) NetworkType.CONNECTED else NetworkType.UNMETERED))
                .setInitialDelay(delayMinutes, TimeUnit.MINUTES)
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                "sync",
                // Let an upload in progress finish. A worker that is only waiting for its next attempt can start right away.
                if (running) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE,
                request,
            )
        }
    }
}
