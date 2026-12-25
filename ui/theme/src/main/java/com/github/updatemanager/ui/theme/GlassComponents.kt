package com.github.updatemanager.ui.theme

import android.os.Build
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.updatemanager.core.model.ThemeConfig
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.hazeBlur
import dev.chrisbanes.haze.glass.hazeGlass

/**
 * 液态玻璃卡片（增强版）：
 * Haze 实时模糊背景 + 表面/强调色/白色高光三层 tint + 噪声颗粒；
 * 叠加纵向 sheen、左上角径向镜面高光、白→强调色→白渐变描边，通透且带折射光泽。
 * SCRIM / 无 Haze 时回退半透明底板（仍保留高光与描边）。
 */
@Composable
fun GlassCard(
    modifier: Modifier = Modifier,
    config: ThemeConfig = AppThemeTokens.config,
    onClick: (() -> Unit)? = null,
    cornerRadius: Dp = config.cornerRadius.dp,
    contentPadding: PaddingValues = PaddingValues(16.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val hazeState = LocalHazeState.current
    val tier = GlassTierResolver.resolve(config)
    val activeHaze = hazeState?.takeIf {
        tier != ResolvedGlassTier.SCRIM && tier != ResolvedGlassTier.NONE && config.blurRadius > 0f
    }
    val shape = RoundedCornerShape(cornerRadius)
    val accent = Color(config.accentColor)
    val white = Color.White
    val flat = tier == ResolvedGlassTier.NONE
    val borderBrush = if (flat) {
        Brush.linearGradient(
            listOf(
                MaterialTheme.colorScheme.outline.copy(alpha = 0.38f),
                MaterialTheme.colorScheme.outline.copy(alpha = 0.16f),
            ),
        )
    } else {
        Brush.linearGradient(
            listOf(
                white.copy(alpha = (0.9f * config.highlightStrength).coerceIn(0.12f, 0.95f)),
                accent.copy(alpha = (0.16f + 0.22f * config.refraction).coerceIn(0.05f, 0.4f)),
                white.copy(alpha = 0.12f),
            ),
        )
    }
    val sheen = if (config.darkTheme) {
        Brush.verticalGradient(
            listOf(
                white.copy(alpha = 0.16f * config.highlightStrength),
                Color.Transparent,
                accent.copy(alpha = 0.07f * config.highlightStrength),
            ),
        )
    } else {
        Brush.verticalGradient(
            listOf(
                white.copy(alpha = 0.58f * config.highlightStrength),
                Color.Transparent,
                accent.copy(alpha = 0.06f * config.highlightStrength),
            ),
        )
    }
    val specular = Brush.radialGradient(
        colors = listOf(
            white.copy(alpha = 0.30f * config.highlightStrength),
            Color.Transparent,
        ),
        center = Offset(110f, 24f),
        radius = 420f,
    )
    val elevation = when (tier) {
        ResolvedGlassTier.FULL -> 12.dp
        ResolvedGlassTier.REDUCED -> 8.dp
        ResolvedGlassTier.SCRIM -> 2.dp
        ResolvedGlassTier.NONE -> 1.dp
    }
    var base = modifier
        .shadow(elevation = elevation, shape = shape, clip = false)
        .clip(shape)
    base = when {
        flat -> base.background(if (config.darkTheme) Color(0xFF1A2130) else Color(0xFFFFFFFF), shape)
        activeHaze != null && tier == ResolvedGlassTier.FULL && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            base.glassMaterial(activeHaze, config, cornerRadius, tier)
        activeHaze != null -> base.hazeBlur(input = HazeInput.Sources(activeHaze), style = blurStyleFor(config, tier))
        else -> {
            val alpha = config.opacity.coerceIn(0.34f, 0.98f)
            val surface = if (config.darkTheme) Color(0xFF141D31).copy(alpha = alpha) else Color.White.copy(alpha = alpha)
            base.background(surface, shape)
        }
    }
    if (!flat) {
        base = base
            .background(sheen, shape)
            .background(specular, shape)
    }
    base = base.border(BorderStroke(if (flat) 0.8.dp else 1.2.dp, borderBrush), shape)
    if (onClick != null) base = base.clickable { onClick() }
    Column(modifier = base.padding(contentPadding), content = content)
}

@Composable
fun GlassPill(text: String, color: Color, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(50)
    Box(
        modifier = modifier
            .clip(shape)
            .background(color.copy(alpha = 0.16f))
            .border(1.dp, color.copy(alpha = 0.4f), shape)
            .padding(horizontal = 8.dp, vertical = 3.dp),
    ) {
        Text(
            text = text,
            color = color,
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun GlassButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    primary: Boolean = true,
) {
    val colors = if (primary) {
        ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = Color.White,
        )
    } else {
        ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.75f),
            contentColor = MaterialTheme.colorScheme.onSurface,
        )
    }
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.955f else 1f,
        animationSpec = spring(dampingRatio = 0.66f, stiffness = Spring.StiffnessMediumLow),
        label = "glass-button-press",
    )
    Button(
        onClick = onClick,
        modifier = modifier.graphicsLayer {
            scaleX = scale
            scaleY = scale
        },
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        colors = colors,
        interactionSource = interactionSource,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Text(text, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
fun GlassTextButton(text: String, onClick: () -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    TextButton(onClick = onClick, modifier = modifier, enabled = enabled, shape = RoundedCornerShape(12.dp)) {
        Text(text)
    }
}

/**
 * 顶部悬浮胶囊玻璃栏：与屏幕左右留白、四角大圆角，Haze 实时模糊带三层 tint + 镜面高光 + 渐变描边；
 * 不再贴满屏幕顶部被状态栏裁切。调用方只需保证根布局已消费安全区 insets。
 */
@Composable
fun GlassTopBar(
    title: String,
    subtitle: String? = null,
    onBack: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    actions: @Composable RowScope.() -> Unit = {},
) {
    val config = AppThemeTokens.config
    val hazeState = LocalHazeState.current
    val tier = GlassTierResolver.resolve(config)
    val activeHaze = hazeState?.takeIf {
        tier != ResolvedGlassTier.SCRIM && tier != ResolvedGlassTier.NONE && config.blurRadius > 0f
    }
    val flat = tier == ResolvedGlassTier.NONE
    val shape = RoundedCornerShape(30.dp)
    val accent = Color(config.accentColor)
    val white = Color.White
    val borderBrush = if (flat) {
        Brush.linearGradient(
            listOf(
                MaterialTheme.colorScheme.outline.copy(alpha = 0.38f),
                MaterialTheme.colorScheme.outline.copy(alpha = 0.16f),
            ),
        )
    } else {
        Brush.linearGradient(
            listOf(
                white.copy(alpha = (0.85f * config.highlightStrength).coerceIn(0.12f, 0.9f)),
                accent.copy(alpha = 0.22f),
                white.copy(alpha = 0.12f),
            ),
        )
    }
    val sheen = Brush.verticalGradient(
        listOf(
            white.copy(alpha = (if (config.darkTheme) 0.16f else 0.55f) * config.highlightStrength),
            Color.Transparent,
        ),
    )
    val specular = Brush.radialGradient(
        colors = listOf(white.copy(alpha = 0.26f * config.highlightStrength), Color.Transparent),
        center = Offset(120f, 16f),
        radius = 340f,
    )
    var capsule = Modifier.fillMaxWidth().clip(shape)
    if (flat) capsule = capsule.shadow(1.dp, shape, clip = false)
    capsule = when {
        flat -> capsule.background(if (config.darkTheme) Color(0xFF1A2130) else Color(0xFFFFFFFF), shape)
        activeHaze != null && tier == ResolvedGlassTier.FULL && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
            capsule.glassMaterial(activeHaze, config, 30.dp, tier)
        activeHaze != null -> capsule.hazeBlur(input = HazeInput.Sources(activeHaze), style = blurStyleFor(config, tier))
        else -> {
            val alpha = config.opacity.coerceIn(0.34f, 0.98f)
            val surface = if (config.darkTheme) Color(0xFF141D31).copy(alpha = alpha) else Color.White.copy(alpha = alpha)
            capsule.background(surface, shape)
        }
    }
    if (!flat) {
        capsule = capsule
            .background(sheen, shape)
            .background(specular, shape)
    }
    capsule = capsule.border(BorderStroke(if (flat) 0.8.dp else 1.2.dp, borderBrush), shape)

    Box(
        modifier = modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 6.dp),
    ) {
        Row(
            modifier = capsule.padding(start = 4.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (onBack != null) {
                IconButton(onClick = onBack) {
                    Icon(
                        imageVector = Icons.Filled.ArrowBack,
                        contentDescription = "返回",
                        tint = MaterialTheme.colorScheme.onBackground,
                    )
                }
            } else {
                Box(Modifier.padding(start = 8.dp))
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                content = actions,
            )
        }
    }
}

@Composable
fun GlassTextField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    singleLine: Boolean = true,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = modifier,
        placeholder = { Text(placeholder) },
        singleLine = singleLine,
        shape = RoundedCornerShape(14.dp),
    )
}

@Composable
fun GlassDialog(
    title: String,
    text: String,
    confirmText: String = "确定",
    dismissText: String? = "取消",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
    confirmEnabled: Boolean = true,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = {
            TextButton(onClick = onConfirm, enabled = confirmEnabled) { Text(confirmText) }
        },
        dismissButton = {
            if (dismissText != null) {
                TextButton(onClick = onDismiss) { Text(dismissText) }
            }
        },
    )
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(start = 4.dp, top = 8.dp, bottom = 4.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        fontWeight = FontWeight.Medium,
    )
}

/** Haze 2 Glass 材质（AGSL 实时折射 + 色散 + 模糊），仅在 Android 13+ 使用。 */
@OptIn(ExperimentalHazeApi::class)
private fun Modifier.glassMaterial(
    state: HazeState,
    config: ThemeConfig,
    cornerRadius: Dp,
    tier: ResolvedGlassTier,
): Modifier = this.hazeGlass(
    input = HazeInput.Sources(state),
    style = glassStyleFor(config, cornerRadius, tier),
)

/** 列表顶部边缘渐隐：滚动内容在靠近顶栏处平滑淡出，避免卡片被“切一半”的生硬观感。 */
fun Modifier.edgeFadeTop(fadeHeight: Dp = 20.dp): Modifier = this
    .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
    .drawWithContent {
        drawContent()
        val h = fadeHeight.toPx().coerceAtMost(size.height)
        if (h > 0f) {
            drawRect(
                brush = Brush.verticalGradient(
                    colors = listOf(Color.Black, Color.Transparent),
                    startY = 0f,
                    endY = h,
                ),
                topLeft = Offset.Zero,
                size = Size(size.width, h),
                blendMode = BlendMode.DstOut,
            )
        }
    }
