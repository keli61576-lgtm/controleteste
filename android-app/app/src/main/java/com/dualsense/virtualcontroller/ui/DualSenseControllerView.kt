package com.dualsense.virtualcontroller.ui

import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.SystemClock
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import com.dualsense.virtualcontroller.bluetooth.ConnectionState
import com.dualsense.virtualcontroller.haptics.HapticEngine
import com.dualsense.virtualcontroller.model.ControlGroupId
import com.dualsense.virtualcontroller.model.ControllerSettings
import com.dualsense.virtualcontroller.model.ControllerState
import com.dualsense.virtualcontroller.model.GroupTransform
import com.dualsense.virtualcontroller.model.LayoutConfig
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Fullscreen landscape PS5 DualSense virtual controller view.
 * - Faceplate fills 100% of the screen edge-to-edge using the selected DualSenseTheme.
 * - Supports interactive drag & resize Layout Editor for every control group.
 * - Supports 10-finger multi-touch, smooth analog curves, and PS5-style tactile haptics.
 */
class DualSenseControllerView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    interface Listener {
        fun onControllerStateChanged(state: ControllerState)
        fun onHubButtonClicked()
        fun onBluetoothButtonClicked()
        fun onSettingsButtonClicked()
        fun onEditLayoutClicked()
        fun onLayoutSaved(config: LayoutConfig)
        fun onRemapRequested()
    }

    var listener: Listener? = null
    var hapticEngine: HapticEngine? = null

    var settings: ControllerSettings = ControllerSettings()
        set(value) {
            field = value
            rebuildThemeShaders()
            invalidate()
        }

    var layoutConfig: LayoutConfig = LayoutConfig()
        set(value) {
            field = value
            recomputeGeometry()
            invalidate()
        }

    var isEditMode: Boolean = false
        set(value) {
            field = value
            if (value) {
                resetAllInputs()
            } else {
                dragPointerId = MotionEvent.INVALID_POINTER_ID
            }
            invalidate()
        }

    var isStreamingOverlay: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var streamFpsText: String = ""
        set(value) {
            field = value
            postInvalidateOnAnimation()
        }

    private val controllerState = ControllerState()

    // Connection & live RGB Lightbar feedback state
    private var connectionState: ConnectionState = ConnectionState.DISCONNECTED
    private var statusText: String = "Desconectado"
    private var lightbarR = 0
    private var lightbarG = 120
    private var lightbarB = 255
    private var hasCustomLightbar = false

    // View dimensions
    private var viewW = 0f
    private var viewH = 0f

    // Geometry rects & centers (after applying LayoutConfig transforms)
    private val l2Rect = RectF()
    private val l1Rect = RectF()
    private val r2Rect = RectF()
    private val r1Rect = RectF()
    private val touchpadRect = RectF()
    private val createRect = RectF()
    private val optionsRect = RectF()
    private val micMuteRect = RectF()
    private val l3Rect = RectF()
    private val r3Rect = RectF()
    private val hubIconRect = RectF()
    private val editIconRect = RectF()
    private val btIconRect = RectF()
    private val settingsIconRect = RectF()
    private val statusPillRect = RectF()

    private var bridgeTopY = 0f
    private var bridgeBottomY = 0f

    private var dpadCx = 0f
    private var dpadCy = 0f
    private var dpadRadius = 0f

    private var faceCx = 0f
    private var faceCy = 0f
    private var faceOrbit = 0f
    private var faceBtnRadius = 0f

    private var psCx = 0f
    private var psCy = 0f
    private var psRadius = 0f

    private var leftStickCx = 0f
    private var leftStickCy = 0f
    private var rightStickCx = 0f
    private var rightStickCy = 0f
    private var stickWellRadius = 0f
    private var stickKnobRadius = 0f
    private var stickMaxTravel = 0f

    // Edit Mode state & floating toolbar rects
    private var selectedGroup: ControlGroupId = ControlGroupId.FACE
    private var dragPointerId = MotionEvent.INVALID_POINTER_ID
    private var dragLastX = 0f
    private var dragLastY = 0f
    private var pressedToolbarBtn: Int = -1

    private val editToolbarRect = RectF()
    private val tbMinusRect = RectF()
    private val tbPlusRect = RectF()
    private val tbRemapRect = RectF()
    private val tbResetRect = RectF()
    private val tbSaveRect = RectF()

    // Smooth animated knob offsets (-1..1 normalized)
    private var leftStickVisualX = 0f
    private var leftStickVisualY = 0f
    private var rightStickVisualX = 0f
    private var rightStickVisualY = 0f
    private var leftStickEdgeFired = false
    private var rightStickEdgeFired = false
    private var leftStickLeftCenter = false
    private var rightStickLeftCenter = false
    private var leftStickRimSector = -1
    private var rightStickRimSector = -1

    // Hardware trigger state (physical Volume- = L2 / Volume+ = R2)
    private var hwL2Pressed = false
    private var hwR2Pressed = false

    // External tilt-steering visual offsets (-1..1)
    @Volatile
    private var externalLeftTiltX = 0f

    @Volatile
    private var externalRightTiltX = 0f

    // Adaptive trigger step tracking (0..3)
    private var l2Step = 0
    private var r2Step = 0

    // Double-tap L3/R3 tracking
    private var lastLeftStickDownMs = 0L
    private var lastRightStickDownMs = 0L
    private var doubleTapL3Active = false
    private var doubleTapR3Active = false
    private var doubleTapL3PointerId = MotionEvent.INVALID_POINTER_ID
    private var doubleTapR3PointerId = MotionEvent.INVALID_POINTER_ID

    // Smooth button press animations (0f..1f)
    private var animCross = 0f
    private var animCircle = 0f
    private var animSquare = 0f
    private var animTriangle = 0f
    private var animL1 = 0f
    private var animR1 = 0f
    private var animL2 = 0f
    private var animR2 = 0f
    private var animPs = 0f
    private var animTouchpad = 0f
    private var animCreate = 0f
    private var animOptions = 0f
    private var animL3 = 0f
    private var animR3 = 0f

    private enum class Zone {
        LEFT_STICK, RIGHT_STICK, DPAD, FACE_CLUSTER,
        L1, R1, L2, R2, CREATE, OPTIONS, PS, TOUCHPAD, MIC_MUTE, L3, R3,
        UI_HUB, UI_EDIT, UI_BT, UI_SETTINGS
    }

    private data class PointerAssignment(
        val zone: Zone,
        var subState: Int = 0
    )

    private val pointerMap = HashMap<Int, PointerAssignment>()

    // Reusable paths & paints
    private val shoulderContourPath = Path()
    private val blackBridgePath = Path()
    private val touchpadPath = Path()
    private val leftLightbarPath = Path()
    private val rightLightbarPath = Path()
    private val tmpPath = Path()

    private val faceplatePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val contourShadePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shellRimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val blackBridgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val touchpadPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val lightbarCorePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val buttonFillPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val buttonStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
    }
    private val symbolPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val uiTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
    }
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val editDashPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        pathEffect = DashPathEffect(floatArrayOf(14f, 10f), 0f)
    }

    private var animationRunning = false
    private val animationFrameRunnable = Runnable {
        animationRunning = false
        stepAnimations()
    }

    init {
        setLayerType(LAYER_TYPE_HARDWARE, null)
        glowPaint.maskFilter = BlurMaskFilter(14f, BlurMaskFilter.Blur.NORMAL)
    }

    fun setConnectionStatus(state: ConnectionState, message: String) {
        connectionState = state
        statusText = message
        if (state == ConnectionState.DISCONNECTED || state == ConnectionState.ERROR) {
            hasCustomLightbar = false
        }
        postInvalidateOnAnimation()
    }

    fun setLightbarColor(r: Int, g: Int, b: Int) {
        lightbarR = r.coerceIn(0, 255)
        lightbarG = g.coerceIn(0, 255)
        lightbarB = b.coerceIn(0, 255)
        hasCustomLightbar = (lightbarR + lightbarG + lightbarB) > 15
        postInvalidateOnAnimation()
    }

    fun setExternalStickTilt(leftX: Float, rightX: Float) {
        val lx = leftX.coerceIn(-1f, 1f)
        val rx = rightX.coerceIn(-1f, 1f)
        if (abs(lx - externalLeftTiltX) > 0.008f || abs(rx - externalRightTiltX) > 0.008f) {
            externalLeftTiltX = lx
            externalRightTiltX = rx
            postInvalidateOnAnimation()
        }
    }

    fun setHardwareTriggerState(isLeft: Boolean, pressed: Boolean) {
        if (isLeft) {
            hwL2Pressed = pressed
            if (!hasPointerInZone(Zone.L2)) {
                controllerState.l2 = if (pressed) 1f else 0f
            } else if (pressed) {
                controllerState.l2 = 1f
            }
        } else {
            hwR2Pressed = pressed
            if (!hasPointerInZone(Zone.R2)) {
                controllerState.r2 = if (pressed) 1f else 0f
            } else if (pressed) {
                controllerState.r2 = 1f
            }
        }
        scheduleAnimation()
    }

    fun resetAllInputs() {
        pointerMap.clear()
        hwL2Pressed = false
        hwR2Pressed = false
        doubleTapL3Active = false
        doubleTapR3Active = false
        doubleTapL3PointerId = MotionEvent.INVALID_POINTER_ID
        doubleTapR3PointerId = MotionEvent.INVALID_POINTER_ID
        leftStickEdgeFired = false
        rightStickEdgeFired = false
        leftStickLeftCenter = false
        rightStickLeftCenter = false
        leftStickRimSector = -1
        rightStickRimSector = -1
        l2Step = 0
        r2Step = 0
        controllerState.reset()
        notifyStateChanged()
        scheduleAnimation()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        viewW = w.toFloat()
        viewH = h.toFloat()
        recomputeGeometry()
    }

    private fun applyRectTransform(
        baseCx: Float,
        baseCy: Float,
        baseW: Float,
        baseH: Float,
        id: ControlGroupId,
        out: RectF
    ) {
        val t = layoutConfig.get(id)
        val halfW = (baseW * t.scale) * 0.5f
        val halfH = (baseH * t.scale) * 0.5f
        val minPad = 6f
        val cx = (baseCx + t.dx * viewW).coerceIn(halfW + minPad, max(halfW + minPad, viewW - halfW - minPad))
        val cy = (baseCy + t.dy * viewH).coerceIn(halfH + minPad, max(halfH + minPad, viewH - halfH - minPad))
        out.set(cx - halfW, cy - halfH, cx + halfW, cy + halfH)
    }

    private fun applyCircleTransform(
        baseCx: Float,
        baseCy: Float,
        baseR: Float,
        id: ControlGroupId
    ): Triple<Float, Float, Float> {
        val t = layoutConfig.get(id)
        val r = baseR * t.scale
        val minPad = 8f
        val cx = (baseCx + t.dx * viewW).coerceIn(r + minPad, max(r + minPad, viewW - r - minPad))
        val cy = (baseCy + t.dy * viewH).coerceIn(r + minPad, max(r + minPad, viewH - r - minPad))
        return Triple(cx, cy, r)
    }

    private fun recomputeGeometry() {
        val w = viewW
        val h = viewH
        if (w <= 0f || h <= 0f) return

        val cx = w * 0.5f

        // Subtle sculpted top shoulder band shading across the full-screen faceplate
        val shoulderBandBottom = h * 0.23f
        shoulderContourPath.reset()
        shoulderContourPath.moveTo(0f, shoulderBandBottom)
        shoulderContourPath.cubicTo(
            w * 0.14f, shoulderBandBottom * 0.84f,
            w * 0.25f, shoulderBandBottom * 0.84f,
            w * 0.34f, shoulderBandBottom * 0.92f
        )
        shoulderContourPath.lineTo(w * 0.66f, shoulderBandBottom * 0.92f)
        shoulderContourPath.cubicTo(
            w * 0.75f, shoulderBandBottom * 0.84f,
            w * 0.86f, shoulderBandBottom * 0.84f,
            w, shoulderBandBottom
        )
        shoulderContourPath.lineTo(w, 0f)
        shoulderContourPath.lineTo(0f, 0f)
        shoulderContourPath.close()

        // Shoulder triggers & bumpers (L2, L1 on left; R2, R1 on right)
        val topMargin = h * 0.022f
        val triggerH = h * 0.105f
        val bumperH = h * 0.085f
        val shoulderGap = h * 0.010f
        val shoulderW = w * 0.175f
        val shoulderInsetX = w * 0.045f

        applyRectTransform(
            shoulderInsetX + shoulderW * 0.5f,
            topMargin + triggerH * 0.5f,
            shoulderW, triggerH,
            ControlGroupId.L2, l2Rect
        )
        applyRectTransform(
            shoulderInsetX + shoulderW * 0.52f,
            topMargin + triggerH + shoulderGap + bumperH * 0.5f,
            shoulderW, bumperH,
            ControlGroupId.L1, l1Rect
        )
        applyRectTransform(
            w - shoulderInsetX - shoulderW * 0.5f,
            topMargin + triggerH * 0.5f,
            shoulderW, triggerH,
            ControlGroupId.R2, r2Rect
        )
        applyRectTransform(
            w - shoulderInsetX - shoulderW * 0.52f,
            topMargin + triggerH + shoulderGap + bumperH * 0.5f,
            shoulderW, bumperH,
            ControlGroupId.R1, r1Rect
        )

        // Touchpad in upper center
        val tpBaseW = w * 0.33f
        val tpBaseH = h * 0.32f
        val tpBaseCy = h * 0.025f + tpBaseH * 0.5f
        applyRectTransform(cx, tpBaseCy, tpBaseW, tpBaseH, ControlGroupId.TOUCHPAD, touchpadRect)

        val tpTopW = touchpadRect.width()
        val tpBottomW = tpTopW * 0.88f
        val tpInset = (tpTopW - tpBottomW) * 0.5f
        val tpCorner = touchpadRect.height() * 0.09f

        touchpadPath.reset()
        touchpadPath.moveTo(touchpadRect.left, touchpadRect.top)
        touchpadPath.lineTo(touchpadRect.right, touchpadRect.top)
        touchpadPath.lineTo(touchpadRect.right - tpInset, touchpadRect.bottom - tpCorner)
        touchpadPath.quadTo(
            touchpadRect.right - tpInset, touchpadRect.bottom,
            touchpadRect.right - tpInset - tpCorner, touchpadRect.bottom
        )
        touchpadPath.lineTo(touchpadRect.left + tpInset + tpCorner, touchpadRect.bottom)
        touchpadPath.quadTo(
            touchpadRect.left + tpInset, touchpadRect.bottom,
            touchpadRect.left + tpInset, touchpadRect.bottom - tpCorner
        )
        touchpadPath.close()

        // Glowing PS5 lightbars flanking touchpad
        leftLightbarPath.reset()
        leftLightbarPath.moveTo(touchpadRect.left - w * 0.004f, touchpadRect.top + h * 0.014f)
        leftLightbarPath.lineTo(touchpadRect.left + tpInset - w * 0.004f, touchpadRect.bottom - h * 0.014f)

        rightLightbarPath.reset()
        rightLightbarPath.moveTo(touchpadRect.right + w * 0.004f, touchpadRect.top + h * 0.014f)
        rightLightbarPath.lineTo(touchpadRect.right - tpInset + w * 0.004f, touchpadRect.bottom - h * 0.014f)

        // Top status bar & 3 action icons inside Touchpad
        val tpScale = layoutConfig.get(ControlGroupId.TOUCHPAD).scale
        val topBarH = (h * 0.088f) * tpScale
        val iconSize = (h * 0.074f) * tpScale
        val barPad = (w * 0.014f) * tpScale
        statusPillRect.set(
            touchpadRect.left + barPad,
            touchpadRect.top + (h * 0.012f) * tpScale,
            touchpadRect.right - barPad,
            touchpadRect.top + (h * 0.012f) * tpScale + topBarH
        )
        settingsIconRect.set(
            statusPillRect.right - iconSize - barPad * 0.4f,
            statusPillRect.centerY() - iconSize * 0.5f,
            statusPillRect.right - barPad * 0.4f,
            statusPillRect.centerY() + iconSize * 0.5f
        )
        btIconRect.set(
            settingsIconRect.left - iconSize - barPad * 0.45f,
            settingsIconRect.top,
            settingsIconRect.left - barPad * 0.45f,
            settingsIconRect.bottom
        )
        editIconRect.set(
            btIconRect.left - iconSize - barPad * 0.45f,
            settingsIconRect.top,
            btIconRect.left - barPad * 0.45f,
            settingsIconRect.bottom
        )
        hubIconRect.set(
            editIconRect.left - iconSize - barPad * 0.45f,
            settingsIconRect.top,
            editIconRect.left - barPad * 0.45f,
            settingsIconRect.bottom
        )

        // Charcoal/theme lower center bridge cradling both analog sticks
        bridgeTopY = h * 0.34f
        bridgeBottomY = h * 0.90f
        val bridgeHalfTop = w * 0.225f
        val bridgeHalfBottom = w * 0.190f

        blackBridgePath.reset()
        blackBridgePath.moveTo(cx - w * 0.155f, bridgeTopY)
        blackBridgePath.lineTo(cx + w * 0.155f, bridgeTopY)
        blackBridgePath.cubicTo(
            cx + bridgeHalfTop, bridgeTopY + h * 0.04f,
            cx + bridgeHalfTop * 1.07f, bridgeBottomY - h * 0.05f,
            cx + bridgeHalfBottom, bridgeBottomY
        )
        blackBridgePath.lineTo(cx - bridgeHalfBottom, bridgeBottomY)
        blackBridgePath.cubicTo(
            cx - bridgeHalfTop * 1.07f, bridgeBottomY - h * 0.05f,
            cx - bridgeHalfTop, bridgeTopY + h * 0.04f,
            cx - w * 0.155f, bridgeTopY
        )
        blackBridgePath.close()

        // Create & Options buttons
        val pillW = w * 0.030f
        val pillH = h * 0.072f
        val pillCy = h * 0.145f
        applyRectTransform(w * 0.285f, pillCy, pillW, pillH, ControlGroupId.CREATE, createRect)
        applyRectTransform(w * 0.715f, pillCy, pillW, pillH, ControlGroupId.OPTIONS, optionsRect)

        // Frosted Crystal D-Pad (Left wing)
        val (dx, dy, dr) = applyCircleTransform(w * 0.145f, h * 0.565f, min(w, h) * 0.185f, ControlGroupId.DPAD)
        dpadCx = dx
        dpadCy = dy
        dpadRadius = dr

        // Frosted Crystal Face Buttons (Right wing)
        val faceScale = layoutConfig.get(ControlGroupId.FACE).scale
        val (fx, fy, _) = applyCircleTransform(w * 0.855f, h * 0.565f, min(w, h) * 0.21f, ControlGroupId.FACE)
        faceCx = fx
        faceCy = fy
        faceOrbit = min(w, h) * 0.140f * faceScale
        faceBtnRadius = min(w, h) * 0.078f * faceScale

        // Dual Concave Analog Sticks
        val stickBaseR = min(w, h) * 0.145f
        val stickBaseY = h * 0.61f
        val (lsx, lsy, lsr) = applyCircleTransform(cx - w * 0.125f, stickBaseY, stickBaseR, ControlGroupId.LEFT_STICK)
        leftStickCx = lsx
        leftStickCy = lsy
        stickWellRadius = lsr
        stickKnobRadius = lsr * 0.64f
        stickMaxTravel = lsr * 0.64f

        val (rsx, rsy, rsr) = applyCircleTransform(cx + w * 0.125f, stickBaseY, stickBaseR, ControlGroupId.RIGHT_STICK)
        rightStickCx = rsx
        rightStickCy = rsy
        // Right stick shares visual knob radius relative to its own scale
        if (rsr > 0f && lsr <= 0f) stickWellRadius = rsr

        // Dedicated L3 / R3 pills beneath sticks
        val l3W = w * 0.068f
        val l3H = h * 0.060f
        applyRectTransform(cx - w * 0.125f, h * 0.825f, l3W, l3H, ControlGroupId.L3, l3Rect)
        applyRectTransform(cx + w * 0.125f, h * 0.825f, l3W, l3H, ControlGroupId.R3, r3Rect)

        // PS Home Button & Mic Mute Bar
        val (px, py, pr) = applyCircleTransform(cx, h * 0.615f, min(w, h) * 0.056f, ControlGroupId.PS)
        psCx = px
        psCy = py
        psRadius = pr

        applyRectTransform(cx, h * 0.74f, w * 0.048f, h * 0.025f, ControlGroupId.MIC, micMuteRect)

        // Compute floating edit toolbar geometry (default at bottom center; flips to top if selected group overlaps)
        computeEditToolbarRect()

        rebuildThemeShaders()
    }

    private fun computeEditToolbarRect() {
        val w = viewW
        val h = viewH
        if (w <= 0f || h <= 0f) return

        val tbW = min(w * 0.78f, 920f)
        val tbH = h * 0.115f
        val selRect = getGroupBounds(selectedGroup)
        val placeAtTop = selRect.bottom > h * 0.78f
        val topY = if (placeAtTop) h * 0.025f else h - tbH - h * 0.025f

        editToolbarRect.set((w - tbW) * 0.5f, topY, (w + tbW) * 0.5f, topY + tbH)

        val pad = tbH * 0.14f
        val btnH = tbH - pad * 2f
        val smallBtnW = btnH * 1.15f
        val actionBtnW = tbW * 0.145f

        tbMinusRect.set(editToolbarRect.left + pad, topY + pad, editToolbarRect.left + pad + smallBtnW, topY + pad + btnH)
        tbPlusRect.set(tbMinusRect.right + pad * 0.7f, topY + pad, tbMinusRect.right + pad * 0.7f + smallBtnW, topY + pad + btnH)

        tbSaveRect.set(editToolbarRect.right - pad - actionBtnW, topY + pad, editToolbarRect.right - pad, topY + pad + btnH)
        tbResetRect.set(tbSaveRect.left - pad * 0.7f - actionBtnW, topY + pad, tbSaveRect.left - pad * 0.7f, topY + pad + btnH)
        tbRemapRect.set(tbResetRect.left - pad * 0.7f - actionBtnW * 1.1f, topY + pad, tbResetRect.left - pad * 0.7f, topY + pad + btnH)
    }

    private fun rebuildThemeShaders() {
        val w = viewW
        val h = viewH
        if (w <= 0f || h <= 0f) return
        val theme = settings.theme

        faceplatePaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            theme.faceplateTop,
            theme.faceplateBottom,
            Shader.TileMode.CLAMP
        )
        contourShadePaint.shader = LinearGradient(
            0f, 0f, 0f, h * 0.25f,
            Color.argb(30, 0, 0, 0),
            Color.argb(0, 0, 0, 0),
            Shader.TileMode.CLAMP
        )
        blackBridgePaint.shader = LinearGradient(
            0f, bridgeTopY, 0f, bridgeBottomY,
            theme.bridgeTop,
            theme.bridgeBottom,
            Shader.TileMode.CLAMP
        )
        touchpadPaint.shader = LinearGradient(
            0f, touchpadRect.top, 0f, touchpadRect.bottom,
            theme.touchpadTop,
            theme.touchpadBottom,
            Shader.TileMode.CLAMP
        )
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = viewW
        val h = viewH
        if (w <= 0f || h <= 0f) return
        val theme = settings.theme

        if (!isStreamingOverlay) {
            // 1. Full-screen Edge-to-Edge DualSense Faceplate
            canvas.drawRect(0f, 0f, w, h, faceplatePaint)
            canvas.drawPath(shoulderContourPath, contourShadePaint)

            // Subtle ergonomic grip shading along lower corners
            buttonFillPaint.shader = RadialGradient(
                w * 0.08f, h * 0.95f, w * 0.35f,
                Color.argb(36, 0, 0, 0),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(0f, h * 0.55f, w * 0.45f, h, buttonFillPaint)
            buttonFillPaint.shader = RadialGradient(
                w * 0.92f, h * 0.95f, w * 0.35f,
                Color.argb(36, 0, 0, 0),
                Color.TRANSPARENT,
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(w * 0.55f, h * 0.55f, w, h, buttonFillPaint)
            buttonFillPaint.shader = null

            // 2. Sculpted Lower Center Bridge
            canvas.drawPath(blackBridgePath, blackBridgePaint)
            shellRimPaint.strokeWidth = 2.2f
            shellRimPaint.color = theme.bridgeRim
            canvas.drawPath(blackBridgePath, shellRimPaint)
        }

        val overlayLayerId = if (isStreamingOverlay) {
            val alpha = (settings.overlayOpacity * 255f).roundToInt().coerceIn(38, 255)
            canvas.saveLayerAlpha(0f, 0f, w, h, alpha)
        } else {
            -1
        }

        // 3. Shoulder Triggers & Bumpers (L2/L1, R2/R1)
        drawTrigger(canvas, l2Rect, "L2", controllerState.l2, animL2, isLeft = true)
        drawTrigger(canvas, r2Rect, "R2", controllerState.r2, animR2, isLeft = false)
        drawBumper(canvas, l1Rect, "L1", controllerState.l1, animL1)
        drawBumper(canvas, r1Rect, "R1", controllerState.r1, animR1)

        // 4. Touchpad + Dynamic Glowing Side Lightbars
        if (!isStreamingOverlay || controllerState.touchpad) {
            canvas.save()
            if (animTouchpad > 0.01f) {
                val scale = 1f - animTouchpad * 0.02f
                canvas.scale(scale, scale, touchpadRect.centerX(), touchpadRect.centerY())
            }
            canvas.drawPath(touchpadPath, touchpadPaint)
            shellRimPaint.strokeWidth = 2f
            shellRimPaint.color = if (controllerState.touchpad) Color.parseColor("#0078FF") else theme.touchpadBorder
            canvas.drawPath(touchpadPath, shellRimPaint)
            canvas.restore()
        }

        drawLightbars(canvas)

        // 6. Create & Options Pill Buttons
        drawPillButton(canvas, createRect, controllerState.create, animCreate, isCreate = true)
        drawPillButton(canvas, optionsRect, controllerState.options, animOptions, isCreate = false)

        // 7. Frosted Crystal D-Pad
        drawDPad(canvas)

        // 8. Frosted Crystal PlayStation Face Buttons
        drawFaceButtons(canvas)

        // 9. Speaker Grille, PS Home Button & Mic Mute Bar
        if (!isStreamingOverlay) {
            drawSpeakerGrille(canvas)
        }
        drawPsButton(canvas)
        drawMicMuteBar(canvas)

        // 10. Dual Concave Analog Sticks & Optional L3/R3 Pills
        val leftScale = layoutConfig.get(ControlGroupId.LEFT_STICK).scale
        val rightScale = layoutConfig.get(ControlGroupId.RIGHT_STICK).scale
        val baseStickR = min(w, h) * 0.145f
        val dispLx = (leftStickVisualX + externalLeftTiltX).coerceIn(-1f, 1f)
        val dispRx = (rightStickVisualX + externalRightTiltX).coerceIn(-1f, 1f)
        drawAnalogStick(canvas, leftStickCx, leftStickCy, baseStickR * leftScale, dispLx, leftStickVisualY, controllerState.l3)
        drawAnalogStick(canvas, rightStickCx, rightStickCy, baseStickR * rightScale, dispRx, rightStickVisualY, controllerState.r3)

        if (settings.showDedicatedL3R3 || isEditMode) {
            drawL3R3Pill(canvas, l3Rect, "L3", controllerState.l3, animL3)
            drawL3R3Pill(canvas, r3Rect, "R3", controllerState.r3, animR3)
        }

        if (overlayLayerId >= 0) {
            canvas.restoreToCount(overlayLayerId)
        }

        // 5. Status Bar & Icons inside upper Touchpad (crisp & readable above video)
        drawTouchpadHeader(canvas)

        // 11. Interactive Edit Mode Overlays + Floating Toolbar
        if (isEditMode) {
            drawEditModeOverlay(canvas)
        }
    }

    private fun resolveLightbarColor(): Int {
        return when {
            hasCustomLightbar -> Color.rgb(lightbarR, lightbarG, lightbarB)
            connectionState == ConnectionState.CONNECTED -> settings.theme.defaultLightbar
            connectionState == ConnectionState.CONNECTING -> {
                val pulse = ((sin(SystemClock.uptimeMillis() / 220.0) + 1.0) * 0.5).toFloat()
                Color.rgb(0, (90 + pulse * 130).toInt(), 255)
            }
            connectionState == ConnectionState.ERROR -> Color.rgb(255, 70, 87)
            else -> settings.theme.defaultLightbar
        }
    }

    private fun drawLightbars(canvas: Canvas) {
        val barColor = resolveLightbarColor()
        val glowAlpha = if (connectionState == ConnectionState.CONNECTED) 220 else 155

        glowPaint.color = Color.argb(glowAlpha, Color.red(barColor), Color.green(barColor), Color.blue(barColor))
        glowPaint.strokeWidth = 14f
        canvas.drawPath(leftLightbarPath, glowPaint)
        canvas.drawPath(rightLightbarPath, glowPaint)

        lightbarCorePaint.color = Color.argb(
            255,
            min(255, Color.red(barColor) + 55),
            min(255, Color.green(barColor) + 55),
            min(255, Color.blue(barColor) + 55)
        )
        lightbarCorePaint.strokeWidth = 5.5f
        canvas.drawPath(leftLightbarPath, lightbarCorePaint)
        canvas.drawPath(rightLightbarPath, lightbarCorePaint)

        if (connectionState == ConnectionState.CONNECTING) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawTouchpadHeader(canvas: Canvas) {
        buttonFillPaint.shader = null
        buttonFillPaint.color = Color.argb(222, 18, 23, 33)
        val r = statusPillRect.height() * 0.45f
        canvas.drawRoundRect(statusPillRect, r, r, buttonFillPaint)

        val dotColor = when {
            isEditMode -> Color.parseColor("#00E5FF")
            connectionState == ConnectionState.CONNECTED -> Color.parseColor("#2ECC71")
            connectionState == ConnectionState.CONNECTING -> Color.parseColor("#F5A623")
            connectionState == ConnectionState.ERROR -> Color.parseColor("#FF4757")
            else -> Color.parseColor("#7F8C9F")
        }
        dotPaint.color = dotColor
        val dotX = statusPillRect.left + statusPillRect.height() * 0.42f
        val dotY = statusPillRect.centerY()
        canvas.drawCircle(dotX, dotY, statusPillRect.height() * 0.15f, dotPaint)

        uiTextPaint.color = Color.parseColor("#EDF2FA")
        uiTextPaint.textSize = statusPillRect.height() * 0.36f
        uiTextPaint.textAlign = Paint.Align.LEFT
        val maxTextWidth = hubIconRect.left - (dotX + statusPillRect.height() * 0.42f)
        val prefix = if (settings.gyroEnabled && !isEditMode) "GYRO • " else ""
        val fpsPrefix = if (isStreamingOverlay && streamFpsText.isNotBlank() && !isEditMode) "$streamFpsText • " else ""
        var display = if (isEditMode) "Editando Layout" else "$prefix$fpsPrefix$statusText"
        while (display.length > 5 && uiTextPaint.measureText(display) > maxTextWidth) {
            display = display.dropLast(4) + "..."
        }
        val textBaseline = dotY - (uiTextPaint.descent() + uiTextPaint.ascent()) * 0.5f
        canvas.drawText(display, dotX + statusPillRect.height() * 0.32f, textBaseline, uiTextPaint)

        drawHeaderActionIcon(canvas, hubIconRect, kind = 3)
        drawHeaderActionIcon(canvas, editIconRect, kind = 0)
        drawHeaderActionIcon(canvas, btIconRect, kind = 1)
        drawHeaderActionIcon(canvas, settingsIconRect, kind = 2)
    }

    private fun drawHeaderActionIcon(canvas: Canvas, rect: RectF, kind: Int) {
        val cx = rect.centerX()
        val cy = rect.centerY()
        val radius = rect.width() * 0.46f
        buttonFillPaint.shader = null
        buttonFillPaint.color = when {
            kind == 0 && isEditMode -> Color.parseColor("#00B8D4")
            kind == 1 && connectionState == ConnectionState.CONNECTED -> Color.parseColor("#0078FF")
            else -> Color.parseColor("#2B3345")
        }
        canvas.drawCircle(cx, cy, radius, buttonFillPaint)

        symbolPaint.color = Color.WHITE
        symbolPaint.strokeWidth = max(2f, radius * 0.14f)

        when (kind) {
            0 -> { // Layout move / crosshair icon
                val s = radius * 0.50f
                canvas.drawLine(cx - s, cy, cx + s, cy, symbolPaint)
                canvas.drawLine(cx, cy - s, cx, cy + s, symbolPaint)
                val a = s * 0.34f
                canvas.drawLine(cx - a, cy - s + a, cx, cy - s, symbolPaint)
                canvas.drawLine(cx + a, cy - s + a, cx, cy - s, symbolPaint)
                canvas.drawLine(cx - a, cy + s - a, cx, cy + s, symbolPaint)
                canvas.drawLine(cx + a, cy + s - a, cx, cy + s, symbolPaint)
            }
            1 -> { // Bluetooth rune
                val s = radius * 0.44f
                tmpPath.reset()
                tmpPath.moveTo(cx - s * 0.45f, cy - s * 0.45f)
                tmpPath.lineTo(cx + s * 0.45f, cy + s * 0.45f)
                tmpPath.lineTo(cx, cy + s * 0.9f)
                tmpPath.lineTo(cx, cy - s * 0.9f)
                tmpPath.lineTo(cx + s * 0.45f, cy - s * 0.45f)
                tmpPath.lineTo(cx - s * 0.45f, cy + s * 0.45f)
                canvas.drawPath(tmpPath, symbolPaint)
            }
            3 -> { // Hub PS5 Home house icon
                val s = radius * 0.46f
                tmpPath.reset()
                tmpPath.moveTo(cx, cy - s * 0.95f)
                tmpPath.lineTo(cx + s * 0.95f, cy - s * 0.05f)
                tmpPath.lineTo(cx + s * 0.62f, cy - s * 0.05f)
                tmpPath.lineTo(cx + s * 0.62f, cy + s * 0.85f)
                tmpPath.lineTo(cx - s * 0.62f, cy + s * 0.85f)
                tmpPath.lineTo(cx - s * 0.62f, cy - s * 0.05f)
                tmpPath.lineTo(cx - s * 0.95f, cy - s * 0.05f)
                tmpPath.close()
                canvas.drawPath(tmpPath, symbolPaint)
            }
            else -> { // Settings gear
                val rInner = radius * 0.27f
                val rOuter = radius * 0.50f
                canvas.drawCircle(cx, cy, rInner, symbolPaint)
                for (i in 0 until 6) {
                    val angle = (i * 60.0) * PI / 180.0
                    val x1 = cx + cos(angle).toFloat() * (rInner * 1.25f)
                    val y1 = cy + sin(angle).toFloat() * (rInner * 1.25f)
                    val x2 = cx + cos(angle).toFloat() * rOuter
                    val y2 = cy + sin(angle).toFloat() * rOuter
                    canvas.drawLine(x1, y1, x2, y2, symbolPaint)
                }
            }
        }
    }

    private fun drawTrigger(canvas: Canvas, rect: RectF, label: String, value: Float, anim: Float, isLeft: Boolean) {
        val theme = settings.theme
        val pressOffset = anim * 4f
        val r = RectF(rect.left, rect.top + pressOffset, rect.right, rect.bottom + pressOffset)
        val corner = r.height() * 0.36f

        buttonFillPaint.shader = LinearGradient(
            0f, r.top, 0f, r.bottom,
            theme.triggerTop,
            theme.triggerBottom,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(r, corner, corner, buttonFillPaint)

        if (value > 0.02f) {
            canvas.save()
            tmpPath.reset()
            tmpPath.addRoundRect(r, corner, corner, Path.Direction.CW)
            canvas.clipPath(tmpPath)

            val fillTop = r.bottom - r.height() * value
            buttonFillPaint.shader = LinearGradient(
                0f, fillTop, 0f, r.bottom,
                Color.argb(185, 0, 145, 255),
                Color.argb(225, 0, 90, 225),
                Shader.TileMode.CLAMP
            )
            canvas.drawRect(r.left, fillTop, r.right, r.bottom, buttonFillPaint)
            canvas.restore()
        }

        buttonStrokePaint.color = Color.argb(45, 255, 255, 255)
        buttonStrokePaint.strokeWidth = 1.4f
        for (i in 1..3) {
            val y = r.top + r.height() * (0.22f * i)
            canvas.drawLine(r.left + r.width() * 0.16f, y, r.right - r.width() * 0.16f, y, buttonStrokePaint)
        }

        buttonStrokePaint.color = if (value > 0.05f) Color.parseColor("#4DA6FF") else Color.parseColor("#475063")
        buttonStrokePaint.strokeWidth = 2f
        canvas.drawRoundRect(r, corner, corner, buttonStrokePaint)

        labelPaint.color = Color.WHITE
        labelPaint.textSize = r.height() * 0.38f
        val pct = if (value > 0.03f) " ${(value * 100).toInt()}%" else ""
        val text = if (isLeft) "$label$pct" else "$pct $label".trim()
        val baseline = r.centerY() - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
        canvas.drawText(text, r.centerX(), baseline, labelPaint)
        buttonFillPaint.shader = null
    }

    private fun drawBumper(canvas: Canvas, rect: RectF, label: String, pressed: Boolean, anim: Float) {
        val theme = settings.theme
        val pressOffset = anim * 3.5f
        val r = RectF(rect.left, rect.top + pressOffset, rect.right, rect.bottom + pressOffset)
        val corner = r.height() * 0.45f

        buttonFillPaint.shader = LinearGradient(
            0f, r.top, 0f, r.bottom,
            if (pressed) Color.parseColor("#0078FF") else theme.triggerTop,
            if (pressed) Color.parseColor("#004DB3") else theme.triggerBottom,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(r, corner, corner, buttonFillPaint)

        buttonStrokePaint.color = if (pressed) Color.parseColor("#70B8FF") else Color.parseColor("#495266")
        buttonStrokePaint.strokeWidth = 2f
        canvas.drawRoundRect(r, corner, corner, buttonStrokePaint)

        labelPaint.color = Color.WHITE
        labelPaint.textSize = r.height() * 0.46f
        val baseline = r.centerY() - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
        canvas.drawText(label, r.centerX(), baseline, labelPaint)
        buttonFillPaint.shader = null
    }

    private fun drawPillButton(canvas: Canvas, rect: RectF, pressed: Boolean, anim: Float, isCreate: Boolean) {
        val theme = settings.theme
        val scale = 1f - anim * 0.08f
        canvas.save()
        canvas.scale(scale, scale, rect.centerX(), rect.centerY())

        val r = rect.width() * 0.5f
        buttonFillPaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            if (pressed) Color.parseColor("#4DA6FF") else theme.pillTop,
            if (pressed) Color.parseColor("#0066DD") else theme.pillBottom,
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, r, r, buttonFillPaint)

        buttonStrokePaint.color = if (pressed) Color.parseColor("#0078FF") else theme.buttonBorder
        buttonStrokePaint.strokeWidth = 2f
        canvas.drawRoundRect(rect, r, r, buttonStrokePaint)

        symbolPaint.color = theme.iconTint
        symbolPaint.strokeWidth = 2.3f
        val iconY = rect.top - rect.height() * 0.24f
        val cx = rect.centerX()
        if (isCreate) {
            canvas.drawLine(cx - 8f, iconY - 3f, cx - 12f, iconY - 11f, symbolPaint)
            canvas.drawLine(cx, iconY - 5f, cx, iconY - 14f, symbolPaint)
            canvas.drawLine(cx + 8f, iconY - 3f, cx + 12f, iconY - 11f, symbolPaint)
        } else {
            canvas.drawLine(cx - 8f, iconY - 13f, cx + 8f, iconY - 13f, symbolPaint)
            canvas.drawLine(cx - 8f, iconY - 8f, cx + 8f, iconY - 8f, symbolPaint)
            canvas.drawLine(cx - 8f, iconY - 3f, cx + 8f, iconY - 3f, symbolPaint)
        }

        canvas.restore()
        buttonFillPaint.shader = null
    }

    private fun drawDPad(canvas: Canvas) {
        val theme = settings.theme
        buttonFillPaint.shader = null
        buttonFillPaint.color = if (theme.isDarkSurface) Color.argb(70, 0, 0, 0) else Color.argb(38, 120, 138, 170)
        canvas.drawCircle(dpadCx, dpadCy, dpadRadius * 0.96f, buttonFillPaint)

        val d = controllerState.dpad
        val upPressed = d == 0 || d == 1 || d == 7
        val rightPressed = d == 1 || d == 2 || d == 3
        val downPressed = d == 3 || d == 4 || d == 5
        val leftPressed = d == 5 || d == 6 || d == 7

        val petalDist = dpadRadius * 0.50f
        val petalLen = dpadRadius * 0.44f
        val petalWidth = dpadRadius * 0.34f

        drawDPadPetal(canvas, dpadCx, dpadCy - petalDist, 0f, petalLen, petalWidth, upPressed)
        drawDPadPetal(canvas, dpadCx + petalDist, dpadCy, 90f, petalLen, petalWidth, rightPressed)
        drawDPadPetal(canvas, dpadCx, dpadCy + petalDist, 180f, petalLen, petalWidth, downPressed)
        drawDPadPetal(canvas, dpadCx - petalDist, dpadCy, 270f, petalLen, petalWidth, leftPressed)
    }

    private fun drawDPadPetal(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        angleDeg: Float,
        len: Float,
        halfW: Float,
        pressed: Boolean
    ) {
        val theme = settings.theme
        canvas.save()
        canvas.translate(cx, cy)
        canvas.rotate(angleDeg)
        val scale = if (pressed) 0.92f else 1f
        canvas.scale(scale, scale)

        tmpPath.reset()
        tmpPath.moveTo(-halfW * 0.85f, -len * 0.72f)
        tmpPath.quadTo(0f, -len * 0.92f, halfW * 0.85f, -len * 0.72f)
        tmpPath.lineTo(halfW * 0.92f, len * 0.25f)
        tmpPath.lineTo(0f, len * 0.78f)
        tmpPath.lineTo(-halfW * 0.92f, len * 0.25f)
        tmpPath.close()

        buttonFillPaint.shader = LinearGradient(
            0f, -len, 0f, len,
            if (pressed) Color.parseColor("#8BC6FF") else theme.buttonTop,
            if (pressed) Color.parseColor("#0078FF") else theme.buttonBottom,
            Shader.TileMode.CLAMP
        )
        canvas.drawPath(tmpPath, buttonFillPaint)

        buttonStrokePaint.color = if (pressed) Color.parseColor("#0078FF") else theme.buttonBorder
        buttonStrokePaint.strokeWidth = 2.2f
        canvas.drawPath(tmpPath, buttonStrokePaint)

        symbolPaint.color = if (pressed) Color.WHITE else theme.symbolColor
        symbolPaint.strokeWidth = max(2.2f, halfW * 0.14f)
        val aW = halfW * 0.34f
        val aH = len * 0.22f
        tmpPath.reset()
        tmpPath.moveTo(-aW, aH * 0.35f)
        tmpPath.lineTo(0f, -aH * 0.7f)
        tmpPath.lineTo(aW, aH * 0.35f)
        canvas.drawPath(tmpPath, symbolPaint)

        canvas.restore()
        buttonFillPaint.shader = null
    }

    private fun drawFaceButtons(canvas: Canvas) {
        drawCrystalFaceButton(canvas, faceCx, faceCy - faceOrbit, 0, controllerState.triangle, animTriangle)
        drawCrystalFaceButton(canvas, faceCx + faceOrbit, faceCy, 1, controllerState.circle, animCircle)
        drawCrystalFaceButton(canvas, faceCx, faceCy + faceOrbit, 2, controllerState.cross, animCross)
        drawCrystalFaceButton(canvas, faceCx - faceOrbit, faceCy, 3, controllerState.square, animSquare)
    }

    private fun drawCrystalFaceButton(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        type: Int, // 0=Triangle, 1=Circle, 2=Cross, 3=Square
        pressed: Boolean,
        anim: Float
    ) {
        val theme = settings.theme
        val scale = 1f - anim * 0.09f
        canvas.save()
        canvas.scale(scale, scale, cx, cy)

        if (anim > 0.02f) {
            buttonFillPaint.shader = null
            buttonFillPaint.color = Color.argb((anim * 130).toInt(), 0, 128, 255)
            canvas.drawCircle(cx, cy, faceBtnRadius * 1.24f, buttonFillPaint)
        }

        buttonFillPaint.shader = RadialGradient(
            cx - faceBtnRadius * 0.25f,
            cy - faceBtnRadius * 0.25f,
            faceBtnRadius * 1.2f,
            if (pressed) Color.parseColor("#E3F0FF") else theme.buttonTop,
            if (pressed) Color.parseColor("#92C5FF") else theme.buttonBottom,
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, faceBtnRadius, buttonFillPaint)

        buttonStrokePaint.color = if (pressed) Color.parseColor("#0078FF") else theme.buttonBorder
        buttonStrokePaint.strokeWidth = 2.4f
        canvas.drawCircle(cx, cy, faceBtnRadius, buttonStrokePaint)

        val symSize = faceBtnRadius * 0.44f
        symbolPaint.color = when {
            pressed -> Color.parseColor("#0055CC")
            theme.useClassicColoredSymbols -> when (type) {
                0 -> Color.parseColor("#2ECC71")
                1 -> Color.parseColor("#FF5252")
                2 -> Color.parseColor("#4DA6FF")
                else -> Color.parseColor("#FF70B8")
            }
            else -> theme.symbolColor
        }
        symbolPaint.strokeWidth = max(3f, faceBtnRadius * 0.13f)

        when (type) {
            0 -> {
                tmpPath.reset()
                tmpPath.moveTo(cx, cy - symSize * 0.95f)
                tmpPath.lineTo(cx + symSize * 0.92f, cy + symSize * 0.72f)
                tmpPath.lineTo(cx - symSize * 0.92f, cy + symSize * 0.72f)
                tmpPath.close()
                canvas.drawPath(tmpPath, symbolPaint)
            }
            1 -> canvas.drawCircle(cx, cy, symSize * 0.88f, symbolPaint)
            2 -> {
                val s = symSize * 0.78f
                canvas.drawLine(cx - s, cy - s, cx + s, cy + s, symbolPaint)
                canvas.drawLine(cx + s, cy - s, cx - s, cy + s, symbolPaint)
            }
            3 -> {
                val s = symSize * 0.78f
                canvas.drawRect(cx - s, cy - s, cx + s, cy + s, symbolPaint)
            }
        }

        canvas.restore()
        buttonFillPaint.shader = null
    }

    private fun drawSpeakerGrille(canvas: Canvas) {
        dotPaint.color = Color.parseColor("#090B0F")
        val dotR = max(2.2f, viewW * 0.0026f)
        val spacing = dotR * 3.2f
        val startY = psCy - psRadius - spacing * 3.1f
        val cx = psCx

        for (i in -2..2) {
            canvas.drawCircle(cx + i * spacing, startY, dotR, dotPaint)
        }
        for (i in 0 until 4) {
            val offset = (i - 1.5f) * spacing
            canvas.drawCircle(cx + offset, startY + spacing * 0.9f, dotR, dotPaint)
        }
    }

    private fun drawPsButton(canvas: Canvas) {
        val scale = 1f - animPs * 0.08f
        canvas.save()
        canvas.scale(scale, scale, psCx, psCy)

        buttonFillPaint.shader = RadialGradient(
            psCx - psRadius * 0.25f,
            psCy - psRadius * 0.25f,
            psRadius * 1.15f,
            if (controllerState.ps) Color.parseColor("#1E88FF") else Color.parseColor("#2E3442"),
            if (controllerState.ps) Color.parseColor("#004499") else Color.parseColor("#111319"),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(psCx, psCy, psRadius, buttonFillPaint)

        buttonStrokePaint.color = if (controllerState.ps) Color.parseColor("#66B5FF") else Color.parseColor("#4A5366")
        buttonStrokePaint.strokeWidth = 2f
        canvas.drawCircle(psCx, psCy, psRadius, buttonStrokePaint)

        labelPaint.color = if (controllerState.ps) Color.WHITE else Color.parseColor("#A9B4C9")
        labelPaint.textSize = psRadius * 0.72f
        val baseline = psCy - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
        canvas.drawText("PS", psCx, baseline, labelPaint)

        canvas.restore()
        buttonFillPaint.shader = null
    }

    private fun drawMicMuteBar(canvas: Canvas) {
        val r = micMuteRect.height() * 0.5f
        buttonFillPaint.shader = null
        buttonFillPaint.color = if (controllerState.micMute) {
            Color.parseColor("#FF9F1A")
        } else {
            Color.parseColor("#3B4252")
        }
        canvas.drawRoundRect(micMuteRect, r, r, buttonFillPaint)

        labelPaint.color = if (controllerState.micMute) Color.parseColor("#FF9F1A") else Color.parseColor("#8A94A8")
        labelPaint.textSize = micMuteRect.height() * 0.90f
        canvas.drawText("MIC", micMuteRect.centerX(), micMuteRect.bottom + micMuteRect.height() * 1.1f, labelPaint)
    }

    private fun drawAnalogStick(
        canvas: Canvas,
        cx: Float,
        cy: Float,
        wellRadius: Float,
        normX: Float,
        normY: Float,
        isPressedL3R3: Boolean
    ) {
        val knobR = wellRadius * 0.64f
        val travel = wellRadius * 0.64f

        buttonFillPaint.shader = RadialGradient(
            cx, cy, wellRadius,
            Color.parseColor("#0B0D12"),
            Color.parseColor("#232834"),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, wellRadius, buttonFillPaint)

        buttonStrokePaint.color = if (isPressedL3R3) Color.parseColor("#0078FF") else Color.parseColor("#394052")
        buttonStrokePaint.strokeWidth = if (isPressedL3R3) 3.5f else 2f
        canvas.drawCircle(cx, cy, wellRadius, buttonStrokePaint)

        val kx = cx + normX * travel
        val ky = cy + normY * travel

        buttonFillPaint.shader = null
        buttonFillPaint.color = Color.argb(145, 0, 0, 0)
        canvas.drawCircle(kx + 3f, ky + 6f, knobR * 1.02f, buttonFillPaint)

        buttonFillPaint.shader = RadialGradient(
            kx - knobR * 0.2f,
            ky - knobR * 0.25f,
            knobR * 1.15f,
            Color.parseColor("#3A404E"),
            Color.parseColor("#181B22"),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(kx, ky, knobR, buttonFillPaint)

        buttonFillPaint.shader = RadialGradient(
            kx + knobR * 0.15f,
            ky + knobR * 0.15f,
            knobR * 0.72f,
            Color.parseColor("#151820"),
            Color.parseColor("#2C313E"),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(kx, ky, knobR * 0.68f, buttonFillPaint)

        buttonStrokePaint.color = if (isPressedL3R3) Color.parseColor("#4DA6FF") else Color.parseColor("#4E5668")
        buttonStrokePaint.strokeWidth = 2f
        canvas.drawCircle(kx, ky, knobR, buttonStrokePaint)
        buttonFillPaint.shader = null
    }

    private fun drawL3R3Pill(canvas: Canvas, rect: RectF, label: String, pressed: Boolean, anim: Float) {
        val scale = 1f - anim * 0.08f
        canvas.save()
        canvas.scale(scale, scale, rect.centerX(), rect.centerY())

        val r = rect.height() * 0.5f
        buttonFillPaint.shader = null
        buttonFillPaint.color = if (pressed) Color.parseColor("#0078FF") else Color.parseColor("#252B38")
        canvas.drawRoundRect(rect, r, r, buttonFillPaint)

        buttonStrokePaint.color = if (pressed) Color.parseColor("#7CC0FF") else Color.parseColor("#465066")
        buttonStrokePaint.strokeWidth = 1.8f
        canvas.drawRoundRect(rect, r, r, buttonStrokePaint)

        labelPaint.color = if (pressed) Color.WHITE else Color.parseColor("#C2CCE0")
        labelPaint.textSize = rect.height() * 0.48f
        val baseline = rect.centerY() - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
        canvas.drawText(label, rect.centerX(), baseline, labelPaint)

        canvas.restore()
    }

    private fun getGroupBounds(id: ControlGroupId): RectF {
        val w = viewW
        val h = viewH
        val baseStickR = min(w, h) * 0.145f
        return when (id) {
            ControlGroupId.L2 -> RectF(l2Rect)
            ControlGroupId.L1 -> RectF(l1Rect)
            ControlGroupId.R2 -> RectF(r2Rect)
            ControlGroupId.R1 -> RectF(r1Rect)
            ControlGroupId.TOUCHPAD -> RectF(touchpadRect)
            ControlGroupId.CREATE -> RectF(createRect)
            ControlGroupId.OPTIONS -> RectF(optionsRect)
            ControlGroupId.L3 -> RectF(l3Rect)
            ControlGroupId.R3 -> RectF(r3Rect)
            ControlGroupId.MIC -> RectF(micMuteRect.left - 12f, micMuteRect.top - 12f, micMuteRect.right + 12f, micMuteRect.bottom + 24f)
            ControlGroupId.PS -> RectF(psCx - psRadius * 1.2f, psCy - psRadius * 1.2f, psCx + psRadius * 1.2f, psCy + psRadius * 1.2f)
            ControlGroupId.DPAD -> RectF(dpadCx - dpadRadius, dpadCy - dpadRadius, dpadCx + dpadRadius, dpadCy + dpadRadius)
            ControlGroupId.FACE -> {
                val r = faceOrbit + faceBtnRadius * 1.15f
                RectF(faceCx - r, faceCy - r, faceCx + r, faceCy + r)
            }
            ControlGroupId.LEFT_STICK -> {
                val r = baseStickR * layoutConfig.get(ControlGroupId.LEFT_STICK).scale
                RectF(leftStickCx - r, leftStickCy - r, leftStickCx + r, leftStickCy + r)
            }
            ControlGroupId.RIGHT_STICK -> {
                val r = baseStickR * layoutConfig.get(ControlGroupId.RIGHT_STICK).scale
                RectF(rightStickCx - r, rightStickCy - r, rightStickCx + r, rightStickCy + r)
            }
        }
    }

    private fun drawEditModeOverlay(canvas: Canvas) {
        // Subtle dim wash over screen so selection boxes pop cleanly
        canvas.drawColor(Color.argb(68, 8, 12, 20))

        for (id in ControlGroupId.entries) {
            val b = getGroupBounds(id)
            val isSel = id == selectedGroup
            editDashPaint.color = if (isSel) Color.parseColor("#00E5FF") else Color.argb(170, 95, 170, 255)
            editDashPaint.strokeWidth = if (isSel) 4f else 2.2f
            canvas.drawRoundRect(b, 14f, 14f, editDashPaint)

            if (isSel) {
                buttonFillPaint.shader = null
                buttonFillPaint.color = Color.argb(38, 0, 229, 255)
                canvas.drawRoundRect(b, 14f, 14f, buttonFillPaint)
            }
        }

        // Floating Editor Toolbar
        val tbR = editToolbarRect.height() * 0.35f
        buttonFillPaint.shader = null
        buttonFillPaint.color = Color.argb(242, 16, 21, 32)
        canvas.drawRoundRect(editToolbarRect, tbR, tbR, buttonFillPaint)

        buttonStrokePaint.color = Color.parseColor("#00A8FF")
        buttonStrokePaint.strokeWidth = 2.5f
        canvas.drawRoundRect(editToolbarRect, tbR, tbR, buttonStrokePaint)

        drawToolbarButton(canvas, tbMinusRect, "−", Color.parseColor("#2A3346"), pressed = pressedToolbarBtn == 0)
        drawToolbarButton(canvas, tbPlusRect, "+", Color.parseColor("#2A3346"), pressed = pressedToolbarBtn == 1)
        drawToolbarButton(canvas, tbRemapRect, "Mapear", Color.parseColor("#35415C"), pressed = pressedToolbarBtn == 2)
        drawToolbarButton(canvas, tbResetRect, "Resetar", Color.parseColor("#472C35"), pressed = pressedToolbarBtn == 3)
        drawToolbarButton(canvas, tbSaveRect, "Salvar", Color.parseColor("#0078FF"), pressed = pressedToolbarBtn == 4)

        val scalePct = (layoutConfig.get(selectedGroup).scale * 100f).roundToInt()
        val infoLeft = tbPlusRect.right + 10f
        val infoRight = tbRemapRect.left - 10f
        val infoCx = (infoLeft + infoRight) * 0.5f
        labelPaint.color = Color.WHITE
        labelPaint.textSize = editToolbarRect.height() * 0.27f
        val baseline = editToolbarRect.centerY() - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
        canvas.drawText("${selectedGroup.label} ($scalePct%)", infoCx, baseline, labelPaint)
    }

    private fun drawToolbarButton(canvas: Canvas, rect: RectF, text: String, fill: Int, pressed: Boolean) {
        val r = rect.height() * 0.32f
        buttonFillPaint.shader = null
        buttonFillPaint.color = if (pressed) Color.parseColor("#4DA6FF") else fill
        canvas.drawRoundRect(rect, r, r, buttonFillPaint)

        buttonStrokePaint.color = Color.argb(120, 255, 255, 255)
        buttonStrokePaint.strokeWidth = 1.5f
        canvas.drawRoundRect(rect, r, r, buttonStrokePaint)

        labelPaint.color = Color.WHITE
        labelPaint.textSize = rect.height() * 0.40f
        val baseline = rect.centerY() - (labelPaint.descent() + labelPaint.ascent()) * 0.5f
        canvas.drawText(text, rect.centerX(), baseline, labelPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (isEditMode) {
            return handleEditModeTouch(event)
        }

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val idx = event.actionIndex
                val id = event.getPointerId(idx)
                handlePointerDown(id, event.getX(idx), event.getY(idx))
            }
            MotionEvent.ACTION_MOVE -> {
                val activeIds = HashSet<Int>(event.pointerCount)
                for (i in 0 until event.pointerCount) {
                    val id = event.getPointerId(i)
                    activeIds.add(id)
                    handlePointerMove(id, event.getX(i), event.getY(i))
                }
                if (pointerMap.isNotEmpty()) {
                    val staleIds = pointerMap.keys.filter { it !in activeIds }
                    for (stale in staleIds) {
                        handlePointerUp(stale)
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val idx = event.actionIndex
                val id = event.getPointerId(idx)
                handlePointerUp(id)
            }
            MotionEvent.ACTION_CANCEL -> resetAllInputs()
        }
        return true
    }

    private fun handleEditModeTouch(event: MotionEvent): Boolean {
        val x = event.x
        val y = event.y
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pressedToolbarBtn = when {
                    tbMinusRect.contains(x, y) -> 0
                    tbPlusRect.contains(x, y) -> 1
                    tbRemapRect.contains(x, y) -> 2
                    tbResetRect.contains(x, y) -> 3
                    tbSaveRect.contains(x, y) -> 4
                    else -> -1
                }
                if (pressedToolbarBtn >= 0) {
                    hapticEngine?.onFaceButtonPress()
                    invalidate()
                    return true
                }

                // Select whichever group was tapped (check smaller/foreground controls first)
                val hitOrder = listOf(
                    ControlGroupId.L3, ControlGroupId.R3,
                    ControlGroupId.PS, ControlGroupId.MIC,
                    ControlGroupId.CREATE, ControlGroupId.OPTIONS,
                    ControlGroupId.L1, ControlGroupId.L2,
                    ControlGroupId.R1, ControlGroupId.R2,
                    ControlGroupId.LEFT_STICK, ControlGroupId.RIGHT_STICK,
                    ControlGroupId.DPAD, ControlGroupId.FACE,
                    ControlGroupId.TOUCHPAD
                )
                for (id in hitOrder) {
                    val b = getGroupBounds(id)
                    if (hitRectExpanded(b, x, y, 12f)) {
                        selectedGroup = id
                        dragPointerId = event.getPointerId(0)
                        dragLastX = x
                        dragLastY = y
                        computeEditToolbarRect()
                        hapticEngine?.onDpadTick()
                        invalidate()
                        return true
                    }
                }
            }
            MotionEvent.ACTION_MOVE -> {
                if (dragPointerId != MotionEvent.INVALID_POINTER_ID && viewW > 0f && viewH > 0f) {
                    val idx = event.findPointerIndex(dragPointerId)
                    if (idx >= 0) {
                        val curX = event.getX(idx)
                        val curY = event.getY(idx)
                        val deltaDx = (curX - dragLastX) / viewW
                        val deltaDy = (curY - dragLastY) / viewH
                        dragLastX = curX
                        dragLastY = curY

                        val cur = layoutConfig.get(selectedGroup)
                        val before = getGroupBounds(selectedGroup)
                        layoutConfig.set(
                            selectedGroup,
                            GroupTransform(cur.dx + deltaDx, cur.dy + deltaDy, cur.scale)
                        )
                        recomputeGeometry()
                        val after = getGroupBounds(selectedGroup)
                        val actualDx = cur.dx + (after.centerX() - before.centerX()) / viewW
                        val actualDy = cur.dy + (after.centerY() - before.centerY()) / viewH
                        layoutConfig.set(
                            selectedGroup,
                            GroupTransform(actualDx, actualDy, cur.scale)
                        )
                        computeEditToolbarRect()
                        invalidate()
                    }
                }
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                dragPointerId = MotionEvent.INVALID_POINTER_ID
                val btn = pressedToolbarBtn
                pressedToolbarBtn = -1
                if (btn >= 0) {
                    when (btn) {
                        0 -> {
                            val cur = layoutConfig.get(selectedGroup)
                            layoutConfig.set(selectedGroup, cur.copy(scale = cur.scale - 0.08f))
                            recomputeGeometry()
                        }
                        1 -> {
                            val cur = layoutConfig.get(selectedGroup)
                            layoutConfig.set(selectedGroup, cur.copy(scale = cur.scale + 0.08f))
                            recomputeGeometry()
                        }
                        2 -> listener?.onRemapRequested()
                        3 -> {
                            layoutConfig.reset()
                            recomputeGeometry()
                        }
                        4 -> {
                            isEditMode = false
                            listener?.onLayoutSaved(layoutConfig)
                        }
                    }
                }
                invalidate()
            }
        }
        return true
    }

    private fun handlePointerDown(pointerId: Int, x: Float, y: Float) {
        if (hubIconRect.contains(x, y)) {
            pointerMap[pointerId] = PointerAssignment(Zone.UI_HUB)
            hapticEngine?.onFaceButtonPress()
            return
        }
        if (editIconRect.contains(x, y)) {
            pointerMap[pointerId] = PointerAssignment(Zone.UI_EDIT)
            hapticEngine?.onFaceButtonPress()
            return
        }
        if (btIconRect.contains(x, y)) {
            pointerMap[pointerId] = PointerAssignment(Zone.UI_BT)
            hapticEngine?.onFaceButtonPress()
            return
        }
        if (settingsIconRect.contains(x, y)) {
            pointerMap[pointerId] = PointerAssignment(Zone.UI_SETTINGS)
            hapticEngine?.onFaceButtonPress()
            return
        }

        val mag = settings.magneticHitboxesEnabled
        val shoulderPad = if (mag) 24f else 14f
        val triggerPad = if (mag) 24f else 16f
        val stickMult = if (mag) 1.45f else 1.25f
        val dpadMult = if (mag) 1.55f else 1.20f
        val faceMarginMult = if (mag) 1.70f else 1.25f

        if (hitRectExpanded(l2Rect, x, y, triggerPad)) {
            pointerMap[pointerId] = PointerAssignment(Zone.L2)
            updateTriggerFromTouch(isLeft = true, y = y)
            return
        }
        if (hitRectExpanded(r2Rect, x, y, triggerPad)) {
            pointerMap[pointerId] = PointerAssignment(Zone.R2)
            updateTriggerFromTouch(isLeft = false, y = y)
            return
        }
        if (hitRectExpanded(l1Rect, x, y, shoulderPad)) {
            pointerMap[pointerId] = PointerAssignment(Zone.L1)
            if (!controllerState.l1) {
                controllerState.l1 = true
                hapticEngine?.onBumperPress()
                notifyStateChanged()
                scheduleAnimation()
            }
            return
        }
        if (hitRectExpanded(r1Rect, x, y, shoulderPad)) {
            pointerMap[pointerId] = PointerAssignment(Zone.R1)
            if (!controllerState.r1) {
                controllerState.r1 = true
                hapticEngine?.onBumperPress()
                notifyStateChanged()
                scheduleAnimation()
            }
            return
        }

        val leftStickR = (min(viewW, viewH) * 0.145f) * layoutConfig.get(ControlGroupId.LEFT_STICK).scale
        if (hypot(x - leftStickCx, y - leftStickCy) <= leftStickR * stickMult) {
            pointerMap[pointerId] = PointerAssignment(Zone.LEFT_STICK)
            if (settings.doubleTapL3R3) {
                val now = SystemClock.uptimeMillis()
                if (now - lastLeftStickDownMs <= 260L) {
                    doubleTapL3Active = true
                    doubleTapL3PointerId = pointerId
                    controllerState.l3 = true
                    hapticEngine?.onBumperPress()
                }
                lastLeftStickDownMs = now
            }
            updateStickFromTouch(isLeft = true, x = x, y = y)
            return
        }

        val rightStickR = (min(viewW, viewH) * 0.145f) * layoutConfig.get(ControlGroupId.RIGHT_STICK).scale
        if (hypot(x - rightStickCx, y - rightStickCy) <= rightStickR * stickMult) {
            pointerMap[pointerId] = PointerAssignment(Zone.RIGHT_STICK)
            if (settings.doubleTapL3R3) {
                val now = SystemClock.uptimeMillis()
                if (now - lastRightStickDownMs <= 260L) {
                    doubleTapR3Active = true
                    doubleTapR3PointerId = pointerId
                    controllerState.r3 = true
                    hapticEngine?.onBumperPress()
                }
                lastRightStickDownMs = now
            }
            updateStickFromTouch(isLeft = false, x = x, y = y)
            return
        }

        if (settings.showDedicatedL3R3 && hitRectExpanded(l3Rect, x, y, 16f)) {
            pointerMap[pointerId] = PointerAssignment(Zone.L3)
            controllerState.l3 = true
            hapticEngine?.onBumperPress()
            notifyStateChanged()
            scheduleAnimation()
            return
        }
        if (settings.showDedicatedL3R3 && hitRectExpanded(r3Rect, x, y, 16f)) {
            pointerMap[pointerId] = PointerAssignment(Zone.R3)
            controllerState.r3 = true
            hapticEngine?.onBumperPress()
            notifyStateChanged()
            scheduleAnimation()
            return
        }

        if (hypot(x - dpadCx, y - dpadCy) <= dpadRadius * dpadMult) {
            val dir = computeDpadDirection(x, y)
            pointerMap[pointerId] = PointerAssignment(Zone.DPAD, dir)
            if (dir != controllerState.dpad) {
                controllerState.dpad = dir
                if (dir != ControllerState.DPAD_NEUTRAL) {
                    hapticEngine?.onDpadTick()
                }
                notifyStateChanged()
                invalidate()
            }
            return
        }

        if (hypot(x - faceCx, y - faceCy) <= faceOrbit + faceBtnRadius * faceMarginMult) {
            val btnIdx = findClosestFaceButton(x, y)
            if (btnIdx >= 0) {
                pointerMap[pointerId] = PointerAssignment(Zone.FACE_CLUSTER, btnIdx)
                syncFaceButtonsFromPointers(fireHaptic = true, newlyPressedHint = btnIdx)
                return
            }
        }

        if (hitRectExpanded(createRect, x, y, 18f)) {
            pointerMap[pointerId] = PointerAssignment(Zone.CREATE)
            controllerState.create = true
            hapticEngine?.onSystemButtonPress()
            notifyStateChanged()
            scheduleAnimation()
            return
        }
        if (hitRectExpanded(optionsRect, x, y, 18f)) {
            pointerMap[pointerId] = PointerAssignment(Zone.OPTIONS)
            controllerState.options = true
            hapticEngine?.onSystemButtonPress()
            notifyStateChanged()
            scheduleAnimation()
            return
        }
        if (hypot(x - psCx, y - psCy) <= psRadius * 1.45f) {
            pointerMap[pointerId] = PointerAssignment(Zone.PS)
            controllerState.ps = true
            hapticEngine?.onSystemButtonPress()
            notifyStateChanged()
            scheduleAnimation()
            return
        }
        if (hitRectExpanded(micMuteRect, x, y, 20f)) {
            pointerMap[pointerId] = PointerAssignment(Zone.MIC_MUTE)
            controllerState.micMute = !controllerState.micMute
            hapticEngine?.onDpadTick()
            notifyStateChanged()
            invalidate()
            return
        }
        if (!isStreamingOverlay && touchpadRect.contains(x, y)) {
            pointerMap[pointerId] = PointerAssignment(Zone.TOUCHPAD)
            controllerState.touchpad = true
            hapticEngine?.onSystemButtonPress()
            notifyStateChanged()
            scheduleAnimation()
            return
        }

        hapticEngine?.onMissedTouchFeedback()
    }

    private fun handlePointerMove(pointerId: Int, x: Float, y: Float) {
        val assign = pointerMap[pointerId] ?: return
        when (assign.zone) {
            Zone.LEFT_STICK -> updateStickFromTouch(isLeft = true, x = x, y = y)
            Zone.RIGHT_STICK -> updateStickFromTouch(isLeft = false, x = x, y = y)
            Zone.L2 -> updateTriggerFromTouch(isLeft = true, y = y)
            Zone.R2 -> updateTriggerFromTouch(isLeft = false, y = y)
            Zone.DPAD -> {
                val dir = computeDpadDirection(x, y)
                if (dir != assign.subState) {
                    assign.subState = dir
                    controllerState.dpad = dir
                    if (dir != ControllerState.DPAD_NEUTRAL) {
                        hapticEngine?.onDpadTick()
                    }
                    notifyStateChanged()
                    invalidate()
                }
            }
            Zone.FACE_CLUSTER -> Unit // Locked strictly to the button pressed on ACTION_DOWN
            else -> Unit
        }
    }

    private fun handlePointerUp(pointerId: Int) {
        val assign = pointerMap.remove(pointerId) ?: return
        when (assign.zone) {
            Zone.UI_HUB -> listener?.onHubButtonClicked()
            Zone.UI_EDIT -> listener?.onEditLayoutClicked()
            Zone.UI_BT -> listener?.onBluetoothButtonClicked()
            Zone.UI_SETTINGS -> listener?.onSettingsButtonClicked()
            Zone.LEFT_STICK -> {
                controllerState.lx = 0f
                controllerState.ly = 0f
                leftStickEdgeFired = false
                leftStickLeftCenter = false
                leftStickRimSector = -1
                if (pointerId == doubleTapL3PointerId) {
                    doubleTapL3Active = false
                    doubleTapL3PointerId = MotionEvent.INVALID_POINTER_ID
                    controllerState.l3 = hasPointerInZone(Zone.L3)
                }
                notifyStateChanged()
                scheduleAnimation()
            }
            Zone.RIGHT_STICK -> {
                controllerState.rx = 0f
                controllerState.ry = 0f
                rightStickEdgeFired = false
                rightStickLeftCenter = false
                rightStickRimSector = -1
                if (pointerId == doubleTapR3PointerId) {
                    doubleTapR3Active = false
                    doubleTapR3PointerId = MotionEvent.INVALID_POINTER_ID
                    controllerState.r3 = hasPointerInZone(Zone.R3)
                }
                notifyStateChanged()
                scheduleAnimation()
            }
            Zone.L2 -> {
                if (!hasPointerInZone(Zone.L2)) {
                    controllerState.l2 = if (hwL2Pressed) 1f else 0f
                    l2Step = 0
                    hapticEngine?.onBumperRelease()
                    notifyStateChanged()
                    scheduleAnimation()
                }
            }
            Zone.R2 -> {
                if (!hasPointerInZone(Zone.R2)) {
                    controllerState.r2 = if (hwR2Pressed) 1f else 0f
                    r2Step = 0
                    hapticEngine?.onBumperRelease()
                    notifyStateChanged()
                    scheduleAnimation()
                }
            }
            Zone.L1 -> {
                val stillHeld = hasPointerInZone(Zone.L1)
                if (controllerState.l1 && !stillHeld) hapticEngine?.onBumperRelease()
                controllerState.l1 = stillHeld
                notifyStateChanged()
                scheduleAnimation()
            }
            Zone.R1 -> {
                val stillHeld = hasPointerInZone(Zone.R1)
                if (controllerState.r1 && !stillHeld) hapticEngine?.onBumperRelease()
                controllerState.r1 = stillHeld
                notifyStateChanged()
                scheduleAnimation()
            }
            Zone.L3 -> {
                controllerState.l3 = doubleTapL3Active || hasPointerInZone(Zone.L3)
                notifyStateChanged()
                scheduleAnimation()
            }
            Zone.R3 -> {
                controllerState.r3 = doubleTapR3Active || hasPointerInZone(Zone.R3)
                notifyStateChanged()
                scheduleAnimation()
            }
            Zone.DPAD -> {
                val otherDpad = pointerMap.values.firstOrNull { it.zone == Zone.DPAD }
                controllerState.dpad = otherDpad?.subState ?: ControllerState.DPAD_NEUTRAL
                notifyStateChanged()
                invalidate()
            }
            Zone.FACE_CLUSTER -> syncFaceButtonsFromPointers(fireHaptic = false)
            Zone.CREATE -> {
                controllerState.create = hasPointerInZone(Zone.CREATE)
                notifyStateChanged()
                scheduleAnimation()
            }
            Zone.OPTIONS -> {
                controllerState.options = hasPointerInZone(Zone.OPTIONS)
                notifyStateChanged()
                scheduleAnimation()
            }
            Zone.PS -> {
                controllerState.ps = hasPointerInZone(Zone.PS)
                notifyStateChanged()
                scheduleAnimation()
            }
            Zone.TOUCHPAD -> {
                controllerState.touchpad = hasPointerInZone(Zone.TOUCHPAD)
                notifyStateChanged()
                scheduleAnimation()
            }
            Zone.MIC_MUTE -> Unit
        }
    }

    private fun hasPointerInZone(zone: Zone): Boolean = pointerMap.values.any { it.zone == zone }

    private fun syncFaceButtonsFromPointers(fireHaptic: Boolean, newlyPressedHint: Int = -1) {
        val activeButtons = HashSet<Int>()
        for (p in pointerMap.values) {
            if (p.zone == Zone.FACE_CLUSTER && p.subState in 0..3) {
                activeButtons.add(p.subState)
            }
        }
        val newTriangle = 0 in activeButtons
        val newCircle = 1 in activeButtons
        val newCross = 2 in activeButtons
        val newSquare = 3 in activeButtons

        val newlyPressedIdx = when {
            newTriangle && !controllerState.triangle -> 0
            newCircle && !controllerState.circle -> 1
            newCross && !controllerState.cross -> 2
            newSquare && !controllerState.square -> 3
            else -> if (newlyPressedHint in 0..3) newlyPressedHint else -1
        }

        val anyReleased = (!newTriangle && controllerState.triangle) ||
            (!newCircle && controllerState.circle) ||
            (!newCross && controllerState.cross) ||
            (!newSquare && controllerState.square)

        controllerState.triangle = newTriangle
        controllerState.circle = newCircle
        controllerState.cross = newCross
        controllerState.square = newSquare

        if (fireHaptic && newlyPressedIdx >= 0) {
            hapticEngine?.onFaceButtonPress(newlyPressedIdx)
        } else if (anyReleased) {
            hapticEngine?.onFaceButtonRelease()
        }

        notifyStateChanged()
        scheduleAnimation()
    }

    private fun findClosestFaceButton(x: Float, y: Float): Int {
        val centers = arrayOf(
            faceCx to (faceCy - faceOrbit),
            (faceCx + faceOrbit) to faceCy,
            faceCx to (faceCy + faceOrbit),
            (faceCx - faceOrbit) to faceCy
        )
        var bestIdx = -1
        var bestDist = Float.MAX_VALUE
        val maxCapture = faceBtnRadius * (if (settings.magneticHitboxesEnabled) 1.85f else 1.15f)
        for (i in centers.indices) {
            val d = hypot(x - centers[i].first, y - centers[i].second)
            if (d < bestDist && d <= maxCapture) {
                bestDist = d
                bestIdx = i
            }
        }
        return bestIdx
    }

    private fun computeDpadDirection(x: Float, y: Float): Int {
        val dx = x - dpadCx
        val dy = y - dpadCy
        val dist = hypot(dx, dy)
        if (dist < dpadRadius * 0.16f) return ControllerState.DPAD_NEUTRAL

        var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
        deg = (deg + 90f + 360f) % 360f
        return (((deg + 22.5f) / 45f).toInt()) % 8
    }

    private fun updateStickFromTouch(isLeft: Boolean, x: Float, y: Float) {
        val cx = if (isLeft) leftStickCx else rightStickCx
        val cy = if (isLeft) leftStickCy else rightStickCy
        val groupScale = layoutConfig.get(
            if (isLeft) ControlGroupId.LEFT_STICK else ControlGroupId.RIGHT_STICK
        ).scale
        val travel = (min(viewW, viewH) * 0.145f * groupScale) * 0.64f
        val dx = x - cx
        val dy = y - cy
        val dist = hypot(dx, dy)
        val rawMag = (dist / travel).coerceIn(0f, 1f)
        val deadzone = settings.stickDeadzone.coerceIn(0f, 0.25f)

        val mappedX: Float
        val mappedY: Float
        val visX: Float
        val visY: Float

        if (rawMag <= deadzone || dist < 0.001f) {
            mappedX = 0f
            mappedY = 0f
            visX = (dx / travel).coerceIn(-1f, 1f)
            visY = (dy / travel).coerceIn(-1f, 1f)
        } else {
            val normX = dx / dist
            val normY = dy / dist
            val normalizedMag = ((rawMag - deadzone) / (1f - deadzone)).coerceIn(0f, 1f)
            val curvedMag = normalizedMag.pow(settings.stickCurveExponent.coerceIn(1f, 2.5f))
            mappedX = normX * curvedMag
            mappedY = normY * curvedMag
            visX = normX * rawMag
            visY = normY * rawMag
        }

        val rimSector = if (rawMag >= 0.90f) {
            var deg = Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())).toFloat()
            deg = (deg + 90f + 360f) % 360f
            (((deg + 45f) / 90f).toInt()) % 4
        } else -1

        if (isLeft) {
            controllerState.lx = mappedX
            controllerState.ly = mappedY
            leftStickVisualX = visX
            leftStickVisualY = visY
            if (rawMag >= 0.30f) {
                leftStickLeftCenter = true
            } else if (leftStickLeftCenter && rawMag <= deadzone + 0.04f) {
                leftStickLeftCenter = false
                hapticEngine?.onStickCenterCross()
            }
            if (rawMag >= 0.95f && !leftStickEdgeFired) {
                leftStickEdgeFired = true
                hapticEngine?.onStickEdgeHit()
            } else if (rawMag < 0.85f) {
                leftStickEdgeFired = false
            }
            if (rimSector >= 0) {
                if (leftStickRimSector >= 0 && leftStickRimSector != rimSector) {
                    hapticEngine?.onStickRimNotch()
                }
                leftStickRimSector = rimSector
            } else {
                leftStickRimSector = -1
            }
        } else {
            controllerState.rx = mappedX
            controllerState.ry = mappedY
            rightStickVisualX = visX
            rightStickVisualY = visY
            if (rawMag >= 0.30f) {
                rightStickLeftCenter = true
            } else if (rightStickLeftCenter && rawMag <= deadzone + 0.04f) {
                rightStickLeftCenter = false
                hapticEngine?.onStickCenterCross()
            }
            if (rawMag >= 0.95f && !rightStickEdgeFired) {
                rightStickEdgeFired = true
                hapticEngine?.onStickEdgeHit()
            } else if (rawMag < 0.85f) {
                rightStickEdgeFired = false
            }
            if (rimSector >= 0) {
                if (rightStickRimSector >= 0 && rightStickRimSector != rimSector) {
                    hapticEngine?.onStickRimNotch()
                }
                rightStickRimSector = rimSector
            } else {
                rightStickRimSector = -1
            }
        }

        notifyStateChanged()
        invalidate()
    }

    private fun updateTriggerFromTouch(isLeft: Boolean, y: Float) {
        val rect = if (isLeft) l2Rect else r2Rect
        val value = if (!settings.analogSlideTriggers) {
            1f
        } else {
            ((y - rect.top) / rect.height()).coerceIn(0.25f, 1f)
        }

        val step = when {
            value >= 0.95f -> 3
            value >= 0.62f -> 2
            value >= 0.28f -> 1
            else -> 0
        }

        if (isLeft) {
            val prev = l2Step
            if (step != prev && step > 0) {
                hapticEngine?.onAdaptiveTriggerStep(step, isPressing = step > prev)
            }
            l2Step = step
            controllerState.l2 = value
        } else {
            val prev = r2Step
            if (step != prev && step > 0) {
                hapticEngine?.onAdaptiveTriggerStep(step, isPressing = step > prev)
            }
            r2Step = step
            controllerState.r2 = value
        }

        notifyStateChanged()
        scheduleAnimation()
    }

    private fun hitRectExpanded(rect: RectF, x: Float, y: Float, pad: Float): Boolean {
        return x >= rect.left - pad && x <= rect.right + pad &&
            y >= rect.top - pad && y <= rect.bottom + pad
    }

    private fun notifyStateChanged() {
        listener?.onControllerStateChanged(controllerState)
    }

    private fun scheduleAnimation() {
        if (!animationRunning) {
            animationRunning = true
            postOnAnimation(animationFrameRunnable)
        }
    }

    private fun stepAnimations() {
        var needsMore = false
        val speed = 0.34f

        fun approach(current: Float, target: Float): Float {
            val next = current + (target - current) * speed
            return if (abs(next - target) < 0.01f) {
                target
            } else {
                needsMore = true
                next
            }
        }

        animCross = approach(animCross, if (controllerState.cross) 1f else 0f)
        animCircle = approach(animCircle, if (controllerState.circle) 1f else 0f)
        animSquare = approach(animSquare, if (controllerState.square) 1f else 0f)
        animTriangle = approach(animTriangle, if (controllerState.triangle) 1f else 0f)
        animL1 = approach(animL1, if (controllerState.l1) 1f else 0f)
        animR1 = approach(animR1, if (controllerState.r1) 1f else 0f)
        animL2 = approach(animL2, controllerState.l2)
        animR2 = approach(animR2, controllerState.r2)
        animPs = approach(animPs, if (controllerState.ps) 1f else 0f)
        animTouchpad = approach(animTouchpad, if (controllerState.touchpad) 1f else 0f)
        animCreate = approach(animCreate, if (controllerState.create) 1f else 0f)
        animOptions = approach(animOptions, if (controllerState.options) 1f else 0f)
        animL3 = approach(animL3, if (controllerState.l3) 1f else 0f)
        animR3 = approach(animR3, if (controllerState.r3) 1f else 0f)

        if (!hasPointerInZone(Zone.LEFT_STICK)) {
            leftStickVisualX = approach(leftStickVisualX, 0f)
            leftStickVisualY = approach(leftStickVisualY, 0f)
        }
        if (!hasPointerInZone(Zone.RIGHT_STICK)) {
            rightStickVisualX = approach(rightStickVisualX, 0f)
            rightStickVisualY = approach(rightStickVisualY, 0f)
        }

        invalidate()
        if (needsMore) {
            scheduleAnimation()
        }
    }
}
