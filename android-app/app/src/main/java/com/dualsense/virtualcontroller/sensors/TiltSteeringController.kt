package com.dualsense.virtualcontroller.sensors

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.view.Surface
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Steering-wheel tilt angle sensor using gravity/accelerometer.
 * Holds steering angle steadily as the user tilts the landscape phone left or right.
 */
class TiltSteeringController(
    context: Context,
    private val rotationProvider: () -> Int,
    private val onTiltOutput: (tiltX: Float) -> Unit
) : SensorEventListener {

    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val tiltSensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_GRAVITY)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

    val isAvailable: Boolean get() = tiltSensor != null

    @Volatile
    var sensitivity: Float = 1.1f

    private var active = false
    private var smoothX = 0f

    fun start() {
        if (active || tiltSensor == null) return
        smoothX = 0f
        active = sensorManager?.registerListener(this, tiltSensor, SensorManager.SENSOR_DELAY_GAME) == true
    }

    fun stop() {
        if (!active) return
        active = false
        sensorManager?.unregisterListener(this)
        smoothX = 0f
        onTiltOutput(0f)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!active || event.sensor != tiltSensor) return

        val gx = event.values[0]
        val gy = event.values[1]
        val gz = event.values[2]

        val signedY = when (rotationProvider()) {
            Surface.ROTATION_270 -> -gy
            else -> gy
        }

        val planar = hypot(gx.toDouble(), gz.toDouble()).toFloat().coerceAtLeast(1.5f)
        val angleDeg = Math.toDegrees(atan2(signedY.toDouble(), planar.toDouble())).toFloat()

        val deadzoneDeg = 3.5f
        val effectiveDeg = when {
            abs(angleDeg) <= deadzoneDeg -> 0f
            angleDeg > 0f -> angleDeg - deadzoneDeg
            else -> angleDeg + deadzoneDeg
        }

        val maxAngleDeg = (42f / sensitivity.coerceIn(0.5f, 2.5f)).coerceIn(15f, 70f)
        val target = (effectiveDeg / maxAngleDeg).coerceIn(-1f, 1f)

        val alpha = 0.28f
        smoothX += (target - smoothX) * alpha
        if (abs(smoothX) < 0.01f) smoothX = 0f

        onTiltOutput(smoothX)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}
