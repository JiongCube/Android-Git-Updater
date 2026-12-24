package com.github.updatemanager.ui.theme

import android.content.Context
import android.graphics.Color as AndroidColor
import android.text.TextUtils
import android.util.TypedValue
import android.view.ViewGroup
import android.widget.TextView
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.github.updatemanager.core.model.ThemeConfig
import io.noties.markwon.AbstractMarkwonPlugin
import io.noties.markwon.Markwon
import io.noties.markwon.core.MarkwonTheme
import io.noties.markwon.ext.strikethrough.StrikethroughPlugin
import io.noties.markwon.ext.tables.TablePlugin
import io.noties.markwon.ext.tasklist.TaskListPlugin

/**
 * Markwon Markdown 渲染（P1 接入）：
 * - 支持标题、列表、链接、引用、代码块/行内代码、删除线、表格、任务列表；
 * - 颜色随 ThemeConfig 的深浅色与强调色实时切换；
 * - maxLines 控制折叠预览（超出省略号），展开时传 Int.MAX_VALUE。
 */
@Composable
fun MarkdownText(
    markdown: String,
    modifier: Modifier = Modifier,
    config: ThemeConfig = AppThemeTokens.config,
    maxLines: Int = Int.MAX_VALUE,
) {
    val context = LocalContext.current
    val markwon = remember(config.darkTheme, config.accentColor) {
        buildMarkwon(context.applicationContext, config)
    }
    val textColor = (if (config.darkTheme) Color(0xFFE8ECF7) else Color(0xFF1A2233)).toArgb()
    AndroidView(
        modifier = modifier.fillMaxWidth(),
        factory = { ctx ->
            TextView(ctx).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                setBackgroundColor(AndroidColor.TRANSPARENT)
                includeFontPadding = false
            }
        },
        update = { view ->
            view.setTextColor(textColor)
            view.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            view.setLineSpacing(0f, 1.2f)
            val limit = if (maxLines == Int.MAX_VALUE) Integer.MAX_VALUE else maxLines
            view.maxLines = limit
            view.ellipsize = if (limit == Integer.MAX_VALUE) null else TextUtils.TruncateAt.END
            runCatching { markwon.setMarkdown(view, markdown) }.onFailure { view.text = markdown }
        },
    )
}

private fun buildMarkwon(context: Context, config: ThemeConfig): Markwon {
    val dark = config.darkTheme
    val accent = Color(config.accentColor).toArgb()
    val textColor = (if (dark) Color(0xFFE8ECF7) else Color(0xFF1A2233)).toArgb()
    val codeBg = (if (dark) Color(0xFF1C2438) else Color(0xFFEEF3FA)).toArgb()
    val outline = (if (dark) Color(0xFF3A4358) else Color(0xFFC9D2E3)).toArgb()
    val quote = Color(config.accentColor).copy(alpha = 0.55f).toArgb()
    val density = context.resources.displayMetrics.density
    return Markwon.builder(context)
        .usePlugin(object : AbstractMarkwonPlugin() {
            override fun configureTheme(builder: MarkwonTheme.Builder) {
                builder
                    .linkColor(accent)
                    .blockQuoteColor(quote)
                    .blockQuoteWidth((3f * density).toInt())
                    .codeTextColor(textColor)
                    .codeBackgroundColor(codeBg)
                    .codeBlockTextColor(textColor)
                    .codeBlockBackgroundColor(codeBg)
                    .codeBlockMargin((6f * density).toInt())
                    .thematicBreakColor(outline)
                    .headingBreakColor(outline)
                    .headingBreakHeight(0)
                    .listItemColor(accent)
            }
        })
        .usePlugin(StrikethroughPlugin.create())
        .usePlugin(TaskListPlugin.create(context))
        .usePlugin(TablePlugin.create(context))
        .build()
}
