package com.dualsense.virtualcontroller.haptics

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import com.dualsense.virtualcontroller.model.ControllerSettings
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * PS5-style DualSense haptic engine.
 * Combines crisp tactile feedback for buttons, sticks, and simulated adaptive triggers
 * with real game rumble packets received over Bluetooth.
 */
class HapticEngine(context: Context) {

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
        manager?.defaultVibrator
    } else {
        @Suppress("DEPRECATION")
        context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
    }

    private val hasVibrator = vibrator?.hasVibrator() == true
    private val hasAmplitudeControl = hasVibrator && vibrator?.hasAmplitudeControl() == true

    private val supportsClickPrimitive: Boolean = checkPrimitiveSupport(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) VibrationEffect.Composition.PRIMITIVE_CLICK else -1
    )
    private val supportsTickPrimitive: Boolean = checkPrimitiveSupport(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) VibrationEffect.Composition.PRIMITIVE_TICK else -1
    )
    private val supportsLowTickPrimitive: Boolean = checkPrimitiveSupport(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) VibrationEffect.Composition.PRIMITIVE_LOW_TICK else -1
    )
    private val supportsThudPrimitive: Boolean = checkPrimitiveSupport(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) VibrationEffect.Composition.PRIMITIVE_THUD else -1
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastRumbleDispatchMs = 0L
    private var lastLargeMotor = 0
    private var lastSmallMotor = 0
    private var rumbleActive = false
    private var lastRimNotchMs = 0L
    private var lastMissedTouchMs = 0L

    @Volatile
    var settings: ControllerSettings = ControllerSettings()

    private val autoStopRumbleRunnable = Runnable {
        if (rumbleActive) {
            stopRumble()
        }
    }

    private fun checkPrimitiveSupport(primitiveId: Int): Boolean {
        if (!hasVibrator || primitiveId < 0) return false
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        val vib = vibrator ?: return false
        return try {
            vib.areAllPrimitivesSupported(primitiveId)
        } catch (_: Throwable) {
            false
        }
    }

    fun onFaceButtonPress(buttonIndex: Int = 2) {
        if (!settings.tactileHapticsEnabled || !hasVibrator) return
        if (rumbleActive && (lastLargeMotor > 90 || lastSmallMotor > 90)) return

        val strength = settings.hapticStrength.coerceIn(0.15f, 1f)
        if (!settings.blindTouchHapticsEnabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsClickPrimitive) {
                val effect = VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, strength * 0.85f)
                    .compose()
                vibrator?.vibrate(effect)
            } else {
                vibrateOneShot(11L, (165 * strength).roundToInt())
            }
            return
        }

        // Distinct blind-touch signatures so thumb differentiates Triangle(0)/Circle(1)/Cross(2)/Square(3)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            supportsClickPrimitive && supportsTickPrimitive && supportsThudPrimitive
        ) {
            val comp = VibrationEffect.startComposition()
            when (buttonIndex) {
                0 -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, strength * 0.72f)
                1 -> {
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, strength * 0.68f)
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, strength * 0.42f, 16)
                }
                3 -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, strength * 0.74f)
                else -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, strength * 0.94f)
            }
            vibrator?.vibrate(comp.compose())
        } else {
            when (buttonIndex) {
                0 -> vibrateOneShot(15L, (195 * strength).roundToInt())
                1 -> vibrateOneShot(9L, (150 * strength).roundToInt())
                3 -> vibrateOneShot(9L, (165 * strength).roundToInt())
                else -> vibrateOneShot(12L, (190 * strength).roundToInt())
            }
        }
    }

    fun onBumperRelease() {
        if (!settings.tactileHapticsEnabled || !hasVibrator) return
        if (rumbleActive) return

        val strength = settings.hapticStrength.coerceIn(0.15f, 1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsTickPrimitive) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, strength * 0.42f)
                .compose()
            vibrator?.vibrate(effect)
        } else {
            vibrateOneShot(6L, (75 * strength).roundToInt())
        }
    }

    fun onFaceButtonRelease() {
        if (!settings.tactileHapticsEnabled || !hasVibrator) return
        if (rumbleActive) return

        val strength = settings.hapticStrength.coerceIn(0.15f, 1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsTickPrimitive) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, strength * 0.45f)
                .compose()
            vibrator?.vibrate(effect)
        } else {
            vibrateOneShot(6L, (75 * strength).roundToInt())
        }
    }

    fun onDpadTick() {
        if (!settings.tactileHapticsEnabled || !hasVibrator) return
        if (rumbleActive) return

        val strength = settings.hapticStrength.coerceIn(0.15f, 1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsTickPrimitive) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, strength * 0.7f)
                .compose()
            vibrator?.vibrate(effect)
        } else {
            vibrateOneShot(8L, (130 * strength).roundToInt())
        }
    }

    fun onBumperPress() {
        if (!settings.tactileHapticsEnabled || !hasVibrator) return
        val strength = settings.hapticStrength.coerceIn(0.15f, 1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && supportsClickPrimitive) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, strength * 0.95f)
                .compose()
            vibrator?.vibrate(effect)
        } else {
            vibrateOneShot(14L, (190 * strength).roundToInt())
        }
    }

    /**
     * Simulates PS5 Adaptive Trigger mechanical tension steps:
     * step 1 (~30%): light pre-travel tension
     * step 2 (~65%): resistance wall break ("thud + click")
     * step 3 (~100%): firm bottom lock
     */
    fun onAdaptiveTriggerStep(step: Int, isPressing: Boolean) {
        if (!settings.tactileHapticsEnabled || !settings.adaptiveTriggersEnabled || !hasVibrator) return
        if (rumbleActive && lastLargeMotor > 120) return

        val strength = settings.hapticStrength.coerceIn(0.15f, 1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && supportsThudPrimitive && supportsClickPrimitive) {
            val comp = VibrationEffect.startComposition()
            when (step) {
                1 -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, strength * (if (isPressing) 0.55f else 0.35f))
                2 -> {
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, strength * (if (isPressing) 0.8f else 0.45f))
                    if (isPressing) {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, strength * 0.7f, 8)
                    }
                }
                else -> comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, strength * 0.95f)
            }
            vibrator?.vibrate(comp.compose())
        } else {
            val duration = when (step) {
                1 -> 8L
                2 -> if (isPressing) 18L else 10L
                else -> 14L
            }
            val amp = when (step) {
                1 -> (110 * strength).roundToInt()
                2 -> (210 * strength).roundToInt()
                else -> (235 * strength).roundToInt()
            }
            vibrateOneShot(duration, amp)
        }
    }

    fun onStickEdgeHit() {
        if (!settings.tactileHapticsEnabled || !hasVibrator) return
        if (rumbleActive && lastLargeMotor > 90) return

        val strength = settings.hapticStrength.coerceIn(0.15f, 1f)
        if (settings.blindTouchHapticsEnabled) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && supportsThudPrimitive) {
                val effect = VibrationEffect.startComposition()
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, strength * 0.65f)
                    .compose()
                vibrator?.vibrate(effect)
            } else {
                vibrateOneShot(10L, (145 * strength).roundToInt())
            }
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && supportsLowTickPrimitive) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, strength * 0.5f)
                .compose()
            vibrator?.vibrate(effect)
        } else {
            vibrateOneShot(6L, (80 * strength).roundToInt())
        }
    }

    fun onStickCenterCross() {
        if (!settings.tactileHapticsEnabled || !settings.blindTouchHapticsEnabled || !hasVibrator) return
        if (rumbleActive) return

        val strength = settings.hapticStrength.coerceIn(0.15f, 1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && supportsLowTickPrimitive) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, strength * 0.35f)
                .compose()
            vibrator?.vibrate(effect)
        } else {
            vibrateOneShot(5L, (60 * strength).roundToInt())
        }
    }

    fun onStickRimNotch() {
        if (!settings.tactileHapticsEnabled || !settings.blindTouchHapticsEnabled || !hasVibrator) return
        if (rumbleActive) return
        val now = System.currentTimeMillis()
        if (now - lastRimNotchMs < 45L) return
        lastRimNotchMs = now

        val strength = settings.hapticStrength.coerceIn(0.15f, 1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && supportsLowTickPrimitive) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, strength * 0.30f)
                .compose()
            vibrator?.vibrate(effect)
        } else {
            vibrateOneShot(4L, (50 * strength).roundToInt())
        }
    }

    fun onMissedTouchFeedback() {
        if (!settings.tactileHapticsEnabled || !settings.blindTouchHapticsEnabled || !hasVibrator) return
        if (rumbleActive) return
        val now = System.currentTimeMillis()
        if (now - lastMissedTouchMs < 180L) return
        lastMissedTouchMs = now

        val strength = settings.hapticStrength.coerceIn(0.15f, 1f)
        vibrateOneShot(5L, (45 * strength).roundToInt())
    }

    fun onSystemButtonPress() {
        if (!settings.tactileHapticsEnabled || !hasVibrator) return
        val strength = settings.hapticStrength.coerceIn(0.15f, 1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && supportsThudPrimitive) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, strength * 0.85f)
                .compose()
            vibrator?.vibrate(effect)
        } else {
            vibrateOneShot(18L, (200 * strength).roundToInt())
        }
    }

    /**
     * Real game force-feedback rumble from Steam / PC Bridge / Bluetooth HID.
     */
    fun updateGameRumble(largeMotor: Int, smallMotor: Int) {
        if (!settings.gameRumbleEnabled || !hasVibrator) {
            if (rumbleActive) stopRumble()
            return
        }

        val large = largeMotor.coerceIn(0, 255)
        val small = smallMotor.coerceIn(0, 255)

        if (large < 6 && small < 6) {
            if (rumbleActive) stopRumble()
            return
        }

        val now = System.currentTimeMillis()
        val deltaChanged = kotlin.math.abs(large - lastLargeMotor) > 20 || kotlin.math.abs(small - lastSmallMotor) > 20
        if (rumbleActive && !deltaChanged && (now - lastRumbleDispatchMs) < 30L) {
            return
        }

        lastRumbleDispatchMs = now
        lastLargeMotor = large
        lastSmallMotor = small
        rumbleActive = true

        mainHandler.removeCallbacks(autoStopRumbleRunnable)
        mainHandler.postDelayed(autoStopRumbleRunnable, 600L)

        val strength = settings.hapticStrength.coerceIn(0.2f, 1f)
        // Blend DualSense heavy bass motor (large) and crisp high-frequency actuator (small)
        val combinedAmp = max(large, (small * 0.85f).roundToInt())
        val scaledAmp = (combinedAmp * strength).roundToInt().coerceIn(20, 255)

        if (small > large + 40 && hasAmplitudeControl) {
            // Crisp textured high-frequency rumble pattern
            val highAmp = scaledAmp
            val lowAmp = (scaledAmp * 0.45f).roundToInt().coerceAtLeast(15)
            val timings = longArrayOf(18L, 14L, 18L, 14L)
            val amps = intArrayOf(highAmp, lowAmp, highAmp, lowAmp)
            vibrator?.vibrate(VibrationEffect.createWaveform(timings, amps, 0))
        } else {
            vibrateOneShot(220L, scaledAmp)
        }
    }

    fun playDualSenseDemo() {
        if (!hasVibrator) return
        val strength = settings.hapticStrength.coerceIn(0.25f, 1f)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && supportsThudPrimitive && supportsClickPrimitive) {
            val effect = VibrationEffect.startComposition()
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, strength * 0.8f)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, strength * 0.6f, 45)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, strength, 55)
                .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, strength * 0.9f, 55)
                .compose()
            vibrator?.vibrate(effect)
        } else {
            val timings = longArrayOf(0L, 45L, 45L, 110L, 45L, 55L)
            val amps = intArrayOf(0, (160 * strength).roundToInt(), 0, (255 * strength).roundToInt(), 0, (200 * strength).roundToInt())
            if (hasAmplitudeControl) {
                vibrator?.vibrate(VibrationEffect.createWaveform(timings, amps, -1))
            } else {
                vibrator?.vibrate(VibrationEffect.createWaveform(timings, -1))
            }
        }
    }

    fun stopRumble() {
        rumbleActive = false
        lastLargeMotor = 0
        lastSmallMotor = 0
        mainHandler.removeCallbacks(autoStopRumbleRunnable)
        try {
            vibrator?.cancel()
        } catch (_: Throwable) {
        }
    }

    private fun vibrateOneShot(durationMs: Long, amplitude: Int) {
        val vib = vibrator ?: return
        val amp = if (hasAmplitudeControl) amplitude.coerceIn(1, 255) else VibrationEffect.DEFAULT_AMPLITUDE
        try {
            vib.vibrate(VibrationEffect.createOneShot(durationMs, amp))
        } catch (_: Throwable) {
        }
    }
}
