package com.dualsense.virtualcontroller.bluetooth

import android.bluetooth.BluetoothDevice
import com.dualsense.virtualcontroller.model.ControllerState
import com.dualsense.virtualcontroller.model.FeedbackPacket

enum class ConnectionMode {
    WIFI_STREAM_PC,
    PC_BRIDGE_STEAM,
    DIRECT_HID
}

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    HID_READY,
    ERROR
}

interface BluetoothTransportListener {
    fun onStateChanged(state: ConnectionState, message: String)
    fun onFeedbackReceived(feedback: FeedbackPacket)
    fun onLog(message: String)
}

interface BluetoothTransport {
    fun connect(device: BluetoothDevice)
    fun disconnect()
    fun sendState(state: ControllerState)
    fun isConnected(): Boolean
}
