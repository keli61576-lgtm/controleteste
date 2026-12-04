package com.dualsense.virtualcontroller

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.dualsense.virtualcontroller.bluetooth.BluetoothTransport
import com.dualsense.virtualcontroller.bluetooth.BluetoothTransportListener
import com.dualsense.virtualcontroller.bluetooth.ConnectionMode
import com.dualsense.virtualcontroller.bluetooth.ConnectionState
import com.dualsense.virtualcontroller.bluetooth.HidGamepadManager
import com.dualsense.virtualcontroller.bluetooth.RfcommBridgeClient
import com.dualsense.virtualcontroller.haptics.HapticEngine
import com.dualsense.virtualcontroller.model.ControllerSettings
import com.dualsense.virtualcontroller.model.ControllerState
import com.dualsense.virtualcontroller.model.FeedbackPacket
import com.dualsense.virtualcontroller.ui.ConnectionDialog
import com.dualsense.virtualcontroller.ui.DualSenseControllerView
import com.dualsense.virtualcontroller.ui.SettingsDialog

class MainActivity : AppCompatActivity(),
    DualSenseControllerView.Listener,
    BluetoothTransportListener {

    companion object {
        private const val PREFS_NAME = "dualsense_prefs"
        private const val KEY_MODE = "conn_mode"
        private const val KEY_LAST_DEVICE = "last_device"
        private const val KEY_TACTILE = "tactile_haptics"
        private const val KEY_RUMBLE = "game_rumble"
        private const val KEY_ADAPTIVE = "adaptive_triggers"
        private const val KEY_SLIDE_TRIGGERS = "slide_triggers"
        private const val KEY_L3R3_BTNS = "l3r3_btns"
        private const val KEY_DOUBLE_TAP_L3R3 = "double_tap_l3r3"
        private const val KEY_HAPTIC_STRENGTH = "haptic_strength"
        private const val KEY_STICK_CURVE = "stick_curve"
        private const val KEY_STICK_DEADZONE = "stick_deadzone"
    }

    private lateinit var controllerView: DualSenseControllerView
    private lateinit var hapticEngine: HapticEngine

    private var bluetoothAdapter: BluetoothAdapter? = null
    private lateinit var rfcommClient: RfcommBridgeClient
    private lateinit var hidManager: HidGamepadManager
    private var activeTransport: BluetoothTransport? = null

    private var connectionMode: ConnectionMode = ConnectionMode.PC_BRIDGE_STEAM
    private var connectionState: ConnectionState = ConnectionState.DISCONNECTED
    private var lastDeviceAddress: String? = null
    private var pendingDialogOpen = false

    private val btPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.all { it }
        if (granted) {
            if (connectionMode == ConnectionMode.DIRECT_HID) {
                hidManager.initializeProxy()
            }
            if (pendingDialogOpen) {
                pendingDialogOpen = false
                openConnectionDialog()
            }
        } else {
            pendingDialogOpen = false
            Toast.makeText(this, R.string.permission_bt_required, Toast.LENGTH_LONG).show()
        }
    }

    private val enableBtLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        if (bluetoothAdapter?.isEnabled == true && pendingDialogOpen) {
            pendingDialogOpen = false
            openConnectionDialog()
        }
    }

    @SuppressLint("SourceLockedOrientationActivity")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // Force landscape mode at all times ("celular deitado")
        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableImmersiveFullscreen()

        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bluetoothAdapter = btManager?.adapter

        hapticEngine = HapticEngine(this)
        rfcommClient = RfcommBridgeClient(bluetoothAdapter, this)
        hidManager = HidGamepadManager(this, bluetoothAdapter, this)

        controllerView = DualSenseControllerView(this).apply {
            listener = this@MainActivity
            hapticEngine = this@MainActivity.hapticEngine
        }
        setContentView(controllerView)

        loadPreferences()
        if (hasBluetoothPermissions() && connectionMode == ConnectionMode.DIRECT_HID) {
            hidManager.initializeProxy()
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enableImmersiveFullscreen()
        }
    }

    override fun onPause() {
        super.onPause()
        controllerView.resetAllInputs()
        hapticEngine.stopRumble()
    }

    override fun onDestroy() {
        super.onDestroy()
        rfcommClient.disconnect()
        hidManager.release()
        hapticEngine.stopRumble()
    }

    private fun enableImmersiveFullscreen() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        val controller = WindowInsetsControllerCompat(window, window.decorView)
        controller.systemBarsBehavior =
            WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onControllerStateChanged(state: ControllerState) {
        activeTransport?.sendState(state)
    }

    override fun onBluetoothButtonClicked() {
        if (!hasBluetoothPermissions()) {
            pendingDialogOpen = true
            requestBluetoothPermissions()
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null) {
            Toast.makeText(this, "Bluetooth não disponível neste dispositivo.", Toast.LENGTH_LONG).show()
            return
        }
        if (!adapter.isEnabled) {
            pendingDialogOpen = true
            @SuppressLint("MissingPermission")
            val intent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            enableBtLauncher.launch(intent)
            return
        }
        openConnectionDialog()
    }

    override fun onSettingsButtonClicked() {
        SettingsDialog.show(
            context = this,
            current = hapticEngine.settings,
            onTestHaptics = { hapticEngine.playDualSenseDemo() },
            onSaved = { updated ->
                applySettings(updated)
                saveSettings(updated)
            }
        )
    }

    private fun openConnectionDialog() {
        ConnectionDialog.show(
            context = this,
            adapter = bluetoothAdapter,
            currentMode = connectionMode,
            connectionState = connectionState,
            lastDeviceAddress = lastDeviceAddress,
            onConnectRequested = { mode, device ->
                connectToDevice(mode, device)
            },
            onDisconnectRequested = {
                activeTransport?.disconnect()
                hapticEngine.stopRumble()
            },
            onModeChanged = { newMode ->
                connectionMode = newMode
                saveMode(newMode)
                if (newMode == ConnectionMode.DIRECT_HID && hasBluetoothPermissions()) {
                    hidManager.initializeProxy()
                }
            }
        )
    }

    private fun connectToDevice(mode: ConnectionMode, device: BluetoothDevice) {
        connectionMode = mode
        lastDeviceAddress = device.address
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putString(KEY_MODE, mode.name)
            .putString(KEY_LAST_DEVICE, device.address)
            .apply()

        activeTransport?.disconnect()
        activeTransport = when (mode) {
            ConnectionMode.PC_BRIDGE_STEAM -> rfcommClient
            ConnectionMode.DIRECT_HID -> hidManager
        }
        activeTransport?.connect(device)
    }

    override fun onStateChanged(state: ConnectionState, message: String) {
        runOnUiThread {
            connectionState = state
            controllerView.setConnectionStatus(state, message)
            if (state == ConnectionState.DISCONNECTED || state == ConnectionState.ERROR) {
                hapticEngine.stopRumble()
            }
        }
    }

    override fun onFeedbackReceived(feedback: FeedbackPacket) {
        hapticEngine.updateGameRumble(feedback.largeMotor, feedback.smallMotor)
        runOnUiThread {
            controllerView.setLightbarColor(feedback.ledR, feedback.ledG, feedback.ledB)
        }
    }

    override fun onLog(message: String) {
        // Optional hook for diagnostics
    }

    private fun hasBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun requestBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            btPermissionLauncher.launch(
                arrayOf(
                    Manifest.permission.BLUETOOTH_CONNECT,
                    Manifest.permission.BLUETOOTH_SCAN
                )
            )
        }
    }

    private fun applySettings(settings: ControllerSettings) {
        hapticEngine.settings = settings
        controllerView.settings = settings
    }

    private fun loadPreferences() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val modeName = prefs.getString(KEY_MODE, ConnectionMode.PC_BRIDGE_STEAM.name)
        connectionMode = runCatching { ConnectionMode.valueOf(modeName ?: "") }
            .getOrDefault(ConnectionMode.PC_BRIDGE_STEAM)
        lastDeviceAddress = prefs.getString(KEY_LAST_DEVICE, null)

        val loaded = ControllerSettings(
            tactileHapticsEnabled = prefs.getBoolean(KEY_TACTILE, true),
            gameRumbleEnabled = prefs.getBoolean(KEY_RUMBLE, true),
            adaptiveTriggersEnabled = prefs.getBoolean(KEY_ADAPTIVE, true),
            analogSlideTriggers = prefs.getBoolean(KEY_SLIDE_TRIGGERS, true),
            showDedicatedL3R3 = prefs.getBoolean(KEY_L3R3_BTNS, true),
            doubleTapL3R3 = prefs.getBoolean(KEY_DOUBLE_TAP_L3R3, true),
            hapticStrength = prefs.getFloat(KEY_HAPTIC_STRENGTH, 0.85f),
            stickCurveExponent = prefs.getFloat(KEY_STICK_CURVE, 1.45f),
            stickDeadzone = prefs.getFloat(KEY_STICK_DEADZONE, 0.06f)
        )
        applySettings(loaded)
    }

    private fun saveMode(mode: ConnectionMode) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putString(KEY_MODE, mode.name)
            .apply()
    }

    private fun saveSettings(s: ControllerSettings) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putBoolean(KEY_TACTILE, s.tactileHapticsEnabled)
            .putBoolean(KEY_RUMBLE, s.gameRumbleEnabled)
            .putBoolean(KEY_ADAPTIVE, s.adaptiveTriggersEnabled)
            .putBoolean(KEY_SLIDE_TRIGGERS, s.analogSlideTriggers)
            .putBoolean(KEY_L3R3_BTNS, s.showDedicatedL3R3)
            .putBoolean(KEY_DOUBLE_TAP_L3R3, s.doubleTapL3R3)
            .putFloat(KEY_HAPTIC_STRENGTH, s.hapticStrength)
            .putFloat(KEY_STICK_CURVE, s.stickCurveExponent)
            .putFloat(KEY_STICK_DEADZONE, s.stickDeadzone)
            .apply()
    }
}
