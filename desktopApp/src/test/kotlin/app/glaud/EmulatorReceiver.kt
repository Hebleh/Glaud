package app.glaud

import app.glaud.ai.local.Device
import app.glaud.ai.local.LocalModel
import app.glaud.audio.CaptureHelper
import app.glaud.audio.SpeakerSink
import app.glaud.sync.Receiver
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
    val glaud = Glaud(root, Device(threads = 4, CaptureHelper.packaged("llama/llama-server")!!, LocalModel.phone), CoroutineScope(Dispatchers.Default), ::SpeakerSink)
    val receiver = Receiver(glaud.library, glaud.processor, glaud::canSummarize)
    SyncServer(receiver, ReceiverIdentity(root), bind = InetAddress.getLoopbackAddress(), announce = false).use { server ->
        println(server.pairing().copy(hosts = listOf("10.0.2.2")).toLink())
        while (System.`in`.read() >= 0) { // wait
        }
    }
    System.exit(0)
}
