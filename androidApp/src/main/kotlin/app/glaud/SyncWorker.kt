package app.glaud

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.glaud.store.Recording
import app.glaud.sync.Pairing
import app.glaud.sync.SyncClient
import java.io.IOException
import java.net.Inet4Address
import java.util.concurrent.TimeUnit
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Sends waiting recordings to the paired computer and collects the notes. Works on any network where the
 * computer can be reached, and otherwise keeps the recordings here and tries again later.
 */
class SyncWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    private val library = context.glaud.library

    override suspend fun doWork(): Result {
        running = true
        try {
            val result = sync()
            if (result == Result.retry()) applicationContext.glaud.resumeWork() // the computer is away, so do without it
            return result
        } finally {
            running = false
        }
    }

    private suspend fun sync(): Result = withContext(Dispatchers.IO) {
        val pairing = library.settings.value.computer ?: return@withContext Result.success()
        if (waiting().isEmpty()) return@withContext Result.success()
        try {
            val client = SyncClient(pairing)
            val host = runInterruptible { client.findHost() }
                ?: discover(pairing)?.let { found -> runInterruptible { client.findHost(listOf(found)) } }
                ?: return@withContext Result.retry()
            val sent = HashSet<String>()
            val started = TimeSource.Monotonic.markNow()
            // Android stops a worker after ten minutes. Longer jobs are picked up by the next attempt.
            while (waiting().isNotEmpty() && started.elapsedNow() < 480.seconds) {
                for (recording in waiting()) {
                    if (sent.add(recording.id)) {
                        runInterruptible {
                            client.send(host, recording, library.audioFile(recording.id), library.voices.value) {
                                if (Thread.interrupted()) throw InterruptedException() // Android asked us to stop
                            }
                        }
                    }
                    collect(client, host, recording, pairing.name)
                }
                if (waiting().isNotEmpty()) delay(10.seconds)
            }
        } catch (_: IOException) {
            return@withContext Result.retry()
        }
        if (waiting().isEmpty()) Result.success() else Result.retry()
    }

    private fun waiting() = library.items.value.map { it.recording }.filter { it.sendToComputer && it.durationMs != null }

    private fun collect(client: SyncClient, host: String, recording: Recording, computer: String) {
        val result = client.result(host, recording.id)
        if (!result.done) return
        result.transcript?.let { library.saveTranscript(recording.id, it) }
        result.summary?.let { library.saveSummary(recording.id, it) }
        library.update(recording.id) { it.copy(sendToComputer = false, error = result.error?.let { error -> "$computer: $error" }) }
        if (result.error == null) notifyReady(applicationContext, recording)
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

        /** Starts now if the network allows it, otherwise as soon as it does. */
        fun start(context: Context) {
            val mobile = context.glaud.library.settings.value.useMobileData
            val request = OneTimeWorkRequestBuilder<SyncWorker>()
                .setConstraints(Constraints(requiredNetworkType = if (mobile) NetworkType.CONNECTED else NetworkType.UNMETERED))
                .setBackoffCriteria(BackoffPolicy.LINEAR, 5, TimeUnit.MINUTES)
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
