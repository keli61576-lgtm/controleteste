package com.dualsense.virtualcontroller.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import com.dualsense.virtualcontroller.R
import com.dualsense.virtualcontroller.bluetooth.ConnectionMode
import com.dualsense.virtualcontroller.bluetooth.ConnectionState
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object ConnectionDialog {

    @SuppressLint("MissingPermission")
    fun show(
        context: Context,
        adapter: BluetoothAdapter?,
        currentMode: ConnectionMode,
        connectionState: ConnectionState,
        lastDeviceAddress: String?,
        onConnectRequested: (ConnectionMode, BluetoothDevice) -> Unit,
        onDisconnectRequested: () -> Unit,
        onModeChanged: (ConnectionMode) -> Unit
    ) {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(14), dp(20), dp(12))
            setBackgroundColor(Color.parseColor("#141923"))
        }

        val modeTitle = TextView(context).apply {
            text = "Modo de Conexão com a Steam"
            setTextColor(Color.parseColor("#F3F5FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setPadding(0, 0, 0, dp(6))
        }
        root.addView(modeTitle)

        var selectedMode = currentMode
        val modeDesc = TextView(context).apply {
            setTextColor(Color.parseColor("#9AA5BA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, dp(4), 0, dp(10))
        }

        val radioBridge = RadioButton(context).apply {
            id = 1001
            text = context.getString(R.string.mode_steam_bridge)
            setTextColor(Color.WHITE)
        }
        val radioHid = RadioButton(context).apply {
            id = 1002
            text = context.getString(R.string.mode_direct_hid)
            setTextColor(Color.WHITE)
        }

        fun updateDesc() {
            modeDesc.text = if (selectedMode == ConnectionMode.PC_BRIDGE_STEAM) {
                context.getString(R.string.mode_steam_bridge_desc)
            } else {
                context.getString(R.string.mode_direct_hid_desc)
            }
        }

        val modeGroup = RadioGroup(context).apply {
            orientation = RadioGroup.VERTICAL
            addView(radioBridge)
            addView(radioHid)
            check(if (currentMode == ConnectionMode.PC_BRIDGE_STEAM) radioBridge.id else radioHid.id)
            setOnCheckedChangeListener { _, checkedId ->
                selectedMode = if (checkedId == radioBridge.id) {
                    ConnectionMode.PC_BRIDGE_STEAM
                } else {
                    ConnectionMode.DIRECT_HID
                }
                onModeChanged(selectedMode)
                updateDesc()
            }
        }
        updateDesc()
        root.addView(modeGroup)
        root.addView(modeDesc)

        val devicesTitle = TextView(context).apply {
            text = context.getString(R.string.paired_devices_title)
            setTextColor(Color.parseColor("#F3F5FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setPadding(0, dp(4), 0, dp(6))
        }
        root.addView(devicesTitle)

        val pairedDevices = try {
            adapter?.bondedDevices?.toList().orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }

        var selectedDevice: BluetoothDevice? = pairedDevices.firstOrNull { it.address == lastDeviceAddress }
            ?: pairedDevices.firstOrNull()

        val deviceContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }

        if (pairedDevices.isEmpty()) {
            deviceContainer.addView(TextView(context).apply {
                text = context.getString(R.string.no_paired_devices)
                setTextColor(Color.parseColor("#F5A623"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(0, dp(4), 0, dp(8))
            })
        } else {
            val deviceGroup = RadioGroup(context).apply {
                orientation = RadioGroup.VERTICAL
            }
            pairedDevices.forEachIndexed { idx, device ->
                val rb = RadioButton(context).apply {
                    id = 2000 + idx
                    val name = device.name ?: "Dispositivo Bluetooth"
                    text = "$name (${device.address})"
                    setTextColor(Color.parseColor("#E6ECF7"))
                    setPadding(dp(4), dp(4), dp(4), dp(4))
                }
                deviceGroup.addView(rb)
                if (device.address == selectedDevice?.address) {
                    deviceGroup.check(rb.id)
                }
            }
            deviceGroup.setOnCheckedChangeListener { _, checkedId ->
                val index = checkedId - 2000
                if (index in pairedDevices.indices) {
                    selectedDevice = pairedDevices[index]
                }
            }
            deviceContainer.addView(deviceGroup)
        }

        val scroll = ScrollView(context).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(135)
            )
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1A2130"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(10), dp(6), dp(10), dp(6))
            addView(deviceContainer)
        }
        root.addView(scroll)

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(12), 0, 0)
        }

        val btSettingsBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.btn_open_bt_settings)
            setTextColor(Color.parseColor("#9CCBFF"))
            setOnClickListener {
                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
        }
        btnRow.addView(btSettingsBtn)
        root.addView(btnRow)

        val dialogBuilder = MaterialAlertDialogBuilder(context)
            .setTitle(context.getString(R.string.conn_dialog_title))
            .setView(root)
            .setNegativeButton(context.getString(R.string.btn_close), null)

        if (connectionState == ConnectionState.CONNECTED || connectionState == ConnectionState.CONNECTING) {
            dialogBuilder.setNeutralButton(context.getString(R.string.btn_disconnect)) { _, _ ->
                onDisconnectRequested()
            }
        }

        if (selectedDevice != null) {
            dialogBuilder.setPositiveButton(context.getString(R.string.btn_connect)) { _, _ ->
                selectedDevice?.let { dev ->
                    onConnectRequested(selectedMode, dev)
                }
            }
        }

        dialogBuilder.show()
    }
}
