package com.dualsense.virtualcontroller.streaming

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.dualsense.virtualcontroller.bluetooth.BluetoothTransport
import com.dualsense.virtualcontroller.bluetooth.BluetoothTransportListener
import com.dualsense.virtualcontroller.bluetooth.ConnectionState
import com.dualsense.virtualcontroller.model.ControllerState
import com.dualsense.virtualcontroller.model.FeedbackPacket
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.NetworkInterface
import java.net.SocketTimeoutException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class DiscoveredPc(
    val name: String,
    val ip: String,
    val controlPort: Int,
    val videoPort: Int,
    val audioPort: Int,
    val hubPort: Int = WifiPcClient.DEFAULT_HUB_PORT
)

class WifiPcClient(
    context: Context,
    private val listener: BluetoothTransportListener
) : BluetoothTransport {

    companion object {
        const val DISCOVERY_PORT = 45820
        const val DEFAULT_CONTROL_PORT = 45821
        const val DEFAULT_VIDEO_PORT = 45822
        const val DEFAULT_AUDIO_PORT = 45823
        const val DEFAULT_HUB_PORT = 45824

        private const val DISCOVER_PROBE = "DUALSENSE_PC_DISCOVER"
        private const val HELLO_PREFIX = "DUALSENSE_PC_HELLO|"

        private const val TYPE_STATE: Byte = 0x01
        private const val TYPE_HELLO_PING: Byte = 0x03
        private const val TYPE_DISCONNECT: Byte = 0x04

        private const val FB_HEADER_0 = 0xBB.toByte()
        private const val FB_HEADER_1 = 0x66.toByte()
        private const val TYPE_FEEDBACK = 0x02

        private const val HANDSHAKE_TIMEOUT_MS = 5000L
        private const val KEEP_ALIVE_TIMEOUT_MS = 6000L
    }

    private val wifiManager =
        context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val discoveryActive = AtomicBoolean(false)
    private var discoverySocket: DatagramSocket? = null
    private var beaconSocket: DatagramSocket? = null
    private var discoveryThread: Thread? = null
    private var beaconThread: Thread? = null

    @Volatile
    private var running = false

    @Volatile
    private var connected = false

    @Volatile
    private var targetIp: String = ""

    @Volatile
    private var targetControlPort: Int = DEFAULT_CONTROL_PORT

    @Volatile
    private var targetLabel: String = ""

    @Volatile
    private var controlSocket: DatagramSocket? = null

    private val sessionCounter = AtomicLong(0)

    private var senderThread: Thread? = null
    private var receiverThread: Thread? = null

    private val stateLock = Object()
    private val latestState = ControllerState()
    private var stateDirty = false
    private var urgentDirty = false
    private var seqCounter = 0

    override fun connect(device: BluetoothDevice) {
        listener.onStateChanged(
            ConnectionState.ERROR,
            "Use Conectar Wi-Fi para este modo."
        )
    }

    fun startDiscovery(
        onPcFound: (DiscoveredPc) -> Unit,
        onFinished: () -> Unit
    ) {
        stopDiscovery()
        discoveryActive.set(true)

        val seenIps = HashSet<String>()
        val lock = acquireMulticastLock("ds_pc_disc")

        discoveryThread = Thread({
            var sock: DatagramSocket? = null
            try {
                sock = DatagramSocket().apply {
                    broadcast = true
                    soTimeout = 450
                }
                discoverySocket = sock
                startPassiveBeaconListener(seenIps, onPcFound)

                val probeBytes = DISCOVER_PROBE.toByteArray(StandardCharsets.UTF_8)
                val buf = ByteArray(256)
                val endAt = SystemClock.elapsedRealtime() + 4500L
                var nextProbeAt = 0L

                while (discoveryActive.get() && SystemClock.elapsedRealtime() < endAt) {
                    val now = SystemClock.elapsedRealtime()
                    if (now >= nextProbeAt) {
                        for (bcast in getBroadcastAddresses()) {
                            try {
                                sock.send(DatagramPacket(probeBytes, probeBytes.size, bcast, DISCOVERY_PORT))
                            } catch (_: Throwable) {
                            }
                        }
                        nextProbeAt = now + 550L
                    }
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        sock.receive(pkt)
                        parseHelloPacket(pkt, seenIps, onPcFound)
                    } catch (_: SocketTimeoutException) {
                    }
                }
            } catch (_: Throwable) {
            } finally {
                discoveryActive.set(false)
                try { sock?.close() } catch (_: Throwable) {}
                try { beaconSocket?.close() } catch (_: Throwable) {}
                discoverySocket = null
                beaconSocket = null
                releaseMulticastLock(lock)
                mainHandler.post { onFinished() }
            }
        }, "WifiPcDiscovery").apply {
            isDaemon = true
            start()
        }
    }

    private fun startPassiveBeaconListener(
        seenIps: HashSet<String>,
        onPcFound: (DiscoveredPc) -> Unit
    ) {
        beaconThread = Thread({
            var bSock: DatagramSocket? = null
            try {
                bSock = DatagramSocket(null).apply {
                    reuseAddress = true
                    broadcast = true
                    soTimeout = 500
                    bind(InetSocketAddress(DISCOVERY_PORT))
                }
                beaconSocket = bSock
                val buf = ByteArray(256)
                while (discoveryActive.get()) {
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        bSock.receive(pkt)
                        parseHelloPacket(pkt, seenIps, onPcFound)
                    } catch (_: SocketTimeoutException) {
                    }
                }
            } catch (_: Throwable) {
            } finally {
                try { bSock?.close() } catch (_: Throwable) {}
            }
        }, "WifiPcBeaconListener").apply {
            isDaemon = true
            start()
        }
    }

    private fun parseHelloPacket(
        pkt: DatagramPacket,
        seenIps: HashSet<String>,
        onPcFound: (DiscoveredPc) -> Unit
    ) {
        val text = String(pkt.data, 0, pkt.length, StandardCharsets.UTF_8).trim()
        if (!text.startsWith(HELLO_PREFIX)) return
        val parts = text.split("|")
        if (parts.size < 5) return
        val name = parts[1].ifBlank { "Windows PC" }
        val ctrlPort = parts[2].toIntOrNull() ?: DEFAULT_CONTROL_PORT
        val vidPort = parts[3].toIntOrNull() ?: DEFAULT_VIDEO_PORT
        val audPort = parts[4].toIntOrNull() ?: DEFAULT_AUDIO_PORT
        val senderIp = pkt.address?.hostAddress
        val payloadIp = parts.getOrNull(5)?.takeIf { it.isNotBlank() && it != "0.0.0.0" }
        val hubPort = parts.getOrNull(6)?.toIntOrNull() ?: DEFAULT_HUB_PORT
        val ip = senderIp ?: payloadIp ?: return

        synchronized(seenIps) {
            if (!seenIps.add(ip)) return
        }
        val pc = DiscoveredPc(
            name = name,
            ip = ip,
            controlPort = ctrlPort,
            videoPort = vidPort,
            audioPort = audPort,
            hubPort = hubPort
        )
        mainHandler.post { onPcFound(pc) }
    }

    fun stopDiscovery() {
        discoveryActive.set(false)
        try { discoverySocket?.close() } catch (_: Throwable) {}
        try { beaconSocket?.close() } catch (_: Throwable) {}
        discoverySocket = null
        beaconSocket = null
    }

    fun isActiveFor(ip: String): Boolean =
        running && connected && targetIp.equals(ip.trim(), ignoreCase = true)

    fun connectWifi(
        ip: String,
        controlPort: Int = DEFAULT_CONTROL_PORT,
        displayName: String? = null
    ) {
        val cleanIp = ip.trim()
        if (cleanIp.isEmpty()) {
            listener.onStateChanged(ConnectionState.ERROR, "Digite o IP do PC (ex: 192.168.1.10).")
            return
        }

        stopInternal(notifyDisconnected = false)
        val mySession = sessionCounter.incrementAndGet()
        targetIp = cleanIp
        targetControlPort = controlPort
        targetLabel = displayName?.takeIf { it.isNotBlank() } ?: cleanIp
        running = true
        connected = false

        listener.onStateChanged(ConnectionState.CONNECTING, "Conectando Wi-Fi em $targetLabel...")

        senderThread = Thread({ runControlSession(mySession, cleanIp, controlPort) }, "WifiPcSender").apply {
            isDaemon = true
            start()
        }
    }

    private fun runControlSession(mySession: Long, ip: String, port: Int) {
        var sock: DatagramSocket? = null
        try {
            val pcAddr = InetAddress.getByName(ip)
            sock = DatagramSocket().apply {
                soTimeout = 400
                try { trafficClass = 0xB8 } catch (_: Throwable) {}
            }
            if (sessionCounter.get() != mySession || !running) {
                try { sock.close() } catch (_: Throwable) {}
                return
            }
            controlSocket = sock

            val startedAt = SystemClock.elapsedRealtime()
            var lastPongAt = 0L

            receiverThread = Thread({
                val buf = ByteArray(64)
                while (running && sessionCounter.get() == mySession && !sock.isClosed) {
                    try {
                        val pkt = DatagramPacket(buf, buf.size)
                        sock.receive(pkt)
                        if (sessionCounter.get() != mySession) break
                        if (pkt.length >= 9 &&
                            pkt.data[0] == FB_HEADER_0 &&
                            pkt.data[1] == FB_HEADER_1
                        ) {
                            var xor = 0
                            for (i in 2..7) xor = xor xor (pkt.data[i].toInt() and 0xFF)
                            if ((xor and 0xFF) != (pkt.data[8].toInt() and 0xFF)) continue

                            lastPongAt = SystemClock.elapsedRealtime()
                            val msgType = pkt.data[2].toInt() and 0xFF
                            if (!connected && sessionCounter.get() == mySession) {
                                connected = true
                                listener.onStateChanged(
                                    ConnectionState.CONNECTED,
                                    "Wi-Fi Conectado: $targetLabel"
                                )
                            }
                            if (msgType == TYPE_FEEDBACK && sessionCounter.get() == mySession) {
                                val fb = FeedbackPacket(
                                    largeMotor = pkt.data[3].toInt() and 0xFF,
                                    smallMotor = pkt.data[4].toInt() and 0xFF,
                                    ledR = pkt.data[5].toInt() and 0xFF,
                                    ledG = pkt.data[6].toInt() and 0xFF,
                                    ledB = pkt.data[7].toInt() and 0xFF
                                )
                                listener.onFeedbackReceived(fb)
                            }
                        }
                    } catch (_: SocketTimeoutException) {
                    } catch (_: Throwable) {
                        if (!running || sessionCounter.get() != mySession) break
                    }
                }
            }, "WifiPcReceiver").apply {
                isDaemon = true
                start()
            }

            val snapshot = ControllerState()
            var lastSendMs = 0L

            while (running && sessionCounter.get() == mySession && !sock.isClosed) {
                val now = SystemClock.elapsedRealtime()
                if (!connected) {
                    if (now - startedAt > HANDSHAKE_TIMEOUT_MS) {
                        if (sessionCounter.get() == mySession) {
                            listener.onStateChanged(
                                ConnectionState.ERROR,
                                "PC ($ip) não respondeu. Abra o DualSensePCBridge.exe e libere no Firewall."
                            )
                        }
                        break
                    }
                    sendPacket(sock, pcAddr, port, TYPE_HELLO_PING, snapshot)
                    Thread.sleep(150)
                    continue
                }

                if (lastPongAt > 0L && (now - lastPongAt) > KEEP_ALIVE_TIMEOUT_MS) {
                    if (sessionCounter.get() == mySession) {
                        listener.onStateChanged(
                            ConnectionState.ERROR,
                            "Conexão Wi-Fi com $targetLabel perdida."
                        )
                        connected = false
                    }
                    break
                }

                var shouldSend: Boolean
                var wasUrgent = false
                synchronized(stateLock) {
                    val elapsed = now - lastSendMs
                    if (!stateDirty && elapsed < 50L) {
                        try {
                            stateLock.wait(50L - elapsed)
                        } catch (_: InterruptedException) {
                        }
                    } else if (stateDirty && !urgentDirty && elapsed < 4L) {
                        try {
                            stateLock.wait(4L - elapsed)
                        } catch (_: InterruptedException) {
                        }
                    }
                    shouldSend = stateDirty || (SystemClock.elapsedRealtime() - lastSendMs) >= 50L
                    if (shouldSend) {
                        snapshot.copyFrom(latestState)
                        wasUrgent = urgentDirty
                        stateDirty = false
                        urgentDirty = false
                    }
                }

                if (shouldSend && running && sessionCounter.get() == mySession && !sock.isClosed) {
                    sendPacket(sock, pcAddr, port, TYPE_STATE, snapshot)
                    lastSendMs = SystemClock.elapsedRealtime()
                    if (!wasUrgent) {
                        // Analog-only updates are already paced by stateLock.wait(4 - elapsed) above
                    }
                }
            }

            if (!sock.isClosed && sessionCounter.get() == mySession) {
                repeat(2) {
                    sendPacket(sock, pcAddr, port, TYPE_DISCONNECT, ControllerState())
                }
            }
        } catch (t: Throwable) {
            if (running && sessionCounter.get() == mySession) {
                listener.onStateChanged(
                    ConnectionState.ERROR,
                    "Erro Wi-Fi: ${t.message ?: "verifique o IP"}"
                )
            }
        } finally {
            try { sock?.close() } catch (_: Throwable) {}
            if (sessionCounter.get() == mySession) {
                running = false
                connected = false
                controlSocket = null
            }
        }
    }

    private fun sendPacket(
        sock: DatagramSocket,
        addr: InetAddress,
        port: Int,
        packetType: Byte,
        state: ControllerState
    ) {
        seqCounter = (seqCounter + 1) and 0xFF
        val bytes = state.toBridgePacketWithType(seqCounter.toByte(), packetType)
        try {
            sock.send(DatagramPacket(bytes, bytes.size, addr, port))
        } catch (_: Throwable) {
        }
    }

    override fun sendState(state: ControllerState) {
        if (!running) return
        synchronized(stateLock) {
            val digitalChanged = latestState.cross != state.cross ||
                latestState.circle != state.circle ||
                latestState.square != state.square ||
                latestState.triangle != state.triangle ||
                latestState.l1 != state.l1 ||
                latestState.r1 != state.r1 ||
                latestState.create != state.create ||
                latestState.options != state.options ||
                latestState.l3 != state.l3 ||
                latestState.r3 != state.r3 ||
                latestState.ps != state.ps ||
                latestState.touchpad != state.touchpad ||
                latestState.dpad != state.dpad
            latestState.copyFrom(state)
            stateDirty = true
            if (digitalChanged) urgentDirty = true
            stateLock.notifyAll()
        }
    }

    override fun disconnect() {
        stopInternal(notifyDisconnected = true)
    }

    private fun stopInternal(notifyDisconnected: Boolean) {
        sessionCounter.incrementAndGet()
        running = false
        connected = false
        synchronized(stateLock) {
            stateLock.notifyAll()
        }
        try { controlSocket?.close() } catch (_: Throwable) {}
        controlSocket = null
        if (notifyDisconnected) {
            listener.onStateChanged(ConnectionState.DISCONNECTED, "Desconectado")
        }
    }

    override fun isConnected(): Boolean = connected

    private fun getBroadcastAddresses(): List<InetAddress> {
        val list = LinkedHashSet<InetAddress>()
        try {
            val ifaces = NetworkInterface.getNetworkInterfaces()
            if (ifaces != null) {
                for (iface in ifaces) {
                    if (!iface.isUp || iface.isLoopback || iface.isVirtual) continue
                    for (ifAddr in iface.interfaceAddresses) {
                        val addr = ifAddr.address
                        val bcast = ifAddr.broadcast
                        if (addr is Inet4Address && bcast is Inet4Address) {
                            list.add(bcast)
                        }
                    }
                }
            }
        } catch (_: Throwable) {
        }
        try {
            list.add(InetAddress.getByName("255.255.255.255"))
        } catch (_: Throwable) {
        }
        return list.toList()
    }

    private fun acquireMulticastLock(tag: String): WifiManager.MulticastLock? {
        return try {
            wifiManager?.createMulticastLock(tag)?.apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Throwable) {
            null
        }
    }

    private fun releaseMulticastLock(lock: WifiManager.MulticastLock?) {
        try {
            if (lock?.isHeld == true) lock.release()
        } catch (_: Throwable) {
        }
    }
}
