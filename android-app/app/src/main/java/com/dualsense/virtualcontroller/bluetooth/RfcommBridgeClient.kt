package com.dualsense.virtualcontroller.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothSocket
import com.dualsense.virtualcontroller.model.ControllerState
import com.dualsense.virtualcontroller.model.FeedbackPacket
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Mode 1: High-speed Bluetooth Classic RFCOMM client connecting to DualSensePCBridge.exe
 * on Windows so Steam recognizes the phone as a real PlayStation DualShock 4 / Xbox controller
 * with real game rumble and live RGB lightbar feedback.
 */
class RfcommBridgeClient(
    private val adapter: BluetoothAdapter?,
    private val listener: BluetoothTransportListener
) : BluetoothTransport {

    companion object {
        val SERVICE_UUID: UUID = UUID.fromString("d5e0a1b2-5c4d-4e3f-9a8b-7c6d5e4f3a2b")
        private const val SEND_INTERVAL_MS = 8L       // ~120 Hz active polling
        private const val KEEPALIVE_INTERVAL_MS = 50L // 20 Hz idle heartbeat
    }

    private val running = AtomicBoolean(false)
    private val dirty = AtomicBoolean(false)
    private val stateLock = Any()
    private val latestState = ControllerState()

    private var socket: BluetoothSocket? = null
    private var connectThread: Thread? = null
    private var writerThread: Thread? = null
    private var readerThread: Thread? = null
    private var seqCounter = 0

    override fun isConnected(): Boolean = running.get() && socket?.isConnected == true

    @SuppressLint("MissingPermission")
    override fun connect(device: BluetoothDevice) {
        disconnect()
        running.set(true)
        listener.onStateChanged(ConnectionState.CONNECTING, "Conectando a ${device.name ?: device.address}...")

        connectThread = Thread({
            try {
                try {
                    adapter?.cancelDiscovery()
                } catch (_: Throwable) {
                }

                var btSocket: BluetoothSocket? = null
                try {
                    btSocket = device.createRfcommSocketToServiceRecord(SERVICE_UUID)
                    btSocket.connect()
                } catch (primaryEx: IOException) {
                    try {
                        btSocket?.close()
                    } catch (_: Throwable) {
                    }
                    // Fallback to insecure RFCOMM socket for some Windows Bluetooth stacks
                    btSocket = device.createInsecureRfcommSocketToServiceRecord(SERVICE_UUID)
                    btSocket.connect()
                }

                if (!running.get()) {
                    btSocket?.close()
                    return@Thread
                }

                socket = btSocket
                val outStream = btSocket!!.outputStream
                val inStream = btSocket.inputStream

                listener.onStateChanged(
                    ConnectionState.CONNECTED,
                    "Steam Bridge • ${device.name ?: device.address}"
                )

                startWriterLoop(outStream)
                startReaderLoop(inStream)
            } catch (ex: Throwable) {
                if (running.get()) {
                    listener.onStateChanged(
                        ConnectionState.ERROR,
                        "Falha ao conectar. Abra o DualSensePCBridge.exe no PC e tente novamente."
                    )
                    listener.onLog("RFCOMM error: ${ex.message}")
                    disconnectInternal(notifyDisconnected = false)
                }
            }
        }, "DualSense-RFCOMM-Connect").apply {
            isDaemon = true
            start()
        }
    }

    override fun sendState(state: ControllerState) {
        synchronized(stateLock) {
            latestState.copyFrom(state)
        }
        dirty.set(true)
    }

    private fun startWriterLoop(outStream: OutputStream) {
        writerThread = Thread({
            val snapshot = ControllerState()
            var lastSentMs = 0L

            while (running.get()) {
                val now = System.currentTimeMillis()
                val shouldSend = dirty.getAndSet(false) || (now - lastSentMs) >= KEEPALIVE_INTERVAL_MS

                if (shouldSend) {
                    synchronized(stateLock) {
                        snapshot.copyFrom(latestState)
                    }
                    seqCounter = (seqCounter + 1) and 0xFF
                    val packet = snapshot.toBridgePacket(seqCounter.toByte())
                    try {
                        outStream.write(packet)
                        outStream.flush()
                        lastSentMs = now
                    } catch (ex: IOException) {
                        if (running.get()) {
                            listener.onStateChanged(ConnectionState.DISCONNECTED, "Conexão Bluetooth encerrada")
                            disconnectInternal(notifyDisconnected = false)
                        }
                        break
                    }
                }

                try {
                    Thread.sleep(SEND_INTERVAL_MS)
                } catch (_: InterruptedException) {
                    break
                }
            }
        }, "DualSense-RFCOMM-Writer").apply {
            isDaemon = true
            start()
        }
    }

    private fun startReaderLoop(inStream: InputStream) {
        readerThread = Thread({
            val frame = ByteArray(FeedbackPacket.PACKET_SIZE)
            var framePos = 0

            while (running.get()) {
                try {
                    val b = inStream.read()
                    if (b < 0) {
                        if (running.get()) {
                            listener.onStateChanged(ConnectionState.DISCONNECTED, "PC Bridge desconectado")
                            disconnectInternal(notifyDisconnected = false)
                        }
                        break
                    }

                    val byteVal = (b and 0xFF).toByte()
                    when (framePos) {
                        0 -> if (b == 0xBB) frame[framePos++] = byteVal
                        1 -> {
                            if (b == 0x66) {
                                frame[framePos++] = byteVal
                            } else {
                                framePos = if (b == 0xBB) 1 else 0
                                if (framePos == 1) frame[0] = byteVal
                            }
                        }
                        2 -> {
                            if (b == 0x02) {
                                frame[framePos++] = byteVal
                            } else {
                                framePos = if (b == 0xBB) 1 else 0
                                if (framePos == 1) frame[0] = byteVal
                            }
                        }
                        else -> {
                            frame[framePos++] = byteVal
                            if (framePos == FeedbackPacket.PACKET_SIZE) {
                                val feedback = FeedbackPacket.parseFromBuffer(frame)
                                if (feedback != null) {
                                    listener.onFeedbackReceived(feedback)
                                }
                                framePos = 0
                            }
                        }
                    }
                } catch (ex: IOException) {
                    if (running.get()) {
                        listener.onStateChanged(ConnectionState.DISCONNECTED, "Conexão Bluetooth perdida")
                        disconnectInternal(notifyDisconnected = false)
                    }
                    break
                }
            }
        }, "DualSense-RFCOMM-Reader").apply {
            isDaemon = true
            start()
        }
    }

    override fun disconnect() {
        disconnectInternal(notifyDisconnected = true)
    }

    private fun disconnectInternal(notifyDisconnected: Boolean) {
        val wasRunning = running.getAndSet(false)
        synchronized(stateLock) {
            latestState.reset()
        }
        try {
            socket?.close()
        } catch (_: Throwable) {
        }
        socket = null
        connectThread?.interrupt()
        writerThread?.interrupt()
        readerThread?.interrupt()
        connectThread = null
        writerThread = null
        readerThread = null

        if (notifyDisconnected && wasRunning) {
            listener.onStateChanged(ConnectionState.DISCONNECTED, "Desconectado")
        }
    }
}
