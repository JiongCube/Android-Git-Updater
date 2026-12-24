package com.github.updatemanager.offlineplugin

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** 插件自身的信息页：仅做说明展示，配置与开关都在主应用「设置 → 多途径翻译」中。 */
class PluginInfoActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val density = resources.displayMetrics.density
        val versionName = runCatching {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0).versionName
        }.getOrNull() ?: "1.0.0"

        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding((24 * density).toInt(), (56 * density).toInt(), (24 * density).toInt(), (24 * density).toInt())
            setBackgroundColor(0xFFF3F6FC.toInt())
        }
        fun addText(text: String, sizeSp: Float, color: Int, bold: Boolean = false, topDp: Int = 0): TextView =
            TextView(this).apply {
                this.text = text
                textSize = sizeSp
                setTextColor(color)
                setTypeface(null, if (bold) Typeface.BOLD else Typeface.NORMAL)
                setLineSpacing(0f, 1.2f)
                setPadding(0, (topDp * density).toInt(), 0, 0)
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                container.addView(this)
            }

        addText("离线翻译插件", 24f, 0xFF121826.toInt(), bold = true)
        addText("版本 $versionName · 独立安装包（可选组件）", 13f, 0xFF475069.toInt(), topDp = 4)
        addText(
            "作用\n为「GitHub 更新管理器」提供离线译文。不安装本插件时主应用照常运行；安装后可在主应用「设置 → 多途径翻译」里启用或停用。",
            15f, 0xFF121826.toInt(), topDp = 20,
        )
        addText(
            "引擎说明\n${GlossaryTranslator.supportedNote}",
            15f, 0xFF121826.toInt(), topDp = 16,
        )
        addText(
            "隐私与权限\n本插件不声明 INTERNET 权限，也不申请任何运行时权限；只在本机响应主应用的绑定请求，不采集、不上传任何数据。",
            15f, 0xFF121826.toInt(), topDp = 16,
        )
        addText(
            "技术协议\n主应用通过 Action：com.github.updatemanager.action.OFFLINE_TRANSLATE 发现并绑定本插件的 OfflineTranslateService，使用 Messenger + Bundle 传递 requestId / text / targetLanguage，并返回 ok / text / error。",
            14f, 0xFF475069.toInt(), topDp = 16,
        )
        addText(
            "提示\n这是离线术语/短语翻译（覆盖 Release 更新日志常见用语）；完整句子的专业翻译仍建议在主应用配置 Azure、Google Cloud Translation 或自定义端点。若需更高精度离线模型，后续可替换本插件引擎而无需改动主应用。",
            14f, 0xFF475069.toInt(), topDp = 16,
        )

        setContentView(ScrollView(this).apply { addView(container) })
    }
}
