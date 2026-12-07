package com.dualsense.virtualcontroller.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.SeekBar
import android.widget.TextView
import com.dualsense.virtualcontroller.R
import com.dualsense.virtualcontroller.model.ControllerSettings
import com.dualsense.virtualcontroller.model.DualSenseTheme
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch
import kotlin.math.roundToInt

object SettingsDialog {

    fun show(
        context: Context,
        current: ControllerSettings,
        gyroAvailable: Boolean,
        onTestHaptics: () -> Unit,
        onEditLayout: () -> Unit,
        onOpenRemap: () -> Unit,
        onSaved: (ControllerSettings) -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        var working = current
        var dialogRef: android.app.Dialog? = null

        val container = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(6))
        }

        fun addSectionTitle(text: String) {
            container.addView(TextView(context).apply {
                this.text = text
                setTextColor(Color.parseColor("#66B5FF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                setPadding(0, dp(10), 0, dp(6))
            })
        }

        fun addSwitch(label: String, initial: Boolean, onChange: (Boolean) -> Unit) {
            val sw = MaterialSwitch(context).apply {
                text = label
                isChecked = initial
                setTextColor(Color.parseColor("#EDF2FA"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
                setPadding(0, dp(3), 0, dp(3))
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
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, dp(6), 0, dp(2))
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

        // 1. Themes Section (2 columns x 3 rows)
        addSectionTitle("Tema do DualSense")
        val themeViews = mutableMapOf<DualSenseTheme, LinearLayout>()

        fun refreshThemeCards() {
            DualSenseTheme.entries.forEach { t ->
                val card = themeViews[t] ?: return@forEach
                val selected = t == working.theme
                card.background = GradientDrawable().apply {
                    setColor(if (selected) Color.parseColor("#1D3252") else Color.parseColor("#1B2230"))
                    cornerRadius = dp(10).toFloat()
                    setStroke(dp(if (selected) 2 else 1), if (selected) Color.parseColor("#0088FF") else Color.parseColor("#323D54"))
                }
            }
        }

        val themes = DualSenseTheme.entries
        for (i in themes.indices step 2) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(6) }
            }
            for (col in 0..1) {
                val idx = i + col
                if (idx >= themes.size) break
                val t = themes[idx]
                val card = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(10), dp(8), dp(10), dp(8))
                    setOnClickListener {
                        working = working.copy(theme = t)
                        refreshThemeCards()
                        onSaved(working)
                    }
                }
                val swatch = View(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(t.previewColor)
                        setStroke(dp(1), Color.WHITE)
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                        marginEnd = dp(8)
                    }
                }
                val lbl = TextView(context).apply {
                    text = t.displayName
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                }
                card.addView(swatch)
                card.addView(lbl)
                themeViews[t] = card
                row.addView(
                    card,
                    LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (col == 1) marginStart = dp(8)
                    }
                )
            }
            container.addView(row)
        }
        refreshThemeCards()

        // 2. Layout Editor & Remap Section
        addSectionTitle("Posição, Tamanho e Mapeamento")
        val customRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val editLayoutBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Arrastar / Redimensionar Botões"
            setTextColor(Color.parseColor("#8CC4FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener {
                onSaved(working)
                dialogRef?.dismiss()
                onEditLayout()
            }
        }
        val remapBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Mapear Botões"
            setTextColor(Color.parseColor("#8CC4FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener {
                onSaved(working)
                dialogRef?.dismiss()
                onOpenRemap()
            }
        }
        customRow.addView(editLayoutBtn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.3f))
        customRow.addView(
            remapBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
        )
        container.addView(customRow)

        // 3. Gyroscope Section
        addSectionTitle("Giroscópio (Sensor de Movimento)")
        if (!gyroAvailable) {
            container.addView(TextView(context).apply {
                text = "Este celular não possui sensor de giroscópio físico disponível."
                setTextColor(Color.parseColor("#F5A623"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
        } else {
            addSwitch("Ativar Giroscópio no Controle", working.gyroEnabled) {
                working = working.copy(gyroEnabled = it)
            }
            val gyroGroup = RadioGroup(context).apply {
                orientation = RadioGroup.VERTICAL
            }
            com.dualsense.virtualcontroller.model.GyroMode.entries.forEachIndexed { idx, gm ->
                val rb = RadioButton(context).apply {
                    id = 3000 + idx
                    text = gm.label
                    setTextColor(Color.parseColor("#E6ECF7"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                }
                gyroGroup.addView(rb)
                if (gm == working.gyroMode) gyroGroup.check(rb.id)
            }
            gyroGroup.setOnCheckedChangeListener { _, checkedId ->
                val idx = checkedId - 3000
                if (idx in com.dualsense.virtualcontroller.model.GyroMode.entries.indices) {
                    working = working.copy(gyroMode = com.dualsense.virtualcontroller.model.GyroMode.entries[idx])
                }
            }
            container.addView(gyroGroup)

            val gyroSensInit = ((working.gyroSensitivity - 0.5f) / 2.5f * 25f).roundToInt()
            addSlider(
                label = "Sensibilidade do Giroscópio",
                progress = gyroSensInit,
                max = 25,
                formatter = { String.format("%.1fx", 0.5f + it * 0.1f) }
            ) { p ->
                working = working.copy(gyroSensitivity = 0.5f + p * 0.1f)
            }
            addSwitch("Inverter Eixo Vertical do Giroscópio (Y)", working.gyroInvertY) {
                working = working.copy(gyroInvertY = it)
            }
        }

        // 4. Steering-Wheel Tilt Section (Left / Right Stick)
        addSectionTitle("Volante por Inclinação (Jogos de Corrida)")
        addSwitch("Inclinar Celular -> Analógico Esquerdo (Volante)", working.tiltLeftStickEnabled) {
            working = working.copy(tiltLeftStickEnabled = it)
        }
        addSwitch("Inclinar Celular -> Analógico Direito (Câmera / Direção)", working.tiltRightStickEnabled) {
            working = working.copy(tiltRightStickEnabled = it)
        }
        val tiltSensInit = ((working.tiltSensitivity - 0.5f) / 2.0f * 20f).roundToInt()
        addSlider(
            label = "Sensibilidade do Volante (Inclinação)",
            progress = tiltSensInit,
            max = 20,
            formatter = { String.format("%.1fx", 0.5f + it * 0.1f) }
        ) { p ->
            working = working.copy(tiltSensitivity = 0.5f + p * 0.1f)
        }
        container.addView(TextView(context).apply {
            text = "Vire o celular deitado para esquerda ou direita para girar o analógico ativado."
            setTextColor(Color.parseColor("#8FA0BC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), 0, 0, dp(4))
        })

        // 5. Blind-Touch Haptics, Magnetic Hitboxes & Volume Triggers
        addSectionTitle("Jogar Sem Olhar (Tato e Botões de Volume)")
        addSwitch("Botões de Volume como Gatilhos (Vol+ = R2 / Vol- = L2)", working.volumeButtonsAsTriggers) {
            working = working.copy(volumeButtonsAsTriggers = it)
        }
        container.addView(TextView(context).apply {
            text = "Bloqueia a alteração de volume do celular enquanto estiver jogando."
            setTextColor(Color.parseColor("#8FA0BC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(2), 0, 0, dp(4))
        })
        addSwitch("Aro Tátil + Vibração Diferenciada por Botão", working.blindTouchHapticsEnabled) {
            working = working.copy(blindTouchHapticsEnabled = it)
        }
        addSwitch("Área Magnética Expandida (△ ○ ✕ □, D-Pad e Analógicos)", working.magneticHitboxesEnabled) {
            working = working.copy(magneticHitboxesEnabled = it)
        }

        // 5. Haptics & Sticks Section
        addSectionTitle("Vibração e Analógicos")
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

        // 5. PC Screen Streaming Overlay Section
        addSectionTitle("Streaming da Tela do PC (Wi-Fi)")
        val opacityInit = ((working.overlayOpacity - 0.15f) / 0.85f * 85f).roundToInt()
        addSlider(
            label = "Transparência dos Botões no Jogo",
            progress = opacityInit,
            max = 85,
            formatter = { "${15 + it}%" }
        ) { p ->
            working = working.copy(overlayOpacity = (15 + p) / 100f)
        }
        addSwitch("Esticar Vídeo na Tela Inteira", working.videoStretchFullscreen) {
            working = working.copy(videoStretchFullscreen = it)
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
        container.addView(
            testBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            }
        )

        dialogRef = LandscapeDialogHelper.show(
            context = context,
            title = context.getString(R.string.settings_dialog_title),
            bodyView = container,
            actions = listOf(
                LandscapeDialogHelper.ActionButton(context.getString(R.string.btn_close)),
                LandscapeDialogHelper.ActionButton(
                    text = "Salvar",
                    isPrimary = true,
                    onClick = { onSaved(working) }
                )
            )
        )
    }
}
