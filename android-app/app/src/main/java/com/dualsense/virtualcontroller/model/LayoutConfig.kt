package com.dualsense.virtualcontroller.model

enum class ControlGroupId(val label: String) {
    DPAD("D-Pad"),
    FACE("Botões △○✕□"),
    LEFT_STICK("Analógico Esq."),
    RIGHT_STICK("Analógico Dir."),
    L1("L1"),
    L2("L2"),
    R1("R1"),
    R2("R2"),
    L3("L3"),
    R3("R3"),
    CREATE("Create"),
    OPTIONS("Options"),
    PS("Botão PS"),
    MIC("Mic"),
    TOUCHPAD("Touchpad")
}

data class GroupTransform(
    val dx: Float = 0f,
    val dy: Float = 0f,
    val scale: Float = 1f
)

class LayoutConfig(
    val transforms: MutableMap<ControlGroupId, GroupTransform> = mutableMapOf()
) {
    fun get(id: ControlGroupId): GroupTransform = transforms[id] ?: GroupTransform()

    fun set(id: ControlGroupId, transform: GroupTransform) {
        transforms[id] = transform.copy(
            dx = transform.dx.coerceIn(-0.45f, 0.45f),
            dy = transform.dy.coerceIn(-0.45f, 0.45f),
            scale = transform.scale.coerceIn(0.65f, 1.45f)
        )
    }

    fun reset() {
        transforms.clear()
    }

    fun copy(): LayoutConfig {
        val cloned = mutableMapOf<ControlGroupId, GroupTransform>()
        transforms.forEach { (k, v) -> cloned[k] = v.copy() }
        return LayoutConfig(cloned)
    }

    fun serialize(): String {
        return transforms.entries.joinToString(";") { (id, t) ->
            "${id.name}:${t.dx},${t.dy},${t.scale}"
        }
    }

    companion object {
        fun deserialize(raw: String?): LayoutConfig {
            val config = LayoutConfig()
            if (raw.isNullOrBlank()) return config
            raw.split(";").forEach { entry ->
                val parts = entry.split(":")
                if (parts.size != 2) return@forEach
                val id = runCatching { ControlGroupId.valueOf(parts[0]) }.getOrNull() ?: return@forEach
                val vals = parts[1].split(",")
                if (vals.size != 3) return@forEach
                val dx = vals[0].toFloatOrNull() ?: 0f
                val dy = vals[1].toFloatOrNull() ?: 0f
                val scale = vals[2].toFloatOrNull() ?: 1f
                config.set(id, GroupTransform(dx, dy, scale))
            }
            return config
        }
    }
}
