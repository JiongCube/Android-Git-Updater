package com.github.updatemanager.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.github.updatemanager.core.model.ThemeConfig
import dev.chrisbanes.haze.hazeEffect

/**
 * 液态玻璃卡片：Haze 实时模糊背景 + 主题化 tint / 噪声 + 顶部高光渐变 + 高光描边。
 * - FULL / REDUCED 档且存在 HazeState 时走 Haze 模糊；
 * - SCRIM 档 / 低版本 / 关闭模糊时回退为半透明纯色底板（仍保留高光与描边）。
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
    val activeHaze = hazeState?.takeIf { tier != ResolvedGlassTier.SCRIM && config.blurRadius > 0f }
    val shape = RoundedCornerShape(cornerRadius)
    val highlight = Color.White.copy(alpha = (0.6f * config.highlightStrength).coerceIn(0.05f, 0.85f))
    val borderBrush = Brush.linearGradient(listOf(highlight, highlight.copy(alpha = 0.06f)))
    val sheen = if (config.darkTheme) {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.14f * config.highlightStrength),
                Color.Transparent,
                Color.White.copy(alpha = 0.02f),
            ),
        )
    } else {
        Brush.verticalGradient(
            listOf(
                Color.White.copy(alpha = 0.5f * config.highlightStrength),
                Color.Transparent,
                Color.White.copy(alpha = 0.08f),
            ),
        )
    }

    var base = modifier
        .shadow(
            elevation = if (tier == ResolvedGlassTier.SCRIM) 2.dp else 10.dp,
            shape = shape,
            clip = false,
        )
        .clip(shape)
    base = if (activeHaze != null) {
        base.hazeEffect(state = activeHaze, style = glassHazeStyle(config, tier))
    } else {
        val alpha = config.opacity.coerceIn(0.35f, 0.98f)
        val surface = if (config.darkTheme) Color(0xFF161D30).copy(alpha = alpha) else Color.White.copy(alpha = alpha)
        base.background(surface, shape)
    }
    base = base
        .background(sheen, shape)
        .border(BorderStroke(1.dp, borderBrush), shape)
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
    Button(
        onClick = onClick,
        modifier = modifier,
        enabled = enabled,
        shape = RoundedCornerShape(14.dp),
        colors = colors,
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

/** 顶部玻璃栏：底部圆角 + Haze 模糊 + 高光描边，形成悬浮玻璃条。 */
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
    val activeHaze = hazeState?.takeIf { tier != ResolvedGlassTier.SCRIM && config.blurRadius > 0f }
    val shape = RoundedCornerShape(bottomStart = config.cornerRadius.dp, bottomEnd = config.cornerRadius.dp)
    val highlight = Color.White.copy(alpha = (0.55f * config.highlightStrength).coerceIn(0.05f, 0.8f))
    val borderBrush = Brush.verticalGradient(listOf(highlight, highlight.copy(alpha = 0.05f)))
    var base = modifier
        .fillMaxWidth()
        .clip(shape)
    base = if (activeHaze != null) {
        base.hazeEffect(state = activeHaze, style = glassHazeStyle(config, tier))
    } else {
        val alpha = config.opacity.coerceIn(0.35f, 0.98f)
        val surface = if (config.darkTheme) Color(0xFF161D30).copy(alpha = alpha) else Color.White.copy(alpha = alpha)
        base.background(surface, shape)
    }
    base = base.border(1.dp, borderBrush, shape)

    Row(
        modifier = base.padding(horizontal = 8.dp, vertical = 6.dp),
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
