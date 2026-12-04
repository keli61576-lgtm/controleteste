package com.dualsense.virtualcontroller.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothHidDevice
import android.bluetooth.BluetoothHidDeviceAppSdpSettings
import android.bluetooth.BluetoothProfile
import android.content.Context
import com.dualsense.virtualcontroller.model.ControllerState
import com.dualsense.virtualcontroller.model.FeedbackPacket
import java.util.concurrent.Executors

/**
 * Mode 2: Standard Bluetooth HID Gamepad profile (Android 9+ API 28+).
 * Connects directly to Windows / Steam without needing any companion program on the PC.
 * Supports 16 buttons, 8-way D-Pad Hat Switch, 2 analog sticks, 2 analog triggers,
 * and standard HID PID rumble output reports (Report ID 2).
 */
class HidGamepadManager(
    context: Context,
    private val adapter: BluetoothAdapter?,
    private val listener: BluetoothTransportListener
) : BluetoothTransport {

    companion object {
        private const val REPORT_ID_INPUT = 1
        private const val REPORT_ID_RUMBLE = 2
        private const val SEND_INTERVAL_MS = 8L

        /**
         * Standard USB/Bluetooth HID Gamepad Descriptor:
         * - Report ID 1 (Input, 9 bytes): 16 buttons + 4-bit Hat + 4-bit pad + 6x 8-bit axes (LX, LY, RX, RY, L2, R2)
         * - Report ID 2 (Output, 2 bytes): PID Usage Page Force Feedback (Large/Small rumble 0..255)
         */
        val GAMEPAD_HID_DESCRIPTOR = byteArrayOf(
            0x05.toByte(), 0x01.toByte(), // Usage Page (Generic Desktop)
            0x09.toByte(), 0x05.toByte(), // Usage (Game Pad)
            0xA1.toByte(), 0x01.toByte(), // Collection (Application)

            // Report ID 1: Input Report
            0x85.toByte(), 0x01.toByte(), //   Report ID (1)

            // 16 Buttons (2 bytes)
            0x05.toByte(), 0x09.toByte(), //   Usage Page (Button)
            0x19.toByte(), 0x01.toByte(), //   Usage Minimum (Button 1)
            0x29.toByte(), 0x10.toByte(), //   Usage Maximum (Button 16)
            0x15.toByte(), 0x00.toByte(), //   Logical Minimum (0)
            0x25.toByte(), 0x01.toByte(), //   Logical Maximum (1)
            0x75.toByte(), 0x01.toByte(), //   Report Size (1)
            0x95.toByte(), 0x10.toByte(), //   Report Count (16)
            0x81.toByte(), 0x02.toByte(), //   Input (Data, Var, Abs)

            // D-Pad Hat Switch (4 bits) + 4 bits padding (1 byte)
            0x05.toByte(), 0x01.toByte(), //   Usage Page (Generic Desktop)
            0x09.toByte(), 0x39.toByte(), //   Usage (Hat Switch)
            0x15.toByte(), 0x00.toByte(), //   Logical Minimum (0)
            0x25.toByte(), 0x07.toByte(), //   Logical Maximum (7)
            0x35.toByte(), 0x00.toByte(), //   Physical Minimum (0)
            0x46.toByte(), 0x3B.toByte(), 0x01.toByte(), // Physical Maximum (315)
            0x65.toByte(), 0x14.toByte(), //   Unit (Degrees)
            0x75.toByte(), 0x04.toByte(), //   Report Size (4)
            0x95.toByte(), 0x01.toByte(), //   Report Count (1)
            0x81.toByte(), 0x42.toByte(), //   Input (Data, Var, Abs, Null State)
            0x65.toByte(), 0x00.toByte(), //   Unit (None)
            0x75.toByte(), 0x04.toByte(), //   Report Size (4)
            0x95.toByte(), 0x01.toByte(), //   Report Count (1)
            0x81.toByte(), 0x03.toByte(), //   Input (Const, Var, Abs)

            // 6 Analog Axes: X, Y, Z (RX), Rz (RY), Rx (L2), Ry (R2) (6 bytes)
            0x05.toByte(), 0x01.toByte(), //   Usage Page (Generic Desktop)
            0x09.toByte(), 0x30.toByte(), //   Usage (X)
            0x09.toByte(), 0x31.toByte(), //   Usage (Y)
            0x09.toByte(), 0x32.toByte(), //   Usage (Z)
            0x09.toByte(), 0x35.toByte(), //   Usage (Rz)
            0x09.toByte(), 0x33.toByte(), //   Usage (Rx)
            0x09.toByte(), 0x34.toByte(), //   Usage (Ry)
            0x15.toByte(), 0x00.toByte(), //   Logical Minimum (0)
            0x26.toByte(), 0xFF.toByte(), 0x00.toByte(), // Logical Maximum (255)
            0x75.toByte(), 0x08.toByte(), //   Report Size (8)
            0x95.toByte(), 0x06.toByte(), //   Report Count (6)
            0x81.toByte(), 0x02.toByte(), //   Input (Data, Var, Abs)

            // Report ID 2: Output Report for Force Feedback / Rumble
            0x05.toByte(), 0x0F.toByte(), //   Usage Page (PID)
            0x09.toByte(), 0x97.toByte(), //   Usage (DC Enable Actuators)
            0xA1.toByte(), 0x02.toByte(), //   Collection (Logical)
            0x85.toByte(), 0x02.toByte(), //     Report ID (2)
            0x09.toByte(), 0x99.toByte(), //     Usage (Actuator Power)
            0x15.toByte(), 0x00.toByte(), //     Logical Minimum (0)
            0x26.toByte(), 0xFF.toByte(), 0x00.toByte(), // Logical Maximum (255)
            0x75.toByte(), 0x08.toByte(), //     Report Size (8)
            0x95.toByte(), 0x02.toByte(), //     Report Count (2: Weak, Strong)
            0x91.toByte(), 0x02.toByte(), //     Output (Data, Var, Abs)
            0xC0.toByte(),                //   End Collection

            0xC0.toByte()                 // End Collection
        )
    }

    private val appContext = context.applicationContext
    private val executor = Executors.newSingleThreadExecutor()

    private var hidDevice: BluetoothHidDevice? = null
    private var hostDevice: BluetoothDevice? = null
    private var pendingDevice: BluetoothDevice? = null
    private var appRegistered = false
    private var connected = false
    private var lastReportSentMs = 0L
    private var latestReport = ControllerState().toHidReport()

    private val profileListener = object : BluetoothProfile.ServiceListener {
        @SuppressLint("MissingPermission")
        override fun onServiceConnected(profile: Int, proxy: BluetoothProfile?) {
            if (profile != BluetoothProfile.HID_DEVICE) return
            val hid = proxy as? BluetoothHidDevice ?: return
            hidDevice = hid

            val sdp = BluetoothHidDeviceAppSdpSettings(
                "DualSense Virtual",
                "PS5 Style Bluetooth Gamepad",
                "DualSenseVirtual",
                BluetoothHidDevice.SUBCLASS2_GAMEPAD,
                GAMEPAD_HID_DESCRIPTOR
            )

            try {
                hid.registerApp(sdp, null, null, executor, hidCallback)
            } catch (ex: Throwable) {
                listener.onStateChanged(ConnectionState.ERROR, "Erro ao registrar perfil HID: ${ex.message}")
            }
        }

        override fun onServiceDisconnected(profile: Int) {
            if (profile == BluetoothProfile.HID_DEVICE) {
                hidDevice = null
                appRegistered = false
                connected = false
                hostDevice = null
            }
        }
    }

    private val hidCallback = object : BluetoothHidDevice.Callback() {
        @SuppressLint("MissingPermission")
        override fun onAppStatusChanged(pluggedDevice: BluetoothDevice?, registered: Boolean) {
            appRegistered = registered
            if (registered) {
                listener.onStateChanged(ConnectionState.HID_READY, "HID Pronto")
                val target = pendingDevice ?: pluggedDevice
                if (target != null && !connected) {
                    pendingDevice = null
                    connect(target)
                }
            } else {
                connected = false
                hostDevice = null
            }
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChanged(device: BluetoothDevice?, state: Int) {
            when (state) {
                BluetoothProfile.STATE_CONNECTED -> {
                    connected = true
                    hostDevice = device
                    listener.onStateChanged(
                        ConnectionState.CONNECTED,
                        "HID Direto • ${device?.name ?: device?.address ?: "PC"}"
                    )
                    hidDevice?.let { hid ->
                        device?.let { dev ->
                            hid.sendReport(dev, REPORT_ID_INPUT, latestReport)
                        }
                    }
                }
                BluetoothProfile.STATE_CONNECTING -> {
                    listener.onStateChanged(ConnectionState.CONNECTING, "Conectando via HID...")
                }
                BluetoothProfile.STATE_DISCONNECTED -> {
                    val wasConnected = connected
                    connected = false
                    hostDevice = null
                    if (wasConnected) {
                        listener.onStateChanged(ConnectionState.DISCONNECTED, "HID desconectado")
                    }
                }
            }
        }

        @SuppressLint("MissingPermission")
        override fun onGetReport(device: BluetoothDevice?, type: Byte, id: Byte, bufferSize: Int) {
            val hid = hidDevice ?: return
            val dev = device ?: return
            if (type == BluetoothHidDevice.REPORT_TYPE_INPUT && id.toInt() == REPORT_ID_INPUT) {
                hid.replyReport(dev, type, id, latestReport)
            } else {
                hid.reportError(dev, BluetoothHidDevice.ERROR_RSP_INVALID_RPT_ID)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onSetReport(device: BluetoothDevice?, type: Byte, id: Byte, data: ByteArray?) {
            if (id.toInt() == REPORT_ID_RUMBLE && data != null && data.size >= 2) {
                val weak = data[0].toInt() and 0xFF
                val strong = data[1].toInt() and 0xFF
                listener.onFeedbackReceived(FeedbackPacket(strong, weak, 0, 120, 255))
            }
        }

        override fun onInterruptData(device: BluetoothDevice?, reportId: Byte, data: ByteArray?) {
            if (reportId.toInt() == REPORT_ID_RUMBLE && data != null && data.size >= 2) {
                val weak = data[0].toInt() and 0xFF
                val strong = data[1].toInt() and 0xFF
                listener.onFeedbackReceived(FeedbackPacket(strong, weak, 0, 120, 255))
            }
        }
    }

    fun initializeProxy() {
        if (hidDevice != null) return
        try {
            adapter?.getProfileProxy(appContext, profileListener, BluetoothProfile.HID_DEVICE)
        } catch (ex: Throwable) {
            listener.onLog("HID proxy init failed: ${ex.message}")
        }
    }

    override fun isConnected(): Boolean = connected && hostDevice != null

    @SuppressLint("MissingPermission")
    override fun connect(device: BluetoothDevice) {
        if (!appRegistered || hidDevice == null) {
            pendingDevice = device
            listener.onStateChanged(ConnectionState.CONNECTING, "Inicializando Bluetooth HID...")
            initializeProxy()
            return
        }
        hostDevice = device
        listener.onStateChanged(ConnectionState.CONNECTING, "Conectando HID a ${device.name ?: device.address}...")
        try {
            val initiated = hidDevice?.connect(device) ?: false
            if (!initiated) {
                listener.onStateChanged(
                    ConnectionState.ERROR,
                    "Não foi possível conectar via HID. Tente o Modo Steam PlayStation."
                )
            }
        } catch (ex: Throwable) {
            listener.onStateChanged(ConnectionState.ERROR, "Erro HID: ${ex.message}")
        }
    }

    @SuppressLint("MissingPermission")
    override fun disconnect() {
        pendingDevice = null
        val target = hostDevice
        connected = false
        hostDevice = null
        latestReport = ControllerState().toHidReport()
        if (target != null) {
            try {
                hidDevice?.sendReport(target, REPORT_ID_INPUT, latestReport)
                hidDevice?.disconnect(target)
            } catch (_: Throwable) {
            }
        }
        listener.onStateChanged(ConnectionState.DISCONNECTED, "Desconectado")
    }

    @SuppressLint("MissingPermission")
    override fun sendState(state: ControllerState) {
        val report = state.toHidReport()
        latestReport = report
        val hid = hidDevice ?: return
        val host = hostDevice ?: return
        if (!connected) return

        val now = System.currentTimeMillis()
        if ((now - lastReportSentMs) < SEND_INTERVAL_MS) return
        lastReportSentMs = now

        try {
            hid.sendReport(host, REPORT_ID_INPUT, report)
        } catch (_: Throwable) {
        }
    }

    @SuppressLint("MissingPermission")
    fun release() {
        disconnect()
        try {
            if (appRegistered) {
                hidDevice?.unregisterApp()
            }
            hidDevice?.let {
                adapter?.closeProfileProxy(BluetoothProfile.HID_DEVICE, it)
            }
        } catch (_: Throwable) {
        }
        hidDevice = null
        appRegistered = false
        executor.shutdownNow()
    }
}
