package app.glaud

import app.glaud.ai.Workload
import app.glaud.audio.SpeakerSink
import app.glaud.sync.ReceiverIdentity
import app.glaud.sync.SyncServer
import java.io.File
import java.net.InetAddress
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers

/**
 * A computer for the Android emulator to send recordings to: `gradlew :desktopApp:emulatorReceiver`.
 * Listens on this machine only (the emulator sees it as 10.0.2.2) and stops when stdin closes.
 */
fun main(args: Array<String>) {
    val root = File(args[0]).apply { mkdirs() }
    val glaud = Glaud(root, Workload(threads = 4, contextTokens = 8_192, allowGpu = false), CoroutineScope(Dispatchers.Default), ::SpeakerSink)
    SyncServer(glaud.library, glaud.processor, ReceiverIdentity(root), InetAddress.getLoopbackAddress(), announce = false, canSummarize = glaud::canSummarize).use { server ->
        println(server.pairing().copy(hosts = listOf("10.0.2.2")).toLink())
        while (System.`in`.read() >= 0) { // wait
        }
    }
    System.exit(0)
}
