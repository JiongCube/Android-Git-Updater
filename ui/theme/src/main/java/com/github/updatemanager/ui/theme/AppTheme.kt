package com.github.updatemanager.ui.theme

import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.updatemanager.core.model.GlassTier
import com.github.updatemanager.core.model.ThemeConfig
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.glass.ChromaticAberrationMode
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

enum class ResolvedGlassTier { FULL, REDUCED, SCRIM, NONE }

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
            GlassTier.NONE -> ResolvedGlassTier.NONE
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

/** 将多个半透明颜色按 src-over 规则合成一个 tint 颜色（GlassStyle.tint 只接受单个颜色）。 */
private fun composeTint(base: Color, overlay: Color): Color {
    val oa = overlay.alpha
    val ba = base.alpha
    val outA = oa + ba * (1f - oa)
    if (outA <= 0.0001f) return Color.Transparent
    val r = (overlay.red * oa + base.red * ba * (1f - oa)) / outA
    val g = (overlay.green * oa + base.green * ba * (1f - oa)) / outA
    val b = (overlay.blue * oa + base.blue * ba * (1f - oa)) / outA
    return Color(r, g, b, outA)
}

/**
 * Haze 2 Glass 材质样式（Android 13+ / AGSL RuntimeShader 实时折射）：
 * - refraction → 边缘折射强度、折射高度比例、折射位移距离与折叠强度（真实折射，而非仅模糊）；
 * - dispersion → 色散（红/蓝分离）强度，Simple 三采样模式；
 * - blurRadius → 采样模糊半径，depth 控制清晰/模糊混合比例；
 * - opacity / accentColor / highlightStrength → 合成后的单层 tint、镜面高光强度与环境光响应；
 * - shape → 与组件圆角一致，折射、高光、边缘阴影沿同一轮廓计算。
 */
@OptIn(ExperimentalHazeApi::class)
fun glassStyleFor(
    config: ThemeConfig,
    cornerRadius: Dp,
    tier: ResolvedGlassTier = ResolvedGlassTier.FULL,
): GlassStyle {
    val dark = config.darkTheme
    val surfaceBase = if (dark) Color(0xFF101A2E) else Color(0xFFF6FAFF)
    val tintAlpha = config.opacity.coerceIn(0.20f, 0.92f)
    val accentAlpha = (0.03f + 0.10f * config.refraction).coerceIn(0f, 0.14f)
    val sheenAlpha = (0.04f + 0.12f * config.highlightStrength).coerceIn(0f, 0.18f)
    var tintColor = surfaceBase.copy(alpha = tintAlpha)
    tintColor = composeTint(tintColor, Color(config.accentColor).copy(alpha = accentAlpha))
    tintColor = composeTint(tintColor, Color.White.copy(alpha = sheenAlpha))
    val refraction = (0.28f + 0.68f * config.refraction).coerceIn(0f, 1f)
    val dispersion = (config.dispersion * 0.95f).coerceIn(0f, 1f)
    val blur = config.blurRadius.coerceIn(8f, 42f)
    val displacement = (10f + 26f * config.refraction).dp
    val depth = (0.35f + 0.60f * ((blur - 8f) / 34f)).coerceIn(0f, 1f)
    return GlassStyle {
        shape(RoundedCornerShape(cornerRadius))
        backgroundColor(surfaceBase.copy(alpha = 0.16f))
        tint(tintColor)
        optics(
            refractionStrength = refraction,
            refractionHeightFraction = (0.26f + 0.16f * config.refraction).coerceIn(0f, 1f),
            refractionDisplacement = displacement,
            depth = depth,
            blurRadius = blur.dp,
            refractionFoldStrength = (0.10f + 0.35f * config.refraction).coerceIn(0f, 1f),
            refractionDetailIntensity = (0.35f + 0.55f * config.refraction).coerceIn(0f, 1f),
        )
        specularIntensity(config.highlightStrength.coerceIn(0f, 1f))
        ambientResponse((0.10f + 0.22f * config.blurRadius.coerceAtMost(40f) / 40f).coerceIn(0f, 1f))
        edgeSoftness(1.dp)
        chromaticAberrationStrength(dispersion)
        chromaticAberrationMode(ChromaticAberrationMode.Simple)
        alpha(1f)
    }
}

/**
 * Haze 2 Blur 样式（API 31–32 或未启用 Glass 时使用）：
 * - opacity → 表面 tint（可读性下限 30%），accentColor 注入强调色 tint，highlightStrength → 白色高光 tint；
 * - blurRadius：REDUCED 档封顶 18dp；SCRIM 档 0（禁用模糊）；
 * - dispersion → 噪声颗粒；fallbackColorEffect 用于模糊不可用时的半透明回退。
 */
fun blurStyleFor(
    config: ThemeConfig,
    tier: ResolvedGlassTier = GlassTierResolver.resolve(config),
): HazeBlurStyle {
    val dark = config.darkTheme
    val surfaceBase = if (dark) Color(0xFF101A2E) else Color(0xFFF6FAFF)
    val tintAlpha = config.opacity.coerceIn(0.30f, 0.95f)
    val accentAlpha = (0.04f + 0.12f * config.refraction).coerceIn(0f, 0.18f)
    val sheenAlpha = (0.06f + 0.14f * config.highlightStrength).coerceIn(0f, 0.22f)
    val blur = when (tier) {
        ResolvedGlassTier.FULL -> config.blurRadius
        ResolvedGlassTier.REDUCED -> config.blurRadius.coerceAtMost(18f)
        ResolvedGlassTier.SCRIM, ResolvedGlassTier.NONE -> 0f
    }.coerceAtLeast(0f)
    val noise = (0.04f + 0.24f * config.dispersion).coerceIn(0f, 0.30f)
    val effects = buildList {
        add(HazeColorEffect.tint(surfaceBase.copy(alpha = tintAlpha)))
        if (accentAlpha > 0f) add(HazeColorEffect.tint(Color(config.accentColor).copy(alpha = accentAlpha)))
        if (config.highlightStrength > 0f) add(HazeColorEffect.tint(Color.White.copy(alpha = sheenAlpha)))
    }
    return HazeBlurStyle {
        blurEnabled(blur > 0f)
        blurRadius(blur.dp)
        noiseFactor(noise)
        backgroundColor(Color.Transparent)
        colorEffects(effects)
        fallbackColorEffect(HazeColorEffect.tint(surfaceBase.copy(alpha = 0.90f)))
        alpha(1f)
    }
}

/**
 * 应用主题 + 液态玻璃宿主：创建 HazeState，挂载主题与彩色渐变背景（模糊源）。
 * Activity 用 AppHazeHost 包裹导航内容即可。
 */
@Composable
fun AppHazeHost(config: ThemeConfig, content: @Composable () -> Unit) {
    val hazeState = rememberHazeState()
    val tier = GlassTierResolver.resolve(config)
    CompositionLocalProvider(LocalHazeState provides if (tier == ResolvedGlassTier.NONE) null else hazeState) {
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
            background = Color(0xFF070B18),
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
            background = Color(0xFFEEF4FF),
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

/**
 * 液态玻璃背景：淡蓝紫青渐变 + 四枚高饱和氛围光斑（被 Haze 采样模糊），
 * 让玻璃卡片的模糊、透色与高光有足够丰富的底色层次。
 */
@Composable
fun GlassBackground(
    config: ThemeConfig,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.() -> Unit,
) {
    val hazeState = LocalHazeState.current
    val dark = config.darkTheme
    val base = if (dark) Color(0xFF070B18) else Color(0xFFEEF4FF)
    val mid = if (dark) Color(0xFF0D1730) else Color(0xFFF7EEFF)
    val end = if (dark) Color(0xFF150B28) else Color(0xFFE8F8FF)
    val gradient = Brush.linearGradient(listOf(base, mid, end, base))
    val ambient = Color(config.ambientColor)
    val accent = Color(config.accentColor)
    val pink = if (dark) Color(0xFFEC4899) else Color(0xFFFF7AD9)
    val cyan = if (dark) Color(0xFF22D3EE) else Color(0xFF38D9F5)
    val flat = GlassTierResolver.resolve(config) == ResolvedGlassTier.NONE
    val flatColor = if (dark) Color(0xFF0E1320) else Color(0xFFF3F5FA)
    Box(modifier = modifier.fillMaxSize()) {
        if (flat) {
            Box(modifier = Modifier.matchParentSize().background(flatColor))
        } else {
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
                    val ambientAlpha = if (dark) 0.52f else 0.42f
                    val accentAlpha = if (dark) 0.46f else 0.34f
                    val pinkAlpha = if (dark) 0.34f else 0.24f
                    val cyanAlpha = if (dark) 0.38f else 0.28f
                    Box(
                        Modifier
                            .align(Alignment.TopStart)
                            .offset(x = (-90).dp, y = (-70).dp)
                            .size(370.dp)
                            .blur(72.dp)
                            .background(ambient.copy(alpha = ambientAlpha), CircleShape),
                    )
                    Box(
                        Modifier
                            .align(Alignment.TopEnd)
                            .offset(x = 80.dp, y = 20.dp)
                            .size(300.dp)
                            .blur(70.dp)
                            .background(accent.copy(alpha = accentAlpha), CircleShape),
                    )
                    Box(
                        Modifier
                            .align(Alignment.BottomStart)
                            .offset(x = (-60).dp, y = 60.dp)
                            .size(330.dp)
                            .blur(80.dp)
                            .background(pink.copy(alpha = pinkAlpha), CircleShape),
                    )
                    Box(
                        Modifier
                            .align(Alignment.BottomEnd)
                            .offset(x = 70.dp, y = 40.dp)
                            .size(300.dp)
                            .blur(84.dp)
                            .background(cyan.copy(alpha = cyanAlpha), CircleShape),
                    )
                }
            }
        }
        }
        content()
    }
}
