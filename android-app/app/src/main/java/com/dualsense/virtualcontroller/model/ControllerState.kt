package com.dualsense.virtualcontroller.model

import kotlin.math.roundToInt

/**
 * Snapshot of all DualSense virtual controller inputs and helpers to serialize
 * both the 14-byte Windows PC Bridge RFCOMM packet and the 9-byte Bluetooth HID report.
 */
data class ControllerState(
    var cross: Boolean = false,
    var circle: Boolean = false,
    var square: Boolean = false,
    var triangle: Boolean = false,
    var l1: Boolean = false,
    var r1: Boolean = false,
    var create: Boolean = false,
    var options: Boolean = false,
    var l3: Boolean = false,
    var r3: Boolean = false,
    var ps: Boolean = false,
    var touchpad: Boolean = false,
    var micMute: Boolean = false,
    var dpad: Int = DPAD_NEUTRAL, // 0=N,1=NE,2=E,3=SE,4=S,5=SW,6=W,7=NW,8=Neutral
    var lx: Float = 0f,           // -1f..1f
    var ly: Float = 0f,           // -1f (Up)..1f (Down)
    var rx: Float = 0f,           // -1f..1f
    var ry: Float = 0f,           // -1f (Up)..1f (Down)
    var l2: Float = 0f,           // 0f..1f
    var r2: Float = 0f            // 0f..1f
) {
    fun reset() {
        cross = false
        circle = false
        square = false
        triangle = false
        l1 = false
        r1 = false
        create = false
        options = false
        l3 = false
        r3 = false
        ps = false
        touchpad = false
        dpad = DPAD_NEUTRAL
        lx = 0f
        ly = 0f
        rx = 0f
        ry = 0f
        l2 = 0f
        r2 = 0f
    }

    fun copyFrom(other: ControllerState) {
        cross = other.cross
        circle = other.circle
        square = other.square
        triangle = other.triangle
        l1 = other.l1
        r1 = other.r1
        create = other.create
        options = other.options
        l3 = other.l3
        r3 = other.r3
        ps = other.ps
        touchpad = other.touchpad
        micMute = other.micMute
        dpad = other.dpad
        lx = other.lx
        ly = other.ly
        rx = other.rx
        ry = other.ry
        l2 = other.l2
        r2 = other.r2
    }

    /**
     * Exact 14-byte Phone -> PC Bridge packet:
     * [0]=0xAA, [1]=0x55, [2]=0x01, [3]=buttonsLow, [4]=buttonsHigh, [5]=dpad,
     * [6]=lx, [7]=ly, [8]=rx, [9]=ry, [10]=l2, [11]=r2, [12]=seq, [13]=XOR(2..12)
     */
    fun toBridgePacket(seq: Byte): ByteArray = toBridgePacketWithType(seq, 0x01.toByte())

    fun toBridgePacketWithType(seq: Byte, packetType: Byte): ByteArray {
        val packet = ByteArray(BRIDGE_PACKET_SIZE)
        packet[0] = 0xAA.toByte()
        packet[1] = 0x55.toByte()
        packet[2] = packetType

        var btnLow = 0
        if (cross) btnLow = btnLow or (1 shl 0)
        if (circle) btnLow = btnLow or (1 shl 1)
        if (square) btnLow = btnLow or (1 shl 2)
        if (triangle) btnLow = btnLow or (1 shl 3)
        if (l1) btnLow = btnLow or (1 shl 4)
        if (r1) btnLow = btnLow or (1 shl 5)
        if (create) btnLow = btnLow or (1 shl 6)
        if (options) btnLow = btnLow or (1 shl 7)

        val l2Digital = l2 > 0.25f
        val r2Digital = r2 > 0.25f

        var btnHigh = 0
        if (l3) btnHigh = btnHigh or (1 shl 0)
        if (r3) btnHigh = btnHigh or (1 shl 1)
        if (ps) btnHigh = btnHigh or (1 shl 2)
        if (touchpad) btnHigh = btnHigh or (1 shl 3)
        if (l2Digital) btnHigh = btnHigh or (1 shl 4)
        if (r2Digital) btnHigh = btnHigh or (1 shl 5)
        if (micMute) btnHigh = btnHigh or (1 shl 6)

        packet[3] = btnLow.toByte()
        packet[4] = btnHigh.toByte()
        packet[5] = dpad.coerceIn(0, DPAD_NEUTRAL).toByte()
        packet[6] = axisToByte(lx)
        packet[7] = axisToByte(ly)
        packet[8] = axisToByte(rx)
        packet[9] = axisToByte(ry)
        packet[10] = triggerToByte(l2)
        packet[11] = triggerToByte(r2)
        packet[12] = seq

        var xor = 0
        for (i in 2..12) {
            xor = xor xor (packet[i].toInt() and 0xFF)
        }
        packet[13] = xor.toByte()
        return packet
    }

    /**
     * 9-byte Bluetooth HID Gamepad Input Report (Report ID 1 payload):
     * [0..1] 16 buttons, [2] 4-bit Hat Switch (0..7, 0x0F neutral),
     * [3]=LX, [4]=LY, [5]=RX, [6]=RY, [7]=L2, [8]=R2.
     */
    fun toHidReport(): ByteArray {
        val report = ByteArray(9)
        var buttons = 0
        if (cross) buttons = buttons or (1 shl 0)      // Button 1 (Cross / A)
        if (circle) buttons = buttons or (1 shl 1)     // Button 2 (Circle / B)
        if (square) buttons = buttons or (1 shl 2)     // Button 3 (Square / X)
        if (triangle) buttons = buttons or (1 shl 3)   // Button 4 (Triangle / Y)
        if (l1) buttons = buttons or (1 shl 4)         // Button 5 (L1)
        if (r1) buttons = buttons or (1 shl 5)         // Button 6 (R1)
        if (l2 > 0.25f) buttons = buttons or (1 shl 6) // Button 7 (L2 digital fallback)
        if (r2 > 0.25f) buttons = buttons or (1 shl 7) // Button 8 (R2 digital fallback)
        if (create) buttons = buttons or (1 shl 8)     // Button 9 (Create / Share)
        if (options) buttons = buttons or (1 shl 9)    // Button 10 (Options / Start)
        if (l3) buttons = buttons or (1 shl 10)        // Button 11 (L3)
        if (r3) buttons = buttons or (1 shl 11)        // Button 12 (R3)
        if (ps) buttons = buttons or (1 shl 12)        // Button 13 (PS / Guide)
        if (touchpad) buttons = buttons or (1 shl 13)  // Button 14 (Touchpad)
        if (micMute) buttons = buttons or (1 shl 14)   // Button 15 (Mic Mute)

        report[0] = (buttons and 0xFF).toByte()
        report[1] = ((buttons ushr 8) and 0xFF).toByte()
        report[2] = if (dpad in 0..7) (dpad and 0x0F).toByte() else 0x0F.toByte()
        report[3] = axisToByte(lx)
        report[4] = axisToByte(ly)
        report[5] = axisToByte(rx)
        report[6] = axisToByte(ry)
        report[7] = triggerToByte(l2)
        report[8] = triggerToByte(r2)
        return report
    }

    companion object {
        const val DPAD_NEUTRAL = 8
        const val BRIDGE_PACKET_SIZE = 14

        fun axisToByte(value: Float): Byte {
            val clamped = value.coerceIn(-1f, 1f)
            // Center at 128 so zero rest maps cleanly to 128 on ViGEm DualShock 4
            val scaled = ((clamped + 1f) * 127.5f).roundToInt().coerceIn(0, 255)
            return if (clamped == 0f) 128.toByte() else scaled.toByte()
        }

        fun triggerToByte(value: Float): Byte {
            return (value.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255).toByte()
        }
    }
}

data class FeedbackPacket(
    val largeMotor: Int,
    val smallMotor: Int,
    val ledR: Int,
    val ledG: Int,
    val ledB: Int
) {
    companion object {
        const val PACKET_SIZE = 9

        fun parseFromBuffer(buf: ByteArray): FeedbackPacket? {
            if (buf.size < PACKET_SIZE) return null
            if ((buf[0].toInt() and 0xFF) != 0xBB) return null
            if ((buf[1].toInt() and 0xFF) != 0x66) return null
            if ((buf[2].toInt() and 0xFF) != 0x02) return null

            var xor = 0
            for (i in 2..7) {
                xor = xor xor (buf[i].toInt() and 0xFF)
            }
            if ((buf[8].toInt() and 0xFF) != xor) return null

            return FeedbackPacket(
                largeMotor = buf[3].toInt() and 0xFF,
                smallMotor = buf[4].toInt() and 0xFF,
                ledR = buf[5].toInt() and 0xFF,
                ledG = buf[6].toInt() and 0xFF,
                ledB = buf[7].toInt() and 0xFF
            )
        }
    }
}

enum class GyroMode(val label: String) {
    RIGHT_STICK_ALWAYS("Mira (Analógico Dir. Sempre)"),
    RIGHT_STICK_ON_L2("Mira Precisa (Só segurando L2)"),
    LEFT_STICK_STEERING("Volante (Analógico Esq.)")
}

data class ControllerSettings(
    val tactileHapticsEnabled: Boolean = true,
    val gameRumbleEnabled: Boolean = true,
    val adaptiveTriggersEnabled: Boolean = true,
    val analogSlideTriggers: Boolean = true,
    val showDedicatedL3R3: Boolean = true,
    val doubleTapL3R3: Boolean = true,
    val hapticStrength: Float = 0.85f,
    val stickCurveExponent: Float = 1.45f,
    val stickDeadzone: Float = 0.06f,
    val theme: DualSenseTheme = DualSenseTheme.CLASSIC_WHITE,
    val gyroEnabled: Boolean = false,
    val gyroMode: GyroMode = GyroMode.RIGHT_STICK_ON_L2,
    val gyroSensitivity: Float = 1.4f,
    val gyroInvertY: Boolean = false,
    val overlayOpacity: Float = 0.55f,
    val videoStretchFullscreen: Boolean = false,
    val blindTouchHapticsEnabled: Boolean = true,
    val magneticHitboxesEnabled: Boolean = true,
    val volumeButtonsAsTriggers: Boolean = true,
    val tiltLeftStickEnabled: Boolean = false,
    val tiltRightStickEnabled: Boolean = false,
    val tiltSensitivity: Float = 1.1f
)
