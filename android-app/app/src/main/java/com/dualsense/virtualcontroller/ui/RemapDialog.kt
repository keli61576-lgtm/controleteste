package com.dualsense.virtualcontroller.ui

import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.dualsense.virtualcontroller.model.ButtonMapping
import com.dualsense.virtualcontroller.model.LogicalButton
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object RemapDialog {

    fun show(
        context: Context,
        currentMapping: ButtonMapping,
        onSaved: (ButtonMapping) -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val working = currentMapping.copy()
        val buttonViews = mutableMapOf<LogicalButton, MaterialButton>()

        fun refreshLabels() {
            LogicalButton.entries.forEach { src ->
                val dst = working.targetFor(src)
                buttonViews[src]?.text = if (src == dst) {
                    "${src.label} → Padrão"
                } else {
                    "${src.label} → ${dst.label}"
                }
            }
        }

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        val hint = TextView(context).apply {
            text = "Toque em qualquer botão abaixo para escolher qual comando ele vai enviar para a Steam:"
            setTextColor(Color.parseColor("#A5B2C9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, 0, 0, dp(8))
        }
        root.addView(hint)

        // Quick preset row
        val presetRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(8))
        }
        val fpsPresetBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Trocar L1/R1 ↔ L2/R2 (FPS)"
            setTextColor(Color.parseColor("#8CC4FF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener {
                working.applyFpsSwapPreset()
                refreshLabels()
            }
        }
        val resetBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = "Restaurar Padrão"
            setTextColor(Color.parseColor("#FF9EAA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener {
                working.reset()
                refreshLabels()
            }
        }
        presetRow.addView(fpsPresetBtn)
        presetRow.addView(
            resetBtn,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            }
        )
        root.addView(presetRow)

        // 2-column grid of all 14 buttons
        val allButtons = LogicalButton.entries
        for (i in allButtons.indices step 2) {
            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(6)
                }
            }

            for (col in 0..1) {
                val idx = i + col
                if (idx >= allButtons.size) break
                val srcBtn = allButtons[idx]

                val btn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#1D2536"))
                        cornerRadius = dp(8).toFloat()
                        setStroke(dp(1), Color.parseColor("#35425E"))
                    }
                    setOnClickListener {
                        val choices = LogicalButton.entries.map { it.label }.toTypedArray()
                        val checked = LogicalButton.entries.indexOf(working.targetFor(srcBtn))
                        MaterialAlertDialogBuilder(context)
                            .setTitle("Mapear ${srcBtn.label} para:")
                            .setSingleChoiceItems(choices, checked) { dlg, which ->
                                working.setMapping(srcBtn, LogicalButton.entries[which])
                                refreshLabels()
                                dlg.dismiss()
                            }
                            .setNegativeButton("Cancelar", null)
                            .show()
                    }
                }
                buttonViews[srcBtn] = btn
                val lp = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (col == 1) marginStart = dp(8)
                }
                row.addView(btn, lp)
            }
            root.addView(row)
        }

        refreshLabels()

        LandscapeDialogHelper.show(
            context = context,
            title = "Mapear Botões do Controle",
            bodyView = root,
            actions = listOf(
                LandscapeDialogHelper.ActionButton("Cancelar"),
                LandscapeDialogHelper.ActionButton(
                    text = "Salvar Mapeamento",
                    isPrimary = true,
                    onClick = { onSaved(working) }
                )
            )
        )
    }
}
