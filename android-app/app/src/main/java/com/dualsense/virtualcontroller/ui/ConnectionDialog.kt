package com.dualsense.virtualcontroller.ui

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import com.dualsense.virtualcontroller.R
import com.dualsense.virtualcontroller.bluetooth.ConnectionMode
import com.dualsense.virtualcontroller.bluetooth.ConnectionState
import com.google.android.material.button.MaterialButton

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
            setPadding(dp(2), dp(2), dp(2), dp(4))
        }

        // Status banner at top so user always sees full connection info
        val statusText = when (connectionState) {
            ConnectionState.CONNECTED -> "Status: Conectado ao PC"
            ConnectionState.CONNECTING -> "Status: Conectando..."
            ConnectionState.HID_READY -> "Status: Bluetooth HID pronto"
            ConnectionState.ERROR -> "Status: Erro ao conectar (abra o DualSensePCBridge.exe no PC)"
            ConnectionState.DISCONNECTED -> "Status: Desconectado"
        }
        val statusBanner = TextView(context).apply {
            text = statusText
            setTextColor(
                when (connectionState) {
                    ConnectionState.CONNECTED -> Color.parseColor("#2ECC71")
                    ConnectionState.ERROR -> Color.parseColor("#FF6B7A")
                    ConnectionState.CONNECTING -> Color.parseColor("#F5A623")
                    else -> Color.parseColor("#9FB0CA")
                }
            )
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(dp(10), dp(6), dp(10), dp(6))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1B2230"))
                cornerRadius = dp(8).toFloat()
            }
        }
        root.addView(statusBanner)

        val modeTitle = TextView(context).apply {
            text = "Modo de Conexão com a Steam"
            setTextColor(Color.parseColor("#F3F5FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(0, dp(10), 0, dp(4))
        }
        root.addView(modeTitle)

        var selectedMode = currentMode
        val modeDesc = TextView(context).apply {
            setTextColor(Color.parseColor("#A5B2C9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(4), dp(2), dp(4), dp(8))
        }

        val radioBridge = RadioButton(context).apply {
            id = 1001
            text = context.getString(R.string.mode_steam_bridge)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        }
        val radioHid = RadioButton(context).apply {
            id = 1002
            text = context.getString(R.string.mode_direct_hid)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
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
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(6))
        }
        root.addView(devicesTitle)

        val pairedDevices = try {
            adapter?.bondedDevices?.toList().orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }

        var selectedDevice: BluetoothDevice? = pairedDevices.firstOrNull { it.address == lastDeviceAddress }
            ?: pairedDevices.firstOrNull()

        val deviceBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1A2130"))
                cornerRadius = dp(10).toFloat()
            }
            setPadding(dp(10), dp(6), dp(10), dp(6))
        }

        if (pairedDevices.isEmpty()) {
            deviceBox.addView(TextView(context).apply {
                text = context.getString(R.string.no_paired_devices)
                setTextColor(Color.parseColor("#F5A623"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                setPadding(dp(2), dp(4), dp(2), dp(4))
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
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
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
            deviceBox.addView(deviceGroup)
        }
        root.addView(deviceBox)

        val btSettingsBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.btn_open_bt_settings)
            setTextColor(Color.parseColor("#9CCBFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setOnClickListener {
                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
        }
        val btBtnParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply {
            topMargin = dp(8)
        }
        root.addView(btSettingsBtn, btBtnParams)

        val actions = mutableListOf<LandscapeDialogHelper.ActionButton>()
        actions += LandscapeDialogHelper.ActionButton(
            text = context.getString(R.string.btn_close),
            isPrimary = false
        )
        if (connectionState == ConnectionState.CONNECTED || connectionState == ConnectionState.CONNECTING) {
            actions += LandscapeDialogHelper.ActionButton(
                text = context.getString(R.string.btn_disconnect),
                isDestructive = true,
                onClick = onDisconnectRequested
            )
        }
        if (selectedDevice != null) {
            actions += LandscapeDialogHelper.ActionButton(
                text = context.getString(R.string.btn_connect),
                isPrimary = true,
                onClick = {
                    selectedDevice?.let { dev -> onConnectRequested(selectedMode, dev) }
                }
            )
        }

        LandscapeDialogHelper.show(
            context = context,
            title = context.getString(R.string.conn_dialog_title),
            bodyView = root,
            actions = actions
        )
    }
}
