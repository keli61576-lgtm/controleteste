package com.dualsense.virtualcontroller

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.Surface
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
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
import com.dualsense.virtualcontroller.hub.HubApiClient
import com.dualsense.virtualcontroller.hub.Ps5HubView
import com.dualsense.virtualcontroller.model.ButtonMapping
import com.dualsense.virtualcontroller.model.ControllerSettings
import com.dualsense.virtualcontroller.model.ControllerState
import com.dualsense.virtualcontroller.model.DualSenseTheme
import com.dualsense.virtualcontroller.model.FeedbackPacket
import com.dualsense.virtualcontroller.model.GyroMode
import com.dualsense.virtualcontroller.model.LayoutConfig
import com.dualsense.virtualcontroller.sensors.GyroController
import com.dualsense.virtualcontroller.sensors.TiltSteeringController
import com.dualsense.virtualcontroller.streaming.AudioStreamPlayer
import com.dualsense.virtualcontroller.streaming.VideoStreamPlayer
import com.dualsense.virtualcontroller.streaming.WifiPcClient
import com.dualsense.virtualcontroller.ui.ConnectionDialog
import com.dualsense.virtualcontroller.ui.DualSenseControllerView
import com.dualsense.virtualcontroller.ui.RemapDialog
import com.dualsense.virtualcontroller.ui.SettingsDialog
import kotlin.math.min

class MainActivity : AppCompatActivity(),
    DualSenseControllerView.Listener,
    BluetoothTransportListener,
    VideoStreamPlayer.Listener,
    Ps5HubView.Listener {

    private enum class AppScreen {
        HUB,
        CONTROLLER_PLAY
    }

    companion object {
        private const val PREFS_NAME = "dualsense_prefs"
        private const val KEY_MODE = "conn_mode"
        private const val KEY_LAST_DEVICE = "last_device"
        private const val KEY_LAST_PC_IP = "last_pc_ip"
        private const val KEY_STREAM_VIDEO = "stream_video"
        private const val KEY_STREAM_AUDIO = "stream_audio"
        private const val KEY_OVERLAY_OPACITY = "overlay_opacity"
        private const val KEY_VIDEO_STRETCH = "video_stretch"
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
        private const val KEY_BLIND_TOUCH_HAPTICS = "blind_touch_haptics"
        private const val KEY_MAGNETIC_HITBOXES = "magnetic_hitboxes"
        private const val KEY_VOLUME_TRIGGERS = "volume_triggers"
        private const val KEY_TILT_LEFT_STICK = "tilt_left_stick"
        private const val KEY_TILT_RIGHT_STICK = "tilt_right_stick"
        private const val KEY_TILT_SENS = "tilt_sensitivity"
    }

    private lateinit var rootFrame: FrameLayout
    private lateinit var videoSurfaceView: SurfaceView
    private lateinit var controllerView: DualSenseControllerView
    private lateinit var ps5HubView: Ps5HubView
    private lateinit var hapticEngine: HapticEngine
    private lateinit var gyroController: GyroController
    private lateinit var tiltSteeringController: TiltSteeringController

    private var bluetoothAdapter: BluetoothAdapter? = null
    private lateinit var rfcommClient: RfcommBridgeClient
    private lateinit var hidManager: HidGamepadManager
    private lateinit var wifiPcClient: WifiPcClient
    private lateinit var videoStreamPlayer: VideoStreamPlayer
    private lateinit var audioStreamPlayer: AudioStreamPlayer
    private lateinit var hubApiClient: HubApiClient
    private var activeTransport: BluetoothTransport? = null

    private val uiHandler = Handler(Looper.getMainLooper())
    private var currentScreen: AppScreen = AppScreen.HUB
    private var connectionMode: ConnectionMode = ConnectionMode.WIFI_STREAM_PC
    private var connectionState: ConnectionState = ConnectionState.DISCONNECTED
    private var statusMessage: String = "Desconectado"
    private var lastDeviceAddress: String? = null
    private var lastPcIp: String? = null
    private var activePcIp: String? = null
    private var activeControlPort: Int = WifiPcClient.DEFAULT_CONTROL_PORT
    private var activeVideoPort: Int = WifiPcClient.DEFAULT_VIDEO_PORT
    private var activeAudioPort: Int = WifiPcClient.DEFAULT_AUDIO_PORT
    private var activeHubPort: Int = WifiPcClient.DEFAULT_HUB_PORT
    private var activeIsUsb: Boolean = false
    private var streamVideoEnabled: Boolean = true
    private var streamAudioEnabled: Boolean = true
    private var surfaceReady: Boolean = false
    private var videoWidth: Int = 1280
    private var videoHeight: Int = 720
    private var pendingBtAction: (() -> Unit)? = null
    private var connectionDialogHandle: ConnectionDialog.Handle? = null

    private var buttonMapping: ButtonMapping = ButtonMapping()
    private val latestTouchState = ControllerState()
    private val combinedTouchState = ControllerState()
    private val mappedOutputState = ControllerState()
    private val dispatchLock = Any()

    @Volatile
    private var volumeL2Pressed = false

    @Volatile
    private var volumeR2Pressed = false

    @Volatile
    private var gyroX = 0f

    @Volatile
    private var gyroY = 0f

    @Volatile
    private var tiltX = 0f

    private val btPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val granted = results.values.all { it }
        if (granted) {
            if (connectionMode == ConnectionMode.DIRECT_HID) {
                hidManager.initializeProxy()
            }
            val action = pendingBtAction
            pendingBtAction = null
            if (action != null) {
                ensureBluetoothEnabledAndRun(action)
            }
        } else {
            pendingBtAction = null
            Toast.makeText(this, R.string.permission_bt_required, Toast.LENGTH_LONG).show()
        }
    }

    private val enableBtLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val action = pendingBtAction
        pendingBtAction = null
        if (bluetoothAdapter?.isEnabled == true && action != null) {
            action()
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
        wifiPcClient = WifiPcClient(this, this)
        videoStreamPlayer = VideoStreamPlayer(this)
        audioStreamPlayer = AudioStreamPlayer()
        hubApiClient = HubApiClient()

        gyroController = GyroController(
            context = this,
            rotationProvider = { getDisplayRotationSafe() },
            onGyroOutput = { gx, gy ->
                gyroX = gx
                gyroY = gy
                dispatchCombinedState()
            }
        )
        tiltSteeringController = TiltSteeringController(
            context = this,
            rotationProvider = { getDisplayRotationSafe() },
            onTiltOutput = { tx ->
                tiltX = tx
                val s = hapticEngine.settings
                controllerView.setExternalStickTilt(
                    if (s.tiltLeftStickEnabled) tx else 0f,
                    if (s.tiltRightStickEnabled) tx else 0f
                )
                dispatchCombinedState()
            }
        )

        rootFrame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
        }
        videoSurfaceView = SurfaceView(this).apply {
            visibility = View.GONE
            holder.addCallback(object : SurfaceHolder.Callback {
                override fun surfaceCreated(holder: SurfaceHolder) {
                    surfaceReady = true
                    if (currentScreen == AppScreen.CONTROLLER_PLAY &&
                        connectionMode == ConnectionMode.WIFI_STREAM_PC &&
                        connectionState == ConnectionState.CONNECTED &&
                        streamVideoEnabled &&
                        !activePcIp.isNullOrBlank()
                    ) {
                        videoStreamPlayer.start(activePcIp!!, activeVideoPort, holder.surface)
                    }
                }

                override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) {
                    if (surfaceReady) {
                        videoStreamPlayer.updateSurface(holder.surface)
                    }
                }

                override fun surfaceDestroyed(holder: SurfaceHolder) {
                    surfaceReady = false
                    videoStreamPlayer.stop()
                }
            })
        }
        rootFrame.addView(
            videoSurfaceView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT,
                Gravity.CENTER
            )
        )
        rootFrame.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            updateVideoSurfaceBounds()
        }

        controllerView = DualSenseControllerView(this).apply {
            listener = this@MainActivity
            hapticEngine = this@MainActivity.hapticEngine
            setBackgroundColor(Color.TRANSPARENT)
        }
        rootFrame.addView(
            controllerView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )

        ps5HubView = Ps5HubView(this).apply {
            listener = this@MainActivity
        }
        rootFrame.addView(
            ps5HubView,
            FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        )
        setContentView(rootFrame)

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (currentScreen == AppScreen.CONTROLLER_PLAY) {
                    onHubButtonClicked()
                } else {
                    finish()
                }
            }
        })

        loadPreferences()
        if (hasBluetoothPermissions() && connectionMode == ConnectionMode.DIRECT_HID) {
            hidManager.initializeProxy()
        }

        if (!lastPcIp.isNullOrBlank()) {
            activePcIp = lastPcIp
            ps5HubView.setConnectionInfo(lastPcIp, activeHubPort, null, connectionState, statusMessage)
            refreshHubLibrary()
        }
        autoDiscoverPcForHub()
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
        val st = hapticEngine.settings
        if ((st.tiltLeftStickEnabled || st.tiltRightStickEnabled) && tiltSteeringController.isAvailable) {
            tiltSteeringController.start()
        }
        if (currentScreen == AppScreen.CONTROLLER_PLAY &&
            connectionMode == ConnectionMode.WIFI_STREAM_PC &&
            connectionState == ConnectionState.CONNECTED &&
            !activePcIp.isNullOrBlank()
        ) {
            startMediaStreamsIfNeeded()
        } else if (currentScreen == AppScreen.HUB && !activePcIp.isNullOrBlank()) {
            refreshHubLibrary()
        }
    }

    override fun onPause() {
        super.onPause()
        gyroController.stop()
        gyroX = 0f
        gyroY = 0f
        tiltSteeringController.stop()
        tiltX = 0f
        controllerView.setExternalStickTilt(0f, 0f)
        volumeL2Pressed = false
        volumeR2Pressed = false
        controllerView.resetAllInputs()
        hapticEngine.stopRumble()
        videoStreamPlayer.stop()
        audioStreamPlayer.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        uiHandler.removeCallbacksAndMessages(null)
        gyroController.stop()
        tiltSteeringController.stop()
        wifiPcClient.stopDiscovery()
        wifiPcClient.disconnect()
        videoStreamPlayer.stop()
        audioStreamPlayer.stop()
        hubApiClient.shutdown()
        ps5HubView.destroyWebView()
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

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (currentScreen == AppScreen.CONTROLLER_PLAY &&
            !controllerView.isEditMode &&
            hapticEngine.settings.volumeButtonsAsTriggers &&
            (event.keyCode == KeyEvent.KEYCODE_VOLUME_UP || event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN)
        ) {
            val isR2 = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (event.repeatCount == 0) {
                    if (isR2 && !volumeR2Pressed) {
                        volumeR2Pressed = true
                        controllerView.setHardwareTriggerState(isLeft = false, pressed = true)
                        hapticEngine.onAdaptiveTriggerStep(3, isPressing = true)
                        dispatchCombinedState()
                    } else if (!isR2 && !volumeL2Pressed) {
                        volumeL2Pressed = true
                        controllerView.setHardwareTriggerState(isLeft = true, pressed = true)
                        hapticEngine.onAdaptiveTriggerStep(3, isPressing = true)
                        dispatchCombinedState()
                    }
                }
            } else if (event.action == KeyEvent.ACTION_UP) {
                if (isR2 && volumeR2Pressed) {
                    volumeR2Pressed = false
                    controllerView.setHardwareTriggerState(isLeft = false, pressed = false)
                    hapticEngine.onBumperRelease()
                    dispatchCombinedState()
                } else if (!isR2 && volumeL2Pressed) {
                    volumeL2Pressed = false
                    controllerView.setHardwareTriggerState(isLeft = true, pressed = false)
                    hapticEngine.onBumperRelease()
                    dispatchCombinedState()
                }
            }
            // Swallow all Volume+/Volume- events during gameplay so Android never changes phone volume
            return true
        }
        return super.dispatchKeyEvent(event)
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
        synchronized(dispatchLock) {
            synchronized(latestTouchState) {
                combinedTouchState.copyFrom(latestTouchState)
            }
            if (settings.volumeButtonsAsTriggers) {
                if (volumeL2Pressed) combinedTouchState.l2 = 1f
                if (volumeR2Pressed) combinedTouchState.r2 = 1f
            }
            buttonMapping.applyTo(combinedTouchState, mappedOutputState)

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

            if (settings.tiltLeftStickEnabled && tiltSteeringController.isAvailable) {
                mappedOutputState.lx = (mappedOutputState.lx + tiltX).coerceIn(-1f, 1f)
            }
            if (settings.tiltRightStickEnabled && tiltSteeringController.isAvailable) {
                mappedOutputState.rx = (mappedOutputState.rx + tiltX).coerceIn(-1f, 1f)
            }

            transport.sendState(mappedOutputState)
        }
    }

    override fun onHubButtonClicked() {
        val ip = activePcIp
        val options = if (!ip.isNullOrBlank()) {
            arrayOf(
                "Voltar ao Hub PS5 (Manter jogo aberto no PC)",
                "Fechar jogo no PC e voltar ao Hub PS5",
                "Continuar jogando"
            )
        } else {
            arrayOf(
                "Voltar ao Hub PS5",
                "Continuar jogando"
            )
        }

        AlertDialog.Builder(this)
            .setTitle("Hub PlayStation")
            .setItems(options) { _, idx ->
                if (!ip.isNullOrBlank()) {
                    when (idx) {
                        0 -> returnToHub(stopRunningGame = false)
                        1 -> returnToHub(stopRunningGame = true)
                    }
                } else if (idx == 0) {
                    returnToHub(stopRunningGame = false)
                }
            }
            .show()
    }

    override fun onBluetoothButtonClicked() {
        openConnectionDialog()
    }

    private fun ensureBluetoothEnabledAndRun(action: () -> Unit) {
        if (!hasBluetoothPermissions()) {
            pendingBtAction = action
            requestBluetoothPermissions()
            return
        }
        val adapter = bluetoothAdapter
        if (adapter == null) {
            Toast.makeText(this, "Bluetooth não disponível neste dispositivo.", Toast.LENGTH_LONG).show()
            return
        }
        if (!adapter.isEnabled) {
            pendingBtAction = action
            @SuppressLint("MissingPermission")
            val intent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
            enableBtLauncher.launch(intent)
            return
        }
        action()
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

    private fun startWifiDiscovery() {
        wifiPcClient.startDiscovery(
            onPcFound = { pc ->
                connectionDialogHandle?.addDiscoveredWifiPc(pc)
            },
            onFinished = {
                connectionDialogHandle?.onWifiDiscoveryFinished()
            }
        )
    }

    private fun openConnectionDialog() {
        connectionDialogHandle = ConnectionDialog.show(
            context = this,
            adapter = bluetoothAdapter,
            currentMode = connectionMode,
            connectionState = connectionState,
            statusMessage = statusMessage,
            lastPcIp = lastPcIp,
            lastDeviceAddress = lastDeviceAddress,
            streamVideoEnabled = streamVideoEnabled,
            streamAudioEnabled = streamAudioEnabled,
            usbInfo = wifiPcClient.detectUsbTether(),
            onOpenUsbTetherSettings = { openUsbTetherSettings() },
            onStreamTogglesChanged = { video, audio ->
                streamVideoEnabled = video
                streamAudioEnabled = audio
                getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                    .putBoolean(KEY_STREAM_VIDEO, video)
                    .putBoolean(KEY_STREAM_AUDIO, audio)
                    .apply()
                if (connectionMode == ConnectionMode.WIFI_STREAM_PC &&
                    connectionState == ConnectionState.CONNECTED
                ) {
                    applyLiveStreamToggles()
                }
            },
            onStartWifiScan = { startWifiDiscovery() },
            onStopWifiScan = { wifiPcClient.stopDiscovery() },
            onConnectWifi = { ip, ctrlPort, vidPort, audPort, hubPort, displayName, isUsb ->
                val cleanIp = ip.trim()
                if (cleanIp.isNotEmpty()) {
                    lastPcIp = cleanIp
                    activePcIp = cleanIp
                    activeControlPort = ctrlPort
                    activeVideoPort = vidPort
                    activeAudioPort = audPort
                    activeHubPort = hubPort
                    activeIsUsb = isUsb
                    getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                        .putString(KEY_LAST_PC_IP, cleanIp)
                        .putString(KEY_MODE, ConnectionMode.WIFI_STREAM_PC.name)
                        .apply()
                }
                connectionMode = ConnectionMode.WIFI_STREAM_PC
                stopAllStreamsAndTransports(exceptWifi = true)
                activeTransport = wifiPcClient
                wifiPcClient.connectWifi(cleanIp, ctrlPort, displayName, isUsb)
                refreshHubLibrary()
            },
            onConnectBluetoothRequested = { mode, device ->
                ensureBluetoothEnabledAndRun {
                    connectToDevice(mode, device)
                }
            },
            onDisconnectRequested = {
                stopAllStreamsAndTransports(exceptWifi = false)
                hapticEngine.stopRumble()
                connectionDialogHandle?.updateStatus(ConnectionState.DISCONNECTED, "Desconectado")
            },
            onModeChanged = { newMode ->
                connectionMode = newMode
                saveMode(newMode)
                if (newMode == ConnectionMode.DIRECT_HID && hasBluetoothPermissions()) {
                    hidManager.initializeProxy()
                }
            }
        )
        startWifiDiscovery()
    }

    private fun stopAllStreamsAndTransports(exceptWifi: Boolean) {
        videoStreamPlayer.stop()
        audioStreamPlayer.stop()
        videoSurfaceView.visibility = View.GONE
        controllerView.isStreamingOverlay = false
        controllerView.streamFpsText = ""
        rfcommClient.disconnect()
        hidManager.disconnect()
        if (!exceptWifi) {
            wifiPcClient.disconnect()
            activeTransport = null
        }
    }

    private fun startMediaStreamsIfNeeded() {
        val ip = activePcIp ?: return
        applyLiveStreamToggles(ip)
    }

    private fun applyLiveStreamToggles(ipOverride: String? = activePcIp) {
        val ip = ipOverride ?: return
        if (streamVideoEnabled) {
            videoSurfaceView.visibility = View.VISIBLE
            updateVideoSurfaceBounds()
            controllerView.isStreamingOverlay = true
            if (surfaceReady) {
                videoStreamPlayer.start(ip, activeVideoPort, videoSurfaceView.holder.surface)
            }
        } else {
            videoStreamPlayer.stop()
            videoSurfaceView.visibility = View.GONE
            controllerView.isStreamingOverlay = false
            controllerView.streamFpsText = ""
        }

        if (streamAudioEnabled) {
            audioStreamPlayer.start(ip, activeAudioPort)
        } else {
            audioStreamPlayer.stop()
        }
    }

    private fun updateVideoSurfaceBounds() {
        val containerW = rootFrame.width
        val containerH = rootFrame.height
        if (containerW <= 0 || containerH <= 0) return

        val lp = videoSurfaceView.layoutParams as FrameLayout.LayoutParams
        if (hapticEngine.settings.videoStretchFullscreen || videoWidth <= 0 || videoHeight <= 0) {
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT
            lp.height = FrameLayout.LayoutParams.MATCH_PARENT
        } else {
            val scale = min(containerW.toFloat() / videoWidth, containerH.toFloat() / videoHeight)
            lp.width = (videoWidth * scale).toInt().coerceAtLeast(1)
            lp.height = (videoHeight * scale).toInt().coerceAtLeast(1)
        }
        lp.gravity = Gravity.CENTER
        videoSurfaceView.layoutParams = lp
    }

    private fun connectToDevice(mode: ConnectionMode, device: BluetoothDevice) {
        connectionMode = mode
        lastDeviceAddress = device.address
        getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
            .putString(KEY_MODE, mode.name)
            .putString(KEY_LAST_DEVICE, device.address)
            .apply()

        stopAllStreamsAndTransports(exceptWifi = false)
        activeTransport = when (mode) {
            ConnectionMode.PC_BRIDGE_STEAM -> rfcommClient
            ConnectionMode.DIRECT_HID -> hidManager
            ConnectionMode.WIFI_STREAM_PC -> wifiPcClient
        }
        activeTransport?.connect(device)
    }

    override fun onStateChanged(state: ConnectionState, message: String) {
        runOnUiThread {
            val prevState = connectionState
            connectionState = state
            statusMessage = message
            controllerView.setConnectionStatus(state, message)
            ps5HubView.setConnectionInfo(activePcIp ?: lastPcIp, activeHubPort, null, state, message)
            connectionDialogHandle?.updateStatus(state, message)

            if (state == ConnectionState.CONNECTED &&
                prevState != ConnectionState.CONNECTED &&
                connectionMode == ConnectionMode.WIFI_STREAM_PC
            ) {
                connectionDialogHandle?.dismiss()
                refreshHubLibrary()
                if (currentScreen == AppScreen.CONTROLLER_PLAY) {
                    startMediaStreamsIfNeeded()
                    if (streamVideoEnabled) {
                        Toast.makeText(this, "Conectado! Iniciando tela e som do PC...", Toast.LENGTH_SHORT).show()
                    }
                } else {
                    Toast.makeText(this, "PC conectado ao Hub PS5!", Toast.LENGTH_SHORT).show()
                }
            } else if (state == ConnectionState.DISCONNECTED || state == ConnectionState.ERROR) {
                hapticEngine.stopRumble()
                videoStreamPlayer.stop()
                audioStreamPlayer.stop()
                videoSurfaceView.visibility = View.GONE
                controllerView.isStreamingOverlay = false
                controllerView.streamFpsText = ""
            }
        }
    }

    // =====================================================================
    // PS5 HOME HUB CALLBACKS & TRANSITIONS
    // =====================================================================

    private fun openUsbTetherSettings() {
        val candidates = listOf(
            Intent().apply {
                component = ComponentName("com.android.settings", "com.android.settings.TetherSettings")
            },
            Intent(Settings.ACTION_WIRELESS_SETTINGS),
            Intent(Settings.ACTION_SETTINGS)
        )
        for (intent in candidates) {
            try {
                startActivity(intent)
                return
            } catch (_: Throwable) {
            }
        }
        Toast.makeText(this, "Abra Configurações > Ancoragem e roteador Wi-Fi > Ancoragem USB.", Toast.LENGTH_LONG).show()
    }

    private fun autoDiscoverPcForHub() {
        var foundAny = false
        wifiPcClient.startDiscovery(
            onPcFound = { pc ->
                foundAny = true
                val shouldUpgradeToUsb = pc.isUsb && (!activeIsUsb || activePcIp != pc.ip)
                if (shouldUpgradeToUsb || !wifiPcClient.isConnected() || activePcIp.isNullOrBlank() || activePcIp == pc.ip) {
                    activePcIp = pc.ip
                    lastPcIp = pc.ip
                    activeControlPort = pc.controlPort
                    activeVideoPort = pc.videoPort
                    activeAudioPort = pc.audioPort
                    activeHubPort = pc.hubPort
                    activeIsUsb = pc.isUsb
                    getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                        .putString(KEY_LAST_PC_IP, pc.ip)
                        .apply()
                    ps5HubView.setConnectionInfo(pc.ip, pc.hubPort, pc.name, connectionState, statusMessage)
                    if (connectionMode == ConnectionMode.WIFI_STREAM_PC && !wifiPcClient.isActiveFor(pc.ip)) {
                        activeTransport = wifiPcClient
                        wifiPcClient.connectWifi(pc.ip, pc.controlPort, pc.name, pc.isUsb)
                    }
                    refreshHubLibrary()
                }
                connectionDialogHandle?.addDiscoveredWifiPc(pc)
            },
            onFinished = {
                connectionDialogHandle?.onWifiDiscoveryFinished()
                if (!foundAny && !wifiPcClient.isConnected()) {
                    val savedIp = lastPcIp
                    if (!savedIp.isNullOrBlank() &&
                        connectionMode == ConnectionMode.WIFI_STREAM_PC &&
                        !wifiPcClient.isActiveFor(savedIp)
                    ) {
                        activePcIp = savedIp
                        activeTransport = wifiPcClient
                        wifiPcClient.connectWifi(savedIp, activeControlPort, null, activeIsUsb)
                        refreshHubLibrary()
                    }
                }
            }
        )
    }

    private fun refreshHubLibrary() {
        val ip = activePcIp ?: lastPcIp ?: return
        hubApiClient.fetchLibraryRawJson(ip, activeHubPort) { result ->
            result.onSuccess { rawJson ->
                ps5HubView.setLibraryJson(rawJson)
            }
        }
    }

    private fun enterPlayMode(withVideoStream: Boolean) {
        currentScreen = AppScreen.CONTROLLER_PLAY
        ps5HubView.visibility = View.GONE
        if (withVideoStream) {
            val ip = activePcIp ?: lastPcIp
            if (ip != null && (!wifiPcClient.isActiveFor(ip) || activeTransport !== wifiPcClient)) {
                connectionMode = ConnectionMode.WIFI_STREAM_PC
                activeTransport = wifiPcClient
                wifiPcClient.connectWifi(ip, activeControlPort, null, activeIsUsb)
            }
            applyLiveStreamToggles()
        } else {
            videoStreamPlayer.stop()
            audioStreamPlayer.stop()
            videoSurfaceView.visibility = View.GONE
            controllerView.isStreamingOverlay = false
            controllerView.streamFpsText = ""
        }
    }

    private fun returnToHub(stopRunningGame: Boolean) {
        val ip = activePcIp
        if (stopRunningGame && !ip.isNullOrBlank()) {
            hubApiClient.stopRunningGame(ip, activeHubPort) {
                refreshHubLibrary()
            }
        }
        currentScreen = AppScreen.HUB
        volumeL2Pressed = false
        volumeR2Pressed = false
        videoStreamPlayer.stop()
        audioStreamPlayer.stop()
        videoSurfaceView.visibility = View.GONE
        controllerView.resetAllInputs()
        controllerView.isStreamingOverlay = false
        controllerView.streamFpsText = ""
        ps5HubView.hideLaunchingOverlay()
        ps5HubView.visibility = View.VISIBLE
        refreshHubLibrary()
    }

    override fun onConnectPcClicked() {
        openConnectionDialog()
    }

    override fun onRefreshClicked() {
        hubApiClient.clearImageCache()
        if (activePcIp.isNullOrBlank() || !wifiPcClient.isConnected()) {
            autoDiscoverPcForHub()
        } else {
            refreshHubLibrary()
        }
    }

    override fun onSettingsClicked() {
        onSettingsButtonClicked()
    }

    override fun onOpenDesktopStreamClicked() {
        val ip = activePcIp ?: lastPcIp
        if (ip.isNullOrBlank()) {
            Toast.makeText(this, "Conecte ao PC primeiro!", Toast.LENGTH_SHORT).show()
            openConnectionDialog()
            return
        }
        activePcIp = ip
        streamVideoEnabled = true
        enterPlayMode(withVideoStream = true)
    }

    override fun onOpenControllerOnlyClicked() {
        enterPlayMode(withVideoStream = false)
    }

    override fun onScanSteamClicked() {
        val ip = activePcIp ?: lastPcIp
        if (ip.isNullOrBlank()) {
            Toast.makeText(this, "Conecte ao PC primeiro!", Toast.LENGTH_SHORT).show()
            openConnectionDialog()
            return
        }
        ps5HubView.showToast("Buscando jogos da Steam no PC...")
        hubApiClient.scanSteam(ip, activeHubPort) { ok, added ->
            if (ok) {
                ps5HubView.showToast("Steam: $added jogo(s) adicionado(s).")
                refreshHubLibrary()
            } else {
                ps5HubView.showToast("Não foi possível conectar ao PC ($ip).")
            }
        }
    }

    override fun onLaunchGame(gameId: String, gameName: String) {
        val ip = activePcIp ?: lastPcIp
        if (ip.isNullOrBlank()) {
            Toast.makeText(this, "Conecte ao PC primeiro!", Toast.LENGTH_SHORT).show()
            openConnectionDialog()
            return
        }
        activePcIp = ip
        ps5HubView.showLaunchingOverlay(gameName)

        if (!wifiPcClient.isActiveFor(ip) || activeTransport !== wifiPcClient) {
            connectionMode = ConnectionMode.WIFI_STREAM_PC
            activeTransport = wifiPcClient
            wifiPcClient.connectWifi(ip, activeControlPort, null, activeIsUsb)
        }

        hubApiClient.launchGame(ip, activeHubPort, gameId) { ok, msg ->
            if (!ok) {
                ps5HubView.hideLaunchingOverlay()
                Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
                return@launchGame
            }
            uiHandler.postDelayed({
                ps5HubView.hideLaunchingOverlay()
                enterPlayMode(withVideoStream = streamVideoEnabled)
            }, 3000L)
        }
    }

    override fun onDeleteGame(gameId: String, gameName: String) {
        val ip = activePcIp ?: lastPcIp ?: return
        hubApiClient.deleteGame(ip, activeHubPort, gameId) { ok ->
            if (ok) {
                ps5HubView.showToast("$gameName removido.")
                refreshHubLibrary()
            }
        }
    }

    override fun onBrowsePc(path: String) {
        val ip = activePcIp ?: lastPcIp
        if (ip.isNullOrBlank()) {
            openConnectionDialog()
            return
        }
        hubApiClient.browsePcRawJson(ip, activeHubPort, path) { res ->
            res.onSuccess { rawJson ->
                ps5HubView.setBrowseResultJson(rawJson)
            }.onFailure {
                ps5HubView.showToast("Não foi possível listar pastas do PC ($ip).")
            }
        }
    }

    override fun onAddManualGame(name: String, exePath: String, category: String) {
        val ip = activePcIp ?: lastPcIp ?: return
        hubApiClient.addGame(ip, activeHubPort, name, exePath, category) { ok, msg ->
            ps5HubView.showToast(msg)
            if (ok) {
                refreshHubLibrary()
            }
        }
    }

    override fun onAddWatchFolder(folderPath: String) {
        val ip = activePcIp ?: lastPcIp ?: return
        hubApiClient.addWatchFolder(ip, activeHubPort, folderPath) { ok, added ->
            if (ok) {
                ps5HubView.showToast("Pasta adicionada! $added jogo(s) encontrado(s).")
                refreshHubLibrary()
            } else {
                ps5HubView.showToast("Pasta inválida ou inacessível no PC.")
            }
        }
    }

    override fun onRemoveWatchFolder(folderPath: String) {
        val ip = activePcIp ?: lastPcIp ?: return
        hubApiClient.removeWatchFolder(ip, activeHubPort, folderPath) { ok ->
            if (ok) {
                ps5HubView.showToast("Pasta removida.")
                refreshHubLibrary()
            }
        }
    }

    override fun onRescanFolders() {
        val ip = activePcIp ?: lastPcIp ?: return
        hubApiClient.rescanWatchFolders(ip, activeHubPort) { ok, added ->
            if (ok) {
                ps5HubView.showToast("Escaneamento concluído: $added novo(s) jogo(s).")
                refreshHubLibrary()
            }
        }
    }

    override fun onVideoSizeChanged(width: Int, height: Int) {
        runOnUiThread {
            videoWidth = width
            videoHeight = height
            updateVideoSurfaceBounds()
        }
    }

    override fun onVideoStats(fps: Int) {
        runOnUiThread {
            controllerView.streamFpsText = if (fps > 0) "$fps FPS" else ""
        }
    }

    override fun onVideoError(message: String) {
        runOnUiThread {
            controllerView.streamFpsText = message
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
        updateVideoSurfaceBounds()
        gyroController.sensitivity = settings.gyroSensitivity
        gyroController.invertY = settings.gyroInvertY
        if (settings.gyroEnabled && gyroController.isAvailable) {
            gyroController.start()
        } else {
            gyroController.stop()
            gyroX = 0f
            gyroY = 0f
        }

        tiltSteeringController.sensitivity = settings.tiltSensitivity
        if ((settings.tiltLeftStickEnabled || settings.tiltRightStickEnabled) && tiltSteeringController.isAvailable) {
            tiltSteeringController.start()
        } else {
            tiltSteeringController.stop()
            tiltX = 0f
            controllerView.setExternalStickTilt(0f, 0f)
        }
    }

    private fun loadPreferences() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        val modeName = prefs.getString(KEY_MODE, ConnectionMode.WIFI_STREAM_PC.name)
        connectionMode = runCatching { ConnectionMode.valueOf(modeName ?: "") }
            .getOrDefault(ConnectionMode.WIFI_STREAM_PC)
        lastDeviceAddress = prefs.getString(KEY_LAST_DEVICE, null)
        lastPcIp = prefs.getString(KEY_LAST_PC_IP, null)
        streamVideoEnabled = prefs.getBoolean(KEY_STREAM_VIDEO, true)
        streamAudioEnabled = prefs.getBoolean(KEY_STREAM_AUDIO, true)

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
            gyroInvertY = prefs.getBoolean(KEY_GYRO_INVERT_Y, false),
            overlayOpacity = prefs.getFloat(KEY_OVERLAY_OPACITY, 0.55f),
            videoStretchFullscreen = prefs.getBoolean(KEY_VIDEO_STRETCH, false),
            blindTouchHapticsEnabled = prefs.getBoolean(KEY_BLIND_TOUCH_HAPTICS, true),
            magneticHitboxesEnabled = prefs.getBoolean(KEY_MAGNETIC_HITBOXES, true),
            volumeButtonsAsTriggers = prefs.getBoolean(KEY_VOLUME_TRIGGERS, true),
            tiltLeftStickEnabled = prefs.getBoolean(KEY_TILT_LEFT_STICK, false),
            tiltRightStickEnabled = prefs.getBoolean(KEY_TILT_RIGHT_STICK, false),
            tiltSensitivity = prefs.getFloat(KEY_TILT_SENS, 1.1f)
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
            .putFloat(KEY_OVERLAY_OPACITY, s.overlayOpacity)
            .putBoolean(KEY_VIDEO_STRETCH, s.videoStretchFullscreen)
            .putBoolean(KEY_BLIND_TOUCH_HAPTICS, s.blindTouchHapticsEnabled)
            .putBoolean(KEY_MAGNETIC_HITBOXES, s.magneticHitboxesEnabled)
            .putBoolean(KEY_VOLUME_TRIGGERS, s.volumeButtonsAsTriggers)
            .putBoolean(KEY_TILT_LEFT_STICK, s.tiltLeftStickEnabled)
            .putBoolean(KEY_TILT_RIGHT_STICK, s.tiltRightStickEnabled)
            .putFloat(KEY_TILT_SENS, s.tiltSensitivity)
            .apply()
    }
}
