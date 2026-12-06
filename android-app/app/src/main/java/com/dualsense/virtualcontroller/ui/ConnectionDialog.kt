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
import android.text.InputType
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import com.dualsense.virtualcontroller.R
import com.dualsense.virtualcontroller.bluetooth.ConnectionMode
import com.dualsense.virtualcontroller.bluetooth.ConnectionState
import com.dualsense.virtualcontroller.streaming.DiscoveredPc
import com.dualsense.virtualcontroller.streaming.WifiPcClient
import com.google.android.material.button.MaterialButton
import com.google.android.material.materialswitch.MaterialSwitch

object ConnectionDialog {

    interface Handle {
        fun addDiscoveredWifiPc(pc: DiscoveredPc)
        fun onWifiDiscoveryFinished()
        fun updateStatus(state: ConnectionState, message: String)
        fun dismiss()
    }

    @SuppressLint("MissingPermission")
    fun show(
        context: Context,
        adapter: BluetoothAdapter?,
        currentMode: ConnectionMode,
        connectionState: ConnectionState,
        statusMessage: String,
        lastPcIp: String?,
        lastDeviceAddress: String?,
        streamVideoEnabled: Boolean,
        streamAudioEnabled: Boolean,
        usbInfo: WifiPcClient.UsbTetherInfo?,
        onOpenUsbTetherSettings: () -> Unit,
        onStreamTogglesChanged: (video: Boolean, audio: Boolean) -> Unit,
        onStartWifiScan: () -> Unit,
        onStopWifiScan: () -> Unit,
        onConnectWifi: (ip: String, ctrlPort: Int, vidPort: Int, audPort: Int, hubPort: Int, displayName: String?, isUsb: Boolean) -> Unit,
        onConnectBluetoothRequested: (ConnectionMode, BluetoothDevice) -> Unit,
        onDisconnectRequested: () -> Unit,
        onModeChanged: (ConnectionMode) -> Unit
    ): Handle {
        val density = context.resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        var dialogRef: android.app.Dialog? = null
        val seenPcIps = HashSet<String>()
        var videoOn = streamVideoEnabled
        var audioOn = streamAudioEnabled

        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(2), dp(2), dp(2), dp(4))
        }

        // Pinned Status Banner
        val statusBanner = TextView(context).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1B2230"))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.parseColor("#2E3A52"))
            }
        }
        fun renderStatus(state: ConnectionState, msg: String) {
            statusBanner.text = "Status: $msg"
            statusBanner.setTextColor(
                when (state) {
                    ConnectionState.CONNECTED -> Color.parseColor("#2ECC71")
                    ConnectionState.ERROR -> Color.parseColor("#FF6B7A")
                    ConnectionState.CONNECTING -> Color.parseColor("#F5A623")
                    ConnectionState.HID_READY -> Color.parseColor("#00D4FF")
                    ConnectionState.DISCONNECTED -> Color.parseColor("#9FB0CA")
                }
            )
        }
        renderStatus(connectionState, statusMessage)

        // ================================================================
        // 1. CABO USB OU WI-FI (CONTROL + SCREEN VIDEO + PC AUDIO)
        // ================================================================
        root.addView(TextView(context).apply {
            text = "1. Cabo USB ou Wi-Fi: Controle + Tela e Som do PC (60 FPS)"
            setTextColor(Color.parseColor("#2ECC71"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(0, dp(2), 0, dp(4))
        })

        val usbCard = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor(if (usbInfo != null) "#0E2942" else "#172030"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor(if (usbInfo != null) "#1C88FF" else "#2F3D58"))
            }
        }
        usbCard.addView(TextView(context).apply {
            text = if (usbInfo != null) {
                "Cabo USB detectado (${usbInfo.interfaceName} • ${usbInfo.localIp}) — menor delay e qualidade máxima."
            } else {
                "Quer qualidade máxima e zero delay? Plugue o cabo USB no PC e ative 'Ancoragem USB' (não gasta dados móveis)."
            }
            setTextColor(Color.parseColor(if (usbInfo != null) "#7AD4FF" else "#DCE6F5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })
        val usbBtn = MaterialButton(context).apply {
            text = if (usbInfo != null) "Buscar PC pelo Cabo USB" else "Abrir Config. Ancoragem USB"
            setBackgroundColor(Color.parseColor(if (usbInfo != null) "#0078FF" else "#26354E"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener {
                if (usbInfo != null) {
                    seenPcIps.clear()
                    onStartWifiScan()
                } else {
                    onOpenUsbTetherSettings()
                }
            }
        }
        usbCard.addView(usbBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })
        root.addView(usbCard, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(6)
        })

        val wifiGuide = TextView(context).apply {
            text = "Abra o DualSensePCBridge.exe no PC e conecte pelo Cabo USB ou mesmo Wi-Fi. " +
                "Seu PC aparece automaticamente abaixo ou digite o IP:"
            setTextColor(Color.parseColor("#DCE6F5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#132A1F"))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.parseColor("#1F6E43"))
            }
        }
        root.addView(wifiGuide)

        val videoSwitch = MaterialSwitch(context).apply {
            text = "Receber Tela do PC no Celular (Streaming de Vídeo)"
            isChecked = videoOn
            setTextColor(Color.parseColor("#EDF2FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setOnCheckedChangeListener { _, checked ->
                videoOn = checked
                onStreamTogglesChanged(videoOn, audioOn)
            }
        }
        val audioSwitch = MaterialSwitch(context).apply {
            text = "Receber Áudio dos Jogos no Celular (WASAPI)"
            isChecked = audioOn
            setTextColor(Color.parseColor("#EDF2FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setOnCheckedChangeListener { _, checked ->
                audioOn = checked
                onStreamTogglesChanged(videoOn, audioOn)
            }
        }
        root.addView(videoSwitch)
        root.addView(audioSwitch)

        val wifiScanBtn = MaterialButton(context).apply {
            text = "Procurando PC no Wi-Fi..."
            setBackgroundColor(Color.parseColor("#107C10"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        val wifiList = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#16211C"))
                cornerRadius = dp(10).toFloat()
                setStroke(dp(1), Color.parseColor("#224231"))
            }
            setPadding(dp(8), dp(6), dp(8), dp(6))
        }
        wifiList.addView(TextView(context).apply {
            text = "Buscando DualSensePCBridge na rede Wi-Fi..."
            setTextColor(Color.parseColor("#7BE0A0"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(dp(4), dp(4), dp(4), dp(4))
        })

        wifiScanBtn.setOnClickListener {
            seenPcIps.clear()
            wifiList.removeAllViews()
            wifiList.addView(TextView(context).apply {
                text = "Buscando PC no Wi-Fi..."
                setTextColor(Color.parseColor("#7BE0A0"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(dp(4), dp(4), dp(4), dp(4))
            })
            wifiScanBtn.text = "Procurando PC no Wi-Fi..."
            onStartWifiScan()
        }
        root.addView(wifiScanBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })
        root.addView(wifiList, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })

        // Manual PC IP Row
        val ipRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val ipInput = EditText(context).apply {
            hint = "IP do PC (Ex: 192.168.1.10)"
            setText(lastPcIp ?: "")
            setTextColor(Color.WHITE)
            setHintTextColor(Color.parseColor("#6E7B91"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = GradientDrawable().apply {
                setColor(Color.parseColor("#1D2536"))
                cornerRadius = dp(8).toFloat()
                setStroke(dp(1), Color.parseColor("#384766"))
            }
        }
        val ipBtn = MaterialButton(context).apply {
            text = "Conectar Wi-Fi"
            setBackgroundColor(Color.parseColor("#0078FF"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setOnClickListener {
                onStopWifiScan()
                val ip = ipInput.text?.toString().orEmpty().trim()
                renderStatus(ConnectionState.CONNECTING, "Conectando em $ip...")
                onConnectWifi(ip, 45821, 45822, 45823, 45824, null, usbInfo != null && ip.startsWith(usbInfo.localIp.substringBeforeLast('.')))
            }
        }
        ipRow.addView(ipInput, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1.4f))
        ipRow.addView(ipBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = dp(8)
        })
        root.addView(ipRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(6)
        })

        // ================================================================
        // 2. BLUETOOTH FALLBACK (CONTROLLER ONLY)
        // ================================================================
        root.addView(TextView(context).apply {
            text = "2. Bluetooth (Só Controle — Sem Vídeo)"
            setTextColor(Color.parseColor("#F3F5FA"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            setPadding(0, dp(14), 0, dp(4))
        })

        var selectedBtMode = if (currentMode == ConnectionMode.DIRECT_HID) {
            ConnectionMode.DIRECT_HID
        } else {
            ConnectionMode.PC_BRIDGE_STEAM
        }
        val modeDesc = TextView(context).apply {
            setTextColor(Color.parseColor("#A5B2C9"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(dp(4), dp(2), dp(4), dp(6))
        }
        val radioBridge = RadioButton(context).apply {
            id = 1001
            text = context.getString(R.string.mode_steam_bridge)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        val radioHid = RadioButton(context).apply {
            id = 1002
            text = context.getString(R.string.mode_direct_hid)
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
        }
        fun updateBtDesc() {
            modeDesc.text = if (selectedBtMode == ConnectionMode.PC_BRIDGE_STEAM) {
                context.getString(R.string.mode_steam_bridge_desc)
            } else {
                context.getString(R.string.mode_direct_hid_desc)
            }
        }
        val modeGroup = RadioGroup(context).apply {
            orientation = RadioGroup.VERTICAL
            addView(radioBridge)
            addView(radioHid)
            check(if (selectedBtMode == ConnectionMode.PC_BRIDGE_STEAM) radioBridge.id else radioHid.id)
            setOnCheckedChangeListener { _, checkedId ->
                selectedBtMode = if (checkedId == radioBridge.id) {
                    ConnectionMode.PC_BRIDGE_STEAM
                } else {
                    ConnectionMode.DIRECT_HID
                }
                onModeChanged(selectedBtMode)
                updateBtDesc()
            }
        }
        updateBtDesc()
        root.addView(modeGroup)
        root.addView(modeDesc)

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
                text = "Se preferir Bluetooth, clique em 'Abrir Config. Bluetooth' abaixo para parear com o Windows."
                setTextColor(Color.parseColor("#8E9CB3"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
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
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setPadding(dp(4), dp(3), dp(4), dp(3))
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

        val btActionRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val btSettingsBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = context.getString(R.string.btn_open_bt_settings)
            setTextColor(Color.parseColor("#9CCBFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setOnClickListener {
                context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
            }
        }
        btActionRow.addView(btSettingsBtn)
        if (selectedDevice != null) {
            val btConnectBtn = MaterialButton(context, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Conectar Bluetooth"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setOnClickListener {
                    onStopWifiScan()
                    selectedDevice?.let { dev -> onConnectBluetoothRequested(selectedBtMode, dev) }
                }
            }
            btActionRow.addView(btConnectBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                marginStart = dp(8)
            })
        }
        root.addView(btActionRow, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })

        val actions = mutableListOf<LandscapeDialogHelper.ActionButton>()
        actions += LandscapeDialogHelper.ActionButton(
            text = context.getString(R.string.btn_close),
            isPrimary = false,
            onClick = { onStopWifiScan() }
        )
        if (connectionState == ConnectionState.CONNECTED || connectionState == ConnectionState.CONNECTING) {
            actions += LandscapeDialogHelper.ActionButton(
                text = context.getString(R.string.btn_disconnect),
                isDestructive = true,
                onClick = {
                    onStopWifiScan()
                    onDisconnectRequested()
                }
            )
        }

        dialogRef = LandscapeDialogHelper.show(
            context = context,
            title = "Conectar ao PC (Cabo USB, Wi-Fi ou Bluetooth)",
            bodyView = root,
            actions = actions,
            headerView = statusBanner
        )
        dialogRef?.setOnDismissListener { onStopWifiScan() }

        return object : Handle {
            override fun addDiscoveredWifiPc(pc: DiscoveredPc) {
                if (!seenPcIps.add(pc.ip)) return
                if (seenPcIps.size == 1) {
                    wifiList.removeAllViews()
                }
                val itemBtn = MaterialButton(context).apply {
                    text = if (pc.isUsb) {
                        "Conectar via CABO USB: ${pc.name} (${pc.ip})"
                    } else {
                        "Conectar via Wi-Fi: ${pc.name} (${pc.ip})"
                    }
                    setBackgroundColor(Color.parseColor(if (pc.isUsb) "#0078FF" else "#185E37"))
                    setTextColor(Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
                    setOnClickListener {
                        onStopWifiScan()
                        ipInput.setText(pc.ip)
                        val modeLabel = if (pc.isUsb) "Cabo USB" else "Wi-Fi"
                        renderStatus(ConnectionState.CONNECTING, "Conectando $modeLabel em ${pc.name}...")
                        onConnectWifi(pc.ip, pc.controlPort, pc.videoPort, pc.audioPort, pc.hubPort, pc.name, pc.isUsb)
                    }
                }
                val lp = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(4)
                }
                if (pc.isUsb) {
                    wifiList.addView(itemBtn, 0, lp)
                } else {
                    wifiList.addView(itemBtn, lp)
                }
            }

            override fun onWifiDiscoveryFinished() {
                wifiScanBtn.text = "Procurar PC no Wi-Fi Novamente"
                if (seenPcIps.isEmpty()) {
                    wifiList.removeAllViews()
                    wifiList.addView(TextView(context).apply {
                        text = "Nenhum PC encontrado automaticamente. Veja o IP na janela do DualSensePCBridge.exe e digite abaixo."
                        setTextColor(Color.parseColor("#F5A623"))
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        setPadding(dp(4), dp(4), dp(4), dp(4))
                    })
                }
            }

            override fun updateStatus(state: ConnectionState, message: String) {
                renderStatus(state, message)
            }

            override fun dismiss() {
                dialogRef?.dismiss()
            }
        }
    }
}
