package com.dualsense.virtualcontroller.ui

import android.content.Context
import android.graphics.Color
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.dualsense.virtualcontroller.R
import com.dualsense.virtualcontroller.model.ControllerSettings
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import kotlin.math.roundToInt

object SettingsDialog {

    fun show(
        context: Context,
        current: ControllerSettings,
        onTestHaptics: () -> Unit,
        onSaved: (ControllerSettings) -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        var working = current

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(12))
            setBackgroundColor(Color.parseColor("#141923"))
        }

        fun addSwitch(label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
            val sw = MaterialSwitch(context).apply {
                text = label
                isChecked = initial
                setTextColor(Color.parseColor("#EDF2FA"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setPadding(0, dp(4), 0, dp(4))
                setOnCheckedChangeListener { _, checked -> onChange(checked) }
            }
            container.addView(sw)
        }

        fun addSlider(
            label: String,
            progress: Int,
            max: Int,
            formatter: (Int) -> String,
            onProgress: (Int) -> Unit
        ) {
            val title = TextView(context).apply {
                text = "$label: ${formatter(progress)}"
                setTextColor(Color.parseColor("#B6C2D6"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(8), 0, dp(2))
            }
            val seek = SeekBar(context).apply {
                this.max = max
                this.progress = progress.coerceIn(0, max)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(sb: SeekBar?, p: Int, fromUser: Boolean) {
                        title.text = "$label: ${formatter(p)}"
                        onProgress(p)
                    }
                    override fun onStartTrackingTouch(sb: SeekBar?) = Unit
                    override fun onStopTrackingTouch(sb: SeekBar?) = Unit
                })
            }
            container.addView(title)
            container.addView(seek)
        }

        addSwitch(context.getString(R.string.setting_tactile_haptics), working.tactileHapticsEnabled) {
            working = working.copy(tactileHapticsEnabled = it)
        }
        addSwitch(context.getString(R.string.setting_game_rumble), working.gameRumbleEnabled) {
            working = working.copy(gameRumbleEnabled = it)
        }
        addSwitch(context.getString(R.string.setting_adaptive_triggers), working.adaptiveTriggersEnabled) {
            working = working.copy(adaptiveTriggersEnabled = it)
        }
        addSwitch(context.getString(R.string.setting_analog_slide), working.analogSlideTriggers) {
            working = working.copy(analogSlideTriggers = it)
        }
        addSwitch(context.getString(R.string.setting_dedicated_l3_r3), working.showDedicatedL3R3) {
            working = working.copy(showDedicatedL3R3 = it)
        }
        addSwitch(context.getString(R.string.setting_double_tap_l3_r3), working.doubleTapL3R3) {
            working = working.copy(doubleTapL3R3 = it)
        }

        val strengthInit = ((working.hapticStrength - 0.2f) / 0.8f * 80f).roundToInt()
        addSlider(
            label = context.getString(R.string.setting_haptic_strength),
            progress = strengthInit,
            max = 80,
            formatter = { "${20 + it}%" }
        ) { p ->
            working = working.copy(hapticStrength = (20 + p) / 100f)
        }

        val curveInit = ((working.stickCurveExponent - 1.0f) / 1.2f * 12f).roundToInt()
        addSlider(
            label = context.getString(R.string.setting_stick_curve),
            progress = curveInit,
            max = 12,
            formatter = { String.format("%.1fx", 1.0f + it * 0.1f) }
        ) { p ->
            working = working.copy(stickCurveExponent = 1.0f + p * 0.1f)
        }

        val deadzoneInit = ((working.stickDeadzone - 0.02f) / 0.18f * 18f).roundToInt()
        addSlider(
            label = context.getString(R.string.setting_stick_deadzone),
            progress = deadzoneInit,
            max = 18,
            formatter = { "${2 + it}%" }
        ) { p ->
            working = working.copy(stickDeadzone = (2 + p) / 100f)
        }

        val testBtn = MaterialButton(context).apply {
            text = context.getString(R.string.btn_test_haptics)
            setBackgroundColor(Color.parseColor("#0078FF"))
            setTextColor(Color.WHITE)
            setOnClickListener {
                onSaved(working)
                onTestHaptics()
            }
        }
        val btnParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(12)
        }
        container.addView(testBtn, btnParams)

        val scroll = ScrollView(context).apply {
            addView(container)
        }

        MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.settings_dialog_title))
            .setView(scroll)
            .setPositiveButton("Salvar") { _, _ ->
                onSaved(working)
            }
            .setNegativeButton(context.getString(R.string.btn_close), null)
            .show()
    }
}
