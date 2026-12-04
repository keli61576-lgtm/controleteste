package com.dualsense.virtualcontroller.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.abs

/**
 * DualSense-style motion gyroscope reader with landscape orientation compensation,
 * deadzone filtering, and low-pass smoothing for smooth Steam aiming or steering.
 */
class GyroController(
    context: Context,
    private val rotationProvider: () -> Int,
    private val onGyroOutput: (gx: Float, gy: Float) -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val gyroSensor: Sensor? = sensorManager?.getDefaultSensor(Sensor.TYPE_GYROSCOPE)

    val isAvailable: Boolean get() = gyroSensor != null

    @Volatile
    var sensitivity: Float = 1.4f

    @Volatile
    var invertY: Boolean = false

    private var active = false
    private var smoothX = 0f
    private var smoothY = 0f

    fun start() {
        if (active || gyroSensor == null) return
        smoothX = 0f
        smoothY = 0f
        active = sensorManager?.registerListener(this, gyroSensor, SensorManager.SENSOR_DELAY_GAME) == true
    }

    fun stop() {
        if (!active) return
        active = false
        sensorManager?.unregisterListener(this)
        smoothX = 0f
        smoothY = 0f
        onGyroOutput(0f, 0f)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!active || event.sensor.type != Sensor.TYPE_GYROSCOPE) return

        // Device coords in portrait: X=pitch, Y=roll, Z=yaw
        val wx = event.values[0]
        val wy = event.values[1]
        val wz = event.values[2]

        // Map angular velocity to landscape screen coordinates
        val rot = rotationProvider()
        val rawYawX: Float
        val rawPitchY: Float

        when (rot) {
            Surface.ROTATION_270 -> {
                rawYawX = -wz - wx * 0.55f
                rawPitchY = wy
            }
            else -> { // ROTATION_90 (standard landscape)
                rawYawX = -wz + wx * 0.55f
                rawPitchY = -wy
            }
        }

        val deadzone = 0.035f
        val dzX = if (abs(rawYawX) < deadzone) 0f else rawYawX
        val dzY = if (abs(rawPitchY) < deadzone) 0f else rawPitchY

        val scale = sensitivity.coerceIn(0.4f, 3.2f) * 0.42f
        val targetX = (dzX * scale).coerceIn(-1f, 1f)
        val targetY = ((if (invertY) -dzY else dzY) * scale).coerceIn(-1f, 1f)

        val alpha = 0.35f
        smoothX += (targetX - smoothX) * alpha
        smoothY += (targetY - smoothY) * alpha

        if (abs(smoothX) < 0.01f) smoothX = 0f
        if (abs(smoothY) < 0.01f) smoothY = 0f

        onGyroOutput(smoothX, smoothY)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
