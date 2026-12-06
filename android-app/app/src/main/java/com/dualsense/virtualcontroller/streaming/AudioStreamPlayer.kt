package com.dualsense.virtualcontroller.streaming

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.SystemClock
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.atomic.AtomicLong

class AudioStreamPlayer {

    companion object {
        private const val SAMPLE_RATE = 48000
        private const val CHUNK_BYTES = 960
        private const val PACKET_SIZE = 8 + CHUNK_BYTES
    }

    @Volatile
    private var running = false

    @Volatile
    private var socket: DatagramSocket? = null

    private var rxThread: Thread? = null
    private var playThread: Thread? = null
    private var keepAliveThread: Thread? = null
    private var audioTrack: AudioTrack? = null

    private val queue = ArrayBlockingQueue<ByteArray>(8)
    private val sessionCounter = AtomicLong(0)

    @Volatile
    private var targetIp: String = ""

    @Volatile
    private var targetPort: Int = WifiPcClient.DEFAULT_AUDIO_PORT

    fun start(ip: String, port: Int = WifiPcClient.DEFAULT_AUDIO_PORT) {
        stop()
        if (ip.isBlank()) return

        val mySession = sessionCounter.incrementAndGet()
        targetIp = ip.trim()
        targetPort = port
        queue.clear()
        running = true

        val minBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_STEREO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(CHUNK_BYTES * 4)

        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_GAME)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(SAMPLE_RATE)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                    .build()
            )
            .setBufferSizeInBytes(minBuf)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .build()

        audioTrack = track
        track.play()

        rxThread = Thread({ runReceiveLoop(mySession) }, "AudioRx").apply {
            isDaemon = true
            start()
        }
        playThread = Thread({ runPlaybackLoop(track, mySession) }, "AudioPlay").apply {
            isDaemon = true
            start()
        }
    }

    private fun runReceiveLoop(mySession: Long) {
        var sock: DatagramSocket? = null
        try {
            val pcAddr = InetAddress.getByName(targetIp)
            sock = DatagramSocket().apply {
                soTimeout = 600
                receiveBufferSize = 65536
            }
            if (sessionCounter.get() != mySession || !running) {
                try { sock.close() } catch (_: Throwable) {}
                return
            }
            socket = sock

            val subBytes = "AUDIO_SUB".toByteArray(StandardCharsets.UTF_8)
            sock.send(DatagramPacket(subBytes, subBytes.size, pcAddr, targetPort))

            keepAliveThread = Thread({
                while (running && sessionCounter.get() == mySession && !sock.isClosed) {
                    try {
                        Thread.sleep(1500)
                        if (running && sessionCounter.get() == mySession && !sock.isClosed) {
                            sock.send(DatagramPacket(subBytes, subBytes.size, pcAddr, targetPort))
                        }
                    } catch (_: InterruptedException) {
                        break
                    } catch (_: Throwable) {
                    }
                }
            }, "AudioKeepAlive").apply {
                isDaemon = true
                start()
            }

            val buf = ByteArray(2048)
            while (running && sessionCounter.get() == mySession && !sock.isClosed) {
                try {
                    val pkt = DatagramPacket(buf, buf.size)
                    sock.receive(pkt)
                    if (sessionCounter.get() != mySession) break
                    if (pkt.length >= PACKET_SIZE &&
                        pkt.data[0] == 'A'.code.toByte() &&
                        pkt.data[1] == 'U'.code.toByte() &&
                        pkt.data[2] == 'D'.code.toByte() &&
                        pkt.data[3] == '1'.code.toByte()
                    ) {
                        val pcm = ByteArray(CHUNK_BYTES)
                        System.arraycopy(pkt.data, 8, pcm, 0, CHUNK_BYTES)
                        // Keep queue bounded (~30ms max) by dropping oldest packet on burst
                        while (queue.size >= 6) {
                            queue.poll()
                        }
                        queue.offer(pcm)
                    }
                } catch (_: SocketTimeoutException) {
                } catch (_: Throwable) {
                    if (!running || sessionCounter.get() != mySession) break
                }
            }

            if (!sock.isClosed && sessionCounter.get() == mySession) {
                val unsub = "AUDIO_UNSUB".toByteArray(StandardCharsets.UTF_8)
                try { sock.send(DatagramPacket(unsub, unsub.size, pcAddr, targetPort)) } catch (_: Throwable) {}
            }
        } catch (_: Throwable) {
        } finally {
            try { sock?.close() } catch (_: Throwable) {}
            if (sessionCounter.get() == mySession) {
                socket = null
            }
        }
    }

    private fun runPlaybackLoop(track: AudioTrack, mySession: Long) {
        while (running && sessionCounter.get() == mySession && audioTrack === track) {
            try {
                val pcm = queue.take()
                if (pcm.isEmpty() || !running || sessionCounter.get() != mySession || audioTrack !== track) break
                track.write(pcm, 0, pcm.size, AudioTrack.WRITE_BLOCKING)
            } catch (_: InterruptedException) {
                break
            } catch (_: Throwable) {
                if (!running || sessionCounter.get() != mySession || audioTrack !== track) break
                SystemClock.sleep(10)
            }
        }
    }

    fun stop() {
        sessionCounter.incrementAndGet()
        running = false
        queue.clear()
        queue.offer(ByteArray(0))
        try { socket?.close() } catch (_: Throwable) {}
        socket = null

        val track = audioTrack
        audioTrack = null
        if (track != null) {
            try { track.pause() } catch (_: Throwable) {}
            try { track.flush() } catch (_: Throwable) {}
            try { track.stop() } catch (_: Throwable) {}
            try { track.release() } catch (_: Throwable) {}
        }
    }
}
