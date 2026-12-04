package com.dualsense.virtualcontroller.model

enum class LogicalButton(val label: String) {
    CROSS("✕ Cruz"),
    CIRCLE("○ Bola"),
    SQUARE("□ Quadrado"),
    TRIANGLE("△ Triângulo"),
    L1("L1"),
    R1("R1"),
    L2("L2"),
    R2("R2"),
    L3("L3"),
    R3("R3"),
    CREATE("Create"),
    OPTIONS("Options"),
    PS("Botão PS"),
    TOUCHPAD("Touchpad")
}

/**
 * Remaps any physical DualSense button/trigger to any logical output button.
 */
class ButtonMapping(
    val map: MutableMap<LogicalButton, LogicalButton> = mutableMapOf()
) {
    fun targetFor(source: LogicalButton): LogicalButton = map[source] ?: source

    fun setMapping(source: LogicalButton, target: LogicalButton) {
        if (source == target) {
            map.remove(source)
        } else {
            map[source] = target
        }
    }

    fun reset() {
        map.clear()
    }

    fun applyFpsSwapPreset() {
        map.clear()
        map[LogicalButton.L1] = LogicalButton.L2
        map[LogicalButton.L2] = LogicalButton.L1
        map[LogicalButton.R1] = LogicalButton.R2
        map[LogicalButton.R2] = LogicalButton.R1
    }

    fun copy(): ButtonMapping = ButtonMapping(map.toMutableMap())

    fun applyTo(raw: ControllerState, out: ControllerState) {
        out.reset()
        out.dpad = raw.dpad
        out.lx = raw.lx
        out.ly = raw.ly
        out.rx = raw.rx
        out.ry = raw.ry
        out.micMute = raw.micMute

        fun emit(target: LogicalButton, pressed: Boolean, analog: Float = if (pressed) 1f else 0f) {
            if (!pressed && analog <= 0.01f) return
            when (target) {
                LogicalButton.CROSS -> out.cross = true
                LogicalButton.CIRCLE -> out.circle = true
                LogicalButton.SQUARE -> out.square = true
                LogicalButton.TRIANGLE -> out.triangle = true
                LogicalButton.L1 -> out.l1 = true
                LogicalButton.R1 -> out.r1 = true
                LogicalButton.L2 -> out.l2 = maxOf(out.l2, analog)
                LogicalButton.R2 -> out.r2 = maxOf(out.r2, analog)
                LogicalButton.L3 -> out.l3 = true
                LogicalButton.R3 -> out.r3 = true
                LogicalButton.CREATE -> out.create = true
                LogicalButton.OPTIONS -> out.options = true
                LogicalButton.PS -> out.ps = true
                LogicalButton.TOUCHPAD -> out.touchpad = true
            }
        }

        emit(targetFor(LogicalButton.CROSS), raw.cross)
        emit(targetFor(LogicalButton.CIRCLE), raw.circle)
        emit(targetFor(LogicalButton.SQUARE), raw.square)
        emit(targetFor(LogicalButton.TRIANGLE), raw.triangle)
        emit(targetFor(LogicalButton.L1), raw.l1)
        emit(targetFor(LogicalButton.R1), raw.r1)
        emit(targetFor(LogicalButton.L2), raw.l2 > 0.25f, raw.l2)
        emit(targetFor(LogicalButton.R2), raw.r2 > 0.25f, raw.r2)
        emit(targetFor(LogicalButton.L3), raw.l3)
        emit(targetFor(LogicalButton.R3), raw.r3)
        emit(targetFor(LogicalButton.CREATE), raw.create)
        emit(targetFor(LogicalButton.OPTIONS), raw.options)
        emit(targetFor(LogicalButton.PS), raw.ps)
        emit(targetFor(LogicalButton.TOUCHPAD), raw.touchpad)
    }

    fun serialize(): String {
        return map.entries.joinToString(";") { (src, dst) -> "${src.name}=${dst.name}" }
    }

    companion object {
        fun deserialize(raw: String?): ButtonMapping {
            val mapping = ButtonMapping()
            if (raw.isNullOrBlank()) return mapping
            raw.split(";").forEach { entry ->
                val parts = entry.split("=")
                if (parts.size != 2) return@forEach
                val src = runCatching { LogicalButton.valueOf(parts[0]) }.getOrNull() ?: return@forEach
                val dst = runCatching { LogicalButton.valueOf(parts[1]) }.getOrNull() ?: return@forEach
                mapping.setMapping(src, dst)
            }
            return mapping
        }
    }
}
