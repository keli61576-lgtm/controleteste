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
import android.view.Surface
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
import com.dualsense.virtualcontroller.model.ButtonMapping
import com.dualsense.virtualcontroller.model.ControllerSettings
import com.dualsense.virtualcontroller.model.ControllerState
import com.dualsense.virtualcontroller.model.DualSenseTheme
import com.dualsense.virtualcontroller.model.FeedbackPacket
import com.dualsense.virtualcontroller.model.GyroMode
import com.dualsense.virtualcontroller.model.LayoutConfig
import com.dualsense.virtualcontroller.sensors.GyroController
import com.dualsense.virtualcontroller.ui.ConnectionDialog
import com.dualsense.virtualcontroller.ui.DualSenseControllerView
import com.dualsense.virtualcontroller.ui.RemapDialog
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
        private const val KEY_THEME = "theme"
        private const val KEY_GYRO_ENABLED = "gyro_enabled"
        private const val KEY_GYRO_MODE = "gyro_mode"
        private const val KEY_GYRO_SENS = "gyro_sens"
        private const val KEY_GYRO_INVERT_Y = "gyro_invert_y"
        private const val KEY_LAYOUT_CONFIG = "layout_config"
        private const val KEY_BUTTON_MAPPING = "button_mapping"
    }

    private lateinit var controllerView: DualSenseControllerView
    private lateinit var hapticEngine: HapticEngine
    private lateinit var gyroController: GyroController

    private var bluetoothAdapter: BluetoothAdapter? = null
    private lateinit var rfcommClient: RfcommBridgeClient
    private lateinit var hidManager: HidGamepadManager
    private var activeTransport: BluetoothTransport? = null

    private var connectionMode: ConnectionMode = ConnectionMode.PC_BRIDGE_STEAM
    private var connectionState: ConnectionState = ConnectionState.DISCONNECTED
    private var lastDeviceAddress: String? = null
    private var pendingDialogOpen = false

    private var buttonMapping: ButtonMapping = ButtonMapping()
    private val latestTouchState = ControllerState()
    private val mappedOutputState = ControllerState()

    @Volatile
    private var gyroX = 0f

    @Volatile
    private var gyroY = 0f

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

        requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableImmersiveFullscreen()

        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        bluetoothAdapter = btManager?.adapter

        hapticEngine = HapticEngine(this)
        rfcommClient = RfcommBridgeClient(bluetoothAdapter, this)
        hidManager = HidGamepadManager(this, bluetoothAdapter, this)

        gyroController = GyroController(
            context = this,
            rotationProvider = { getDisplayRotationSafe() },
            onGyroOutput = { gx, gy ->
                gyroX = gx
                gyroY = gy
                dispatchCombinedState()
            }
        )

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

    @Suppress("DEPRECATION")
    private fun getDisplayRotationSafe(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            display?.rotation ?: Surface.ROTATION_90
        } else {
            windowManager.defaultDisplay?.rotation ?: Surface.ROTATION_90
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            enableImmersiveFullscreen()
        }
    }

    override fun onResume() {
        super.onResume()
        if (hapticEngine.settings.gyroEnabled && gyroController.isAvailable) {
            gyroController.start()
        }
    }

    override fun onPause() {
        super.onPause()
        gyroController.stop()
        gyroX = 0f
        gyroY = 0f
        controllerView.resetAllInputs()
        hapticEngine.stopRumble()
    }

    override fun onDestroy() {
        super.onDestroy()
        gyroController.stop()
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
        synchronized(latestTouchState) {
            latestTouchState.copyFrom(state)
        }
        dispatchCombinedState()
    }

    private fun dispatchCombinedState() {
        val transport = activeTransport ?: return
        val settings = hapticEngine.settings
        synchronized(latestTouchState) {
            buttonMapping.applyTo(latestTouchState, mappedOutputState)
        }

        if (settings.gyroEnabled && gyroController.isAvailable) {
            val gx = gyroX
            val gy = gyroY
            when (settings.gyroMode) {
                GyroMode.RIGHT_STICK_ALWAYS -> {
                    mappedOutputState.rx = (mappedOutputState.rx + gx).coerceIn(-1f, 1f)
                    mappedOutputState.ry = (mappedOutputState.ry + gy).coerceIn(-1f, 1f)
                }
                GyroMode.RIGHT_STICK_ON_L2 -> {
                    if (mappedOutputState.l2 > 0.20f) {
                        mappedOutputState.rx = (mappedOutputState.rx + gx).coerceIn(-1f, 1f)
                        mappedOutputState.ry = (mappedOutputState.ry + gy).coerceIn(-1f, 1f)
                    }
                }
                GyroMode.LEFT_STICK_STEERING -> {
                    mappedOutputState.lx = (mappedOutputState.lx + gx).coerceIn(-1f, 1f)
                }
            }
        }

        transport.sendState(mappedOutputState)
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
            gyroAvailable = gyroController.isAvailable,
            onTestHaptics = { hapticEngine.playDualSenseDemo() },
            onEditLayout = {
                controllerView.isEditMode = true
                Toast.makeText(
                    this,
                    "Arraste os botões na tela, ajuste o tamanho e toque em Salvar.",
                    Toast.LENGTH_SHORT
                ).show()
            },
            onOpenRemap = { onRemapRequested() },
            onSaved = { updated ->
                applySettings(updated)
                saveSettings(updated)
            }
        )
    }

    override fun onEditLayoutClicked() {
        val next = !controllerView.isEditMode
        controllerView.isEditMode = next
        if (next) {
            Toast.makeText(
                this,
                "Modo Edição: arraste qualquer controle e use − / + para redimensionar.",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    override fun onLayoutSaved(config: LayoutConfig) {
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putString(KEY_LAYOUT_CONFIG, config.serialize())
            .apply()
        Toast.makeText(this, "Layout salvo!", Toast.LENGTH_SHORT).show()
    }

    override fun onRemapRequested() {
        RemapDialog.show(
            context = this,
            currentMapping = buttonMapping,
            onSaved = { updated ->
                buttonMapping = updated
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putString(KEY_BUTTON_MAPPING, updated.serialize())
                    .apply()
                Toast.makeText(this, "Mapeamento salvo!", Toast.LENGTH_SHORT).show()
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
            onConnectRequested = { mode, device -> connectToDevice(mode, device) },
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

    override fun onLog(message: String) = Unit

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
        gyroController.sensitivity = settings.gyroSensitivity
        gyroController.invertY = settings.gyroInvertY
        if (settings.gyroEnabled && gyroController.isAvailable) {
            gyroController.start()
        } else {
            gyroController.stop()
            gyroX = 0f
            gyroY = 0f
        }
    }

    private fun loadPreferences() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val modeName = prefs.getString(KEY_MODE, ConnectionMode.PC_BRIDGE_STEAM.name)
        connectionMode = runCatching { ConnectionMode.valueOf(modeName ?: "") }
            .getOrDefault(ConnectionMode.PC_BRIDGE_STEAM)
        lastDeviceAddress = prefs.getString(KEY_LAST_DEVICE, null)

        val themeName = prefs.getString(KEY_THEME, DualSenseTheme.CLASSIC_WHITE.name)
        val theme = runCatching { DualSenseTheme.valueOf(themeName ?: "") }
            .getOrDefault(DualSenseTheme.CLASSIC_WHITE)

        val gyroModeName = prefs.getString(KEY_GYRO_MODE, GyroMode.RIGHT_STICK_ON_L2.name)
        val gyroMode = runCatching { GyroMode.valueOf(gyroModeName ?: "") }
            .getOrDefault(GyroMode.RIGHT_STICK_ON_L2)

        controllerView.layoutConfig = LayoutConfig.deserialize(prefs.getString(KEY_LAYOUT_CONFIG, null))
        buttonMapping = ButtonMapping.deserialize(prefs.getString(KEY_BUTTON_MAPPING, null))

        val loaded = ControllerSettings(
            tactileHapticsEnabled = prefs.getBoolean(KEY_TACTILE, true),
            gameRumbleEnabled = prefs.getBoolean(KEY_RUMBLE, true),
            adaptiveTriggersEnabled = prefs.getBoolean(KEY_ADAPTIVE, true),
            analogSlideTriggers = prefs.getBoolean(KEY_SLIDE_TRIGGERS, true),
            showDedicatedL3R3 = prefs.getBoolean(KEY_L3R3_BTNS, true),
            doubleTapL3R3 = prefs.getBoolean(KEY_DOUBLE_TAP_L3R3, true),
            hapticStrength = prefs.getFloat(KEY_HAPTIC_STRENGTH, 0.85f),
            stickCurveExponent = prefs.getFloat(KEY_STICK_CURVE, 1.45f),
            stickDeadzone = prefs.getFloat(KEY_STICK_DEADZONE, 0.06f),
            theme = theme,
            gyroEnabled = prefs.getBoolean(KEY_GYRO_ENABLED, false),
            gyroMode = gyroMode,
            gyroSensitivity = prefs.getFloat(KEY_GYRO_SENS, 1.4f),
            gyroInvertY = prefs.getBoolean(KEY_GYRO_INVERT_Y, false)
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
            .putString(KEY_THEME, s.theme.name)
            .putBoolean(KEY_GYRO_ENABLED, s.gyroEnabled)
            .putString(KEY_GYRO_MODE, s.gyroMode.name)
            .putFloat(KEY_GYRO_SENS, s.gyroSensitivity)
            .putBoolean(KEY_GYRO_INVERT_Y, s.gyroInvertY)
            .apply()
    }
}
