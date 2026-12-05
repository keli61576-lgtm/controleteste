package com.dualsense.virtualcontroller.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowManager
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.google.android.material.button.MaterialButton

/**
 * Compact landscape-friendly Dialog container that guarantees full scrolling
 * and sticky footer action buttons on wide, short phone screens (no clipping).
 */
object LandscapeDialogHelper {

    data class ActionButton(
        val text: String,
        val isPrimary: Boolean = false,
        val isDestructive: Boolean = false,
        val dismissOnClick: Boolean = true,
        val onClick: () -> Unit = {}
    )

    fun show(
        context: Context,
        title: String,
        bodyView: View,
        actions: List<ActionButton>,
        headerView: View? = null
    ): Dialog {
        val dm = context.resources.displayMetrics
        val density = dm.density
        fun dp(v: Int): Int = (v * density).toInt()

        val dialogWidth = (dm.widthPixels * 0.90f).toInt().coerceAtMost(dp(780))
        val maxHeight = (dm.heightPixels * 0.90f).toInt()

        val dialog = Dialog(context)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = object : LinearLayout(context) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val maxHSpec = MeasureSpec.makeMeasureSpec(maxHeight, MeasureSpec.AT_MOST)
                super.onMeasure(widthMeasureSpec, maxHSpec)
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#141923"))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), Color.parseColor("#2E384D"))
            }
            setPadding(dp(18), dp(12), dp(18), dp(12))
        }

        // Compact title header
        val titleView = TextView(context).apply {
            text = title
            setTextColor(Color.parseColor("#F4F7FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(0, 0, 0, dp(8))
        }
        root.addView(titleView)

        if (headerView != null) {
            (headerView.parent as? ViewGroup)?.removeView(headerView)
            root.addView(
                headerView,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    bottomMargin = dp(8)
                }
            )
        }

        val dividerTop = View(context).apply {
            setBackgroundColor(Color.parseColor("#263044"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        }
        root.addView(dividerTop)

        // Scrollable body occupying remaining height
        val scroll = ScrollView(context).apply {
            isScrollbarFadingEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            ).apply {
                topMargin = dp(8)
                bottomMargin = dp(8)
            }
            addView(bodyView)
        }
        root.addView(scroll)

        val dividerBottom = View(context).apply {
            setBackgroundColor(Color.parseColor("#263044"))
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1))
        }
        root.addView(dividerBottom)

        // Sticky footer buttons
        val footer = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, 0)
        }

        actions.forEachIndexed { idx, act ->
            val btnStyle = if (act.isPrimary || act.isDestructive) {
                com.google.android.material.R.attr.materialButtonStyle
            } else {
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            }
            val btn = MaterialButton(context, null, btnStyle).apply {
                text = act.text
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                minHeight = dp(38)
                minimumHeight = dp(38)
                setPadding(dp(14), dp(4), dp(14), dp(4))
                when {
                    act.isPrimary -> {
                        setBackgroundColor(Color.parseColor("#0078FF"))
                        setTextColor(Color.WHITE)
                    }
                    act.isDestructive -> {
                        setBackgroundColor(Color.parseColor("#B83242"))
                        setTextColor(Color.WHITE)
                    }
                    else -> {
                        setTextColor(Color.parseColor("#C7D4EA"))
                    }
                }
                setOnClickListener {
                    act.onClick()
                    if (act.dismissOnClick) dialog.dismiss()
                }
            }
            val lp = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                if (idx > 0) marginStart = dp(8)
            }
            footer.addView(btn, lp)
        }
        root.addView(footer)

        dialog.setContentView(root)
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(dialogWidth, WindowManager.LayoutParams.WRAP_CONTENT)
        }
        dialog.show()
        return dialog
    }
}
