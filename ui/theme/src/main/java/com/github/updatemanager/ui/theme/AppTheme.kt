package com.github.updatemanager.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.github.updatemanager.core.model.GlassTier
import com.github.updatemanager.core.model.ThemeConfig
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

enum class ResolvedGlassTier { FULL, REDUCED, SCRIM }

object GlassTierResolver {
    /**
     * 三档性能降级：
     * - FULL：API 33+ 且非低内存/省电，实时模糊 + 噪声材质（Haze）；
     * - REDUCED：API 31–32，平台模糊 + 轻高光；
     * - SCRIM：API ≤30 或低内存/省电，半透明纯色 + 高光边框。
     */
    fun resolve(
        config: ThemeConfig,
        sdkInt: Int = Build.VERSION.SDK_INT,
        lowRam: Boolean = false,
        powerSave: Boolean = false,
    ): ResolvedGlassTier {
        return when (config.glassTier) {
            GlassTier.FULL -> ResolvedGlassTier.FULL
            GlassTier.REDUCED -> ResolvedGlassTier.REDUCED
            GlassTier.SCRIM -> ResolvedGlassTier.SCRIM
            GlassTier.AUTO -> when {
                powerSave || lowRam || sdkInt < 31 -> ResolvedGlassTier.SCRIM
                sdkInt >= 33 -> ResolvedGlassTier.FULL
                else -> ResolvedGlassTier.REDUCED
            }
        }
    }
}

/** 全局 HazeState：由 [AppHazeHost] 提供，[GlassBackground] 作为模糊源，玻璃组件作为效果层。 */
val LocalHazeState = staticCompositionLocalOf<HazeState?> { null }

val LocalThemeConfig = staticCompositionLocalOf { ThemeConfig.default() }

object AppThemeTokens {
    val config: ThemeConfig
        @Composable get() = LocalThemeConfig.current
}

/**
 * 根据 ThemeConfig 生成 Haze 材质样式：
 * - opacity 控制玻璃底色强度（保证正文可读性下限）；
 * - blurRadius 控制实时模糊半径（REDUCED 档封顶 16dp）；
 * - highlightStrength / dispersion 映射到高光 tint 与噪声颗粒；
 * - fallbackTint 用于 API < 31 或关闭模糊时的半透明回退。
 */
fun glassHazeStyle(config: ThemeConfig, tier: ResolvedGlassTier = GlassTierResolver.resolve(config)): HazeStyle {
    val dark = config.darkTheme
    val surfaceBase = if (dark) Color(0xFF111827) else Color(0xFFF8FBFF)
    val tintAlpha = config.opacity.coerceIn(0.35f, 0.95f)
    val sheenAlpha = (0.05f + 0.12f * config.highlightStrength).coerceIn(0f, 0.2f)
    val blur = when (tier) {
        ResolvedGlassTier.FULL -> config.blurRadius
        ResolvedGlassTier.REDUCED -> config.blurRadius.coerceAtMost(16f)
        ResolvedGlassTier.SCRIM -> 0f
    }
    val noise = (0.03f + 0.2f * config.dispersion).coerceIn(0f, 0.26f)
    val tints = buildList {
        add(HazeTint(surfaceBase.copy(alpha = tintAlpha)))
        if (config.highlightStrength > 0f) {
            add(HazeTint(Color.White.copy(alpha = sheenAlpha)))
        }
    }
    return HazeStyle(
        backgroundColor = surfaceBase,
        tints = tints,
        blurRadius = blur.dp,
        noiseFactor = noise,
        fallbackTint = HazeTint(surfaceBase.copy(alpha = 0.9f)),
    )
}

/**
 * 应用主题 + 液态玻璃宿主：创建 HazeState，挂载主题与渐变背景（模糊源）。
 * Activity 只需用 AppHazeHost 包裹导航内容。
 */
@Composable
fun AppHazeHost(config: ThemeConfig, content: @Composable () -> Unit) {
    val hazeState = rememberHazeState(blurEnabled = GlassTierResolver.resolve(config) != ResolvedGlassTier.SCRIM)
    CompositionLocalProvider(LocalHazeState provides hazeState) {
        AppTheme(config) {
            GlassBackground(config) {
                content()
            }
        }
    }
}

@Composable
fun AppTheme(config: ThemeConfig, content: @Composable () -> Unit) {
    val dark = config.darkTheme
    val accent = Color(config.accentColor)
    val scheme = if (dark) {
        darkColorScheme(
            primary = accent,
            onPrimary = Color.White,
            secondary = Color(config.ambientColor),
            background = Color(0xFF0B1020),
            onBackground = Color(0xFFE8ECF7),
            surface = Color(0xFF141A2A),
            onSurface = Color(0xFFE8ECF7),
            surfaceVariant = Color(0xFF1D2436),
            onSurfaceVariant = Color(0xFFB6C0D6),
            outline = Color(0xFF3A4358),
            error = Color(0xFFFF6B6B),
        )
    } else {
        lightColorScheme(
            primary = accent,
            onPrimary = Color.White,
            secondary = Color(config.ambientColor),
            background = Color(0xFFF3F6FC),
            onBackground = Color(0xFF121826),
            surface = Color(0xFFFDFDFF),
            onSurface = Color(0xFF121826),
            surfaceVariant = Color(0xFFE8EDF7),
            onSurfaceVariant = Color(0xFF475069),
            outline = Color(0xFFC9D2E3),
            error = Color(0xFFD92D20),
        )
    }
    val density = LocalDensity.current
    val scaledDensity = Density(density.density, (density.fontScale * config.fontScale).coerceIn(0.8f, 1.4f))
    CompositionLocalProvider(
        LocalThemeConfig provides config,
        LocalDensity provides scaledDensity,
    ) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** 液态玻璃背景：渐变底色 + 氛围光斑（被 Haze 采样模糊，玻璃卡片叠加其上）。 */
@Composable
fun GlassBackground(
    config: ThemeConfig,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val hazeState = LocalHazeState.current
    val dark = config.darkTheme
    val base = if (dark) Color(0xFF0B1020) else Color(0xFFF3F6FC)
    val mid = if (dark) Color(0xFF131B31) else Color(0xFFE6EEFC)
    val gradient = Brush.linearGradient(listOf(base, mid, base))
    Box(modifier = modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .then(if (hazeState != null) Modifier.hazeSource(hazeState) else Modifier),
        ) {
            Box(
                modifier = Modifier
                    .matchParentSize()
                    .background(gradient),
            ) {
                if (config.ambientGlow) {
                    val ambient = Color(config.ambientColor)
                    val accent = Color(config.accentColor)
                    val ambientAlpha = if (dark) 0.36f else 0.26f
                    val accentAlpha = if (dark) 0.28f else 0.20f
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .offset(x = (-80).dp, y = (-60).dp)
                            .size(320.dp)
                            .blur(64.dp)
                            .background(ambient.copy(alpha = ambientAlpha), CircleShape),
                    )
                    Box(
                        Modifier
                            .align(Alignment.CenterEnd)
                            .offset(x = 80.dp, y = (-40).dp)
                            .size(240.dp)
                            .blur(70.dp)
                            .background(accent.copy(alpha = accentAlpha), CircleShape),
                    )
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 60.dp, y = 80.dp)
                            .size(300.dp)
                            .blur(76.dp)
                            .background(accent.copy(alpha = accentAlpha), CircleShape),
                    )
                }
            }
        }
        content()
    }
}
