package com.dualsense.virtualcontroller.streaming

import android.media.MediaCodec
import android.media.MediaFormat
import android.os.Build
import android.os.SystemClock
import android.view.Surface
import java.io.DataInputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.util.concurrent.atomic.AtomicLong

class VideoStreamPlayer(
    private val listener: Listener
) {
    interface Listener {
        fun onVideoSizeChanged(width: Int, height: Int)
        fun onVideoStats(fps: Int)
        fun onVideoError(message: String)
    }

    @Volatile
    private var running = false

    @Volatile
    private var activeSurface: Surface? = null

    @Volatile
    private var targetIp: String = ""

    @Volatile
    private var targetPort: Int = WifiPcClient.DEFAULT_VIDEO_PORT

    private var workerThread: Thread? = null
    private var outputThread: Thread? = null

    @Volatile
    private var activeSocket: Socket? = null

    @Volatile
    private var activeCodec: MediaCodec? = null

    private val sessionCounter = AtomicLong(0)

    fun start(ip: String, port: Int, surface: Surface) {
        stop()
        if (ip.isBlank() || !surface.isValid) return

        val mySession = sessionCounter.incrementAndGet()
        targetIp = ip.trim()
        targetPort = port
        activeSurface = surface
        running = true

        workerThread = Thread({ runStreamLoop(mySession) }, "VideoStreamPlayer").apply {
            isDaemon = true
            start()
        }
    }

    fun updateSurface(surface: Surface?) {
        val old = activeSurface
        activeSurface = surface
        if (old !== surface && running && surface != null && surface.isValid && targetIp.isNotBlank()) {
            start(targetIp, targetPort, surface)
        }
    }

    fun stop() {
        sessionCounter.incrementAndGet()
        running = false
        try { activeSocket?.close() } catch (_: Throwable) {}
        activeSocket = null
        releaseCodec()
        listener.onVideoStats(0)
    }

    private fun runStreamLoop(mySession: Long) {
        while (running && sessionCounter.get() == mySession) {
            val surface = activeSurface
            if (surface == null || !surface.isValid) {
                try { Thread.sleep(100) } catch (_: InterruptedException) { break }
                continue
            }

            var sock: Socket? = null
            var localCodec: MediaCodec? = null
            try {
                sock = Socket().apply {
                    tcpNoDelay = true
                    receiveBufferSize = 65536
                    soTimeout = 5000
                    connect(InetSocketAddress(targetIp, targetPort), 4000)
                }
                if (sessionCounter.get() != mySession || !running) {
                    try { sock.close() } catch (_: Throwable) {}
                    return
                }
                activeSocket = sock

                val dis = DataInputStream(sock.getInputStream())
                val header = ByteArray(9)
                dis.readFully(header)
                if (header[0] != 'V'.code.toByte() ||
                    header[1] != 'I'.code.toByte() ||
                    header[2] != 'D'.code.toByte() ||
                    header[3] != '1'.code.toByte()
                ) {
                    if (sessionCounter.get() == mySession) {
                        listener.onVideoError("Cabeçalho de vídeo inválido")
                    }
                    break
                }

                val width = ((header[4].toInt() and 0xFF) shl 8) or (header[5].toInt() and 0xFF)
                val height = ((header[6].toInt() and 0xFF) shl 8) or (header[7].toInt() and 0xFF)
                val fps = (header[8].toInt() and 0xFF).coerceIn(15, 120)

                if (sessionCounter.get() != mySession || !running) break
                listener.onVideoSizeChanged(width, height)

                localCodec = createLowLatencyDecoder(width, height, fps, surface)
                if (sessionCounter.get() != mySession || !running) {
                    try { localCodec.stop() } catch (_: Throwable) {}
                    try { localCodec.release() } catch (_: Throwable) {}
                    localCodec = null
                    break
                }
                activeCodec = localCodec

                startOutputDrainThread(localCodec, mySession)

                var payloadBuf = ByteArray(512 * 1024)
                var ptsUs = 0L
                val frameStepUs = 1_000_000L / fps

                while (running && sessionCounter.get() == mySession && !sock.isClosed) {
                    val frameType = dis.readUnsignedByte()
                    val payloadLen = dis.readInt()
                    if (payloadLen <= 0 || payloadLen > 8 * 1024 * 1024) break

                    if (payloadLen > payloadBuf.size) {
                        payloadBuf = ByteArray(payloadLen + 65536)
                    }
                    dis.readFully(payloadBuf, 0, payloadLen)

                    val inIdx = try {
                        localCodec.dequeueInputBuffer(50_000)
                    } catch (_: Throwable) {
                        -1
                    }
                    if (inIdx < 0) continue

                    val inBuf = localCodec.getInputBuffer(inIdx) ?: continue
                    inBuf.clear()
                    inBuf.put(payloadBuf, 0, payloadLen)

                    val flags = when (frameType) {
                        0x01 -> MediaCodec.BUFFER_FLAG_CODEC_CONFIG
                        0x02 -> MediaCodec.BUFFER_FLAG_KEY_FRAME
                        else -> 0
                    }
                    val presentationUs = if (frameType == 0x01) 0L else {
                        val t = ptsUs
                        ptsUs += frameStepUs
                        t
                    }
                    localCodec.queueInputBuffer(inIdx, 0, payloadLen, presentationUs, flags)
                }
            } catch (t: Throwable) {
                if (running && sessionCounter.get() == mySession) {
                    listener.onVideoError("Reconectando vídeo: ${t.message ?: "rede"}")
                }
            } finally {
                try { sock?.close() } catch (_: Throwable) {}
                if (sessionCounter.get() == mySession) {
                    releaseCodec()
                    activeSocket = null
                } else if (localCodec != null) {
                    try { localCodec.stop() } catch (_: Throwable) {}
                    try { localCodec.release() } catch (_: Throwable) {}
                }
            }

            if (running && sessionCounter.get() == mySession) {
                try { Thread.sleep(700) } catch (_: InterruptedException) { break }
            }
        }
    }

    private fun createLowLatencyDecoder(
        width: Int,
        height: Int,
        fps: Int,
        surface: Surface
    ): MediaCodec {
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
            setInteger(MediaFormat.KEY_PRIORITY, 0)
            setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                setInteger(MediaFormat.KEY_MAX_B_FRAMES, 0)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
            }
            setInteger("vendor.qti-ext-dec-low-latency.enable", 1)
            setInteger("vendor.low-latency.enable", 1)
        }
        try {
            codec.configure(format, surface, null, 0)
        } catch (_: Throwable) {
            codec.reset()
            val basic = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height).apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    setInteger(MediaFormat.KEY_LOW_LATENCY, 1)
                }
            }
            codec.configure(basic, surface, null, 0)
        }
        codec.start()
        return codec
    }

    private fun startOutputDrainThread(codec: MediaCodec, mySession: Long) {
        outputThread = Thread({
            val info = MediaCodec.BufferInfo()
            var renderedCount = 0
            var fpsWindowStart = SystemClock.elapsedRealtime()

            while (running && sessionCounter.get() == mySession && activeCodec === codec) {
                try {
                    var outIdx = codec.dequeueOutputBuffer(info, 15_000)
                    if (outIdx >= 0) {
                        // Drain any queued decoded frames and render only the newest one (0 backlog)
                        while (true) {
                            val newerIdx = codec.dequeueOutputBuffer(info, 0)
                            if (newerIdx >= 0) {
                                codec.releaseOutputBuffer(outIdx, false)
                                renderedCount++
                                outIdx = newerIdx
                            } else {
                                break
                            }
                        }
                        codec.releaseOutputBuffer(outIdx, true)
                        renderedCount++
                        val now = SystemClock.elapsedRealtime()
                        if (now - fpsWindowStart >= 1000L) {
                            listener.onVideoStats(renderedCount)
                            renderedCount = 0
                            fpsWindowStart = now
                        }
                    }
                } catch (_: Throwable) {
                    if (!running || activeCodec !== codec) break
                }
            }
        }, "VideoCodecOut").apply {
            isDaemon = true
            start()
        }
    }

    private fun releaseCodec() {
        val c = activeCodec
        activeCodec = null
        if (c != null) {
            try { c.stop() } catch (_: Throwable) {}
            try { c.release() } catch (_: Throwable) {}
        }
    }
}
