package com.github.updatemanager.core.model

import kotlinx.serialization.Serializable

@Serializable
enum class GlassTier { AUTO, FULL, REDUCED, SCRIM, NONE }

@Serializable
data class ThemeConfig(
    val presetId: String = PRESET_CLEAN,
    val darkTheme: Boolean = false,
    val accentColor: Long = 0xFF2563EB,
    val blurRadius: Float = 0f,
    val cornerRadius: Float = 18f,
    val opacity: Float = 0.98f,
    val highlightStrength: Float = 0.1f,
    val refraction: Float = 0f,
    val dispersion: Float = 0f,
    val ambientGlow: Boolean = false,
    val ambientColor: Long = 0xFF7C3AED,
    val fontScale: Float = 1f,
    val listDensity: Float = 1f,
    val motionScale: Float = 1f,
    val glassTier: GlassTier = GlassTier.NONE,
) {
    companion object {
        const val PRESET_CLEAN = "clean"
        const val PRESET_LIQUID_IOS = "liquid_ios"
        const val PRESET_ORIGINOS = "originos"
        const val PRESET_DARK_FROST = "dark_frost"
        const val PRESET_POWER_SAVE = "power_save"

        val PRESETS: List<ThemePreset> = listOf(
            ThemePreset(
                id = PRESET_CLEAN,
                name = "清爽无玻璃（默认）",
                config = ThemeConfig(
                    presetId = PRESET_CLEAN,
                    darkTheme = false,
                    accentColor = 0xFF2563EB,
                    blurRadius = 0f,
                    cornerRadius = 18f,
                    opacity = 0.98f,
                    highlightStrength = 0.1f,
                    refraction = 0f,
                    dispersion = 0f,
                    ambientGlow = false,
                    glassTier = GlassTier.NONE,
                ),
            ),
            ThemePreset(
                id = PRESET_LIQUID_IOS,
                name = "iOS 液态玻璃",
                config = ThemeConfig(
                    presetId = PRESET_LIQUID_IOS,
                    darkTheme = false,
                    accentColor = 0xFF0A84FF,
                    blurRadius = 34f,
                    cornerRadius = 26f,
                    opacity = 0.42f,
                    highlightStrength = 0.86f,
                    refraction = 0.5f,
                    dispersion = 0.28f,
                    ambientGlow = true,
                    ambientColor = 0xFF7C3AED,
                    glassTier = GlassTier.AUTO,
                ),
            ),
            ThemePreset(
                id = PRESET_ORIGINOS,
                name = "OriginOS 透亮",
                config = ThemeConfig(
                    presetId = PRESET_ORIGINOS,
                    darkTheme = false,
                    accentColor = 0xFF2F6BFF,
                    blurRadius = 26f,
                    cornerRadius = 24f,
                    opacity = 0.56f,
                    highlightStrength = 0.62f,
                    refraction = 0.28f,
                    dispersion = 0.16f,
                    ambientGlow = true,
                    ambientColor = 0xFF38BDF8,
                    glassTier = GlassTier.AUTO,
                ),
            ),
            ThemePreset(
                id = PRESET_DARK_FROST,
                name = "深色磨砂",
                config = ThemeConfig(
                    presetId = PRESET_DARK_FROST,
                    darkTheme = true,
                    accentColor = 0xFF7DABFF,
                    blurRadius = 30f,
                    cornerRadius = 22f,
                    opacity = 0.42f,
                    highlightStrength = 0.6f,
                    refraction = 0.34f,
                    dispersion = 0.2f,
                    ambientGlow = true,
                    ambientColor = 0xFF7C3AED,
                    glassTier = GlassTier.AUTO,
                ),
            ),
            ThemePreset(
                id = PRESET_POWER_SAVE,
                name = "省电纯色",
                config = ThemeConfig(
                    presetId = PRESET_POWER_SAVE,
                    darkTheme = false,
                    accentColor = 0xFF2563EB,
                    blurRadius = 0f,
                    cornerRadius = 14f,
                    opacity = 0.94f,
                    highlightStrength = 0.15f,
                    refraction = 0f,
                    dispersion = 0f,
                    ambientGlow = false,
                    glassTier = GlassTier.SCRIM,
                ),
            ),
        )

        fun preset(id: String): ThemeConfig =
            PRESETS.firstOrNull { it.id == id }?.config ?: PRESETS.first().config

        fun default(): ThemeConfig = PRESETS.first().config
    }
}

data class ThemePreset(val id: String, val name: String, val config: ThemeConfig)
