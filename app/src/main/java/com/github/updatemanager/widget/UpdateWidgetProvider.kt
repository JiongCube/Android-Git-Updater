package com.github.updatemanager.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.service.quicksettings.TileService
import android.widget.RemoteViews
import com.github.updatemanager.MainActivity
import com.github.updatemanager.R
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** 桌面小组件：展示最近一次「检查更新」的待更新数量与已绑定应用数，点击打开应用并触发刷新。 */
class UpdateWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) {
        val views = WidgetState.buildViews(context)
        appWidgetIds.forEach { id -> appWidgetManager.updateAppWidget(id, views) }
    }
}

/** 小组件与快捷磁贴共享的状态读写、布局构建与刷新通知。 */
object WidgetState {

    private const val PREFS = "update_widget_state"
    private const val KEY_PENDING = "pending"
    private const val KEY_BOUND = "bound"
    private const val KEY_CHECKED_AT = "checked_at"

    data class Summary(val pending: Int, val bound: Int, val checkedAt: Long)

    fun readSummary(context: Context): Summary {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Summary(
            pending = prefs.getInt(KEY_PENDING, -1),
            bound = prefs.getInt(KEY_BOUND, 0),
            checkedAt = prefs.getLong(KEY_CHECKED_AT, 0L),
        )
    }

    /** 写入最新检查摘要并刷新所有小组件与快捷磁贴。 */
    fun update(context: Context, pending: Int, bound: Int) {
        val appContext = context.applicationContext
        appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putInt(KEY_PENDING, pending)
            .putInt(KEY_BOUND, bound)
            .putLong(KEY_CHECKED_AT, System.currentTimeMillis())
            .apply()
        refresh(appContext)
    }

    fun refresh(context: Context) {
        runCatching {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, UpdateWidgetProvider::class.java))
            if (ids.isNotEmpty()) {
                val views = buildViews(context)
                ids.forEach { id -> manager.updateAppWidget(id, views) }
            }
        }
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                TileService.requestListeningState(context, ComponentName(context, UpdateTileService::class.java))
            }
        }
    }

    fun buildViews(context: Context): RemoteViews {
        val summary = readSummary(context)
        val views = RemoteViews(context.packageName, R.layout.widget_update_summary)
        views.setTextViewText(R.id.widget_title, "GitHub 更新管理")
        views.setTextViewText(
            R.id.widget_count,
            when {
                summary.pending < 0 -> "点按检查更新"
                summary.pending == 0 -> "已是最新"
                else -> "待更新 ${summary.pending} 个"
            },
        )
        val time = if (summary.checkedAt > 0L) {
            SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(Date(summary.checkedAt))
        } else {
            null
        }
        views.setTextViewText(
            R.id.widget_subtitle,
            if (time == null) "尚未检查 · 点按打开应用" else "已绑定 ${summary.bound} 个 · $time 检查",
        )
        val intent = Intent(context, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
        )
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        views.setOnClickPendingIntent(R.id.widget_root, pendingIntent)
        return views
    }
}
