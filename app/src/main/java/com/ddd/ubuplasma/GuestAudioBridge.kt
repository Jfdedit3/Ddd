package com.ddd.ubuplasma

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.io.Closeable
import java.io.File
import java.io.DataInputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.SecureRandom
import kotlin.concurrent.thread

/** Authenticated, loopback-only PCM output for the guest. No microphone access. */
class GuestAudioBridge(private val directory: File, private val log: (String) -> Unit) : Closeable {
    private val server = ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))
    private val token = ByteArray(32).also { SecureRandom().nextBytes(it) }
    @Volatile private var closed = false
    @Volatile private var client: Socket? = null

    fun start() {
        val hex = token.joinToString("") { "%02x".format(it.toInt() and 255) }
        File(directory, "audio.endpoint").writeText("${server.localPort} $hex\n")
        thread(name = "ddd-guest-audio", isDaemon = true) {
            while (!closed) {
                try {
                    server.accept().use { socket ->
                        client = socket
                        if (closed) return@use
                        socket.soTimeout = 5000
                        val input = DataInputStream(socket.getInputStream())
                        val supplied = ByteArray(token.size)
                        input.readFully(supplied)
                        if (!java.security.MessageDigest.isEqual(supplied, token)) return@use
                        socket.soTimeout = 10000
                        val min = AudioTrack.getMinBufferSize(48000, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT)
                        check(min > 0) { "AudioTrack buffer: $min" }
                        val track = AudioTrack.Builder()
                            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build())
                            .setAudioFormat(AudioFormat.Builder().setSampleRate(48000).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
                            .setBufferSizeInBytes(maxOf(min, 16384))
                            .setTransferMode(AudioTrack.MODE_STREAM).build()
                        try {
                            check(track.state == AudioTrack.STATE_INITIALIZED)
                            track.play()
                            socket.getOutputStream().write(1)
                            log("[Audio] Flux PCM Ubuntu connecté à AudioTrack")
                            val buffer = ByteArray(4096)
                            var first = true
                            while (!closed) {
                                input.readFully(buffer)
                                var offset = 0
                                while (offset < buffer.size && !closed) {
                                    val count = track.write(buffer, offset, buffer.size - offset, AudioTrack.WRITE_BLOCKING)
                                    check(count > 0) { "AudioTrack write: $count" }
                                    offset += count
                                }
                                if (first && offset == buffer.size) {
                                    log("[Audio] Écriture PCM Android PASS")
                                    first = false
                                }
                            }
                        } finally {
                            runCatching { track.stop() }
                            track.release()
                        }
                    }
                } catch (e: Exception) {
                    if (!closed) log("[Audio] Flux interrompu : ${e.javaClass.simpleName}: ${e.message}")
                } finally { client = null }
            }
        }
    }

    override fun close() {
        closed = true
        runCatching { server.close() }
        runCatching { client?.close() }
        File(directory, "audio.endpoint").delete()
    }
}
