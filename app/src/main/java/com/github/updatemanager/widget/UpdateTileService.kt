package com.github.updatemanager.widget

import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import com.github.updatemanager.MainActivity
import com.github.updatemanager.R

/** 快捷设置磁贴：显示待更新数量（有更新时高亮），点击打开应用。 */
class UpdateTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        renderTile()
    }

    override fun onClick() {
        super.onClick()
        val intent = Intent(this, MainActivity::class.java).addFlags(
            Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP,
        )
        @Suppress("DEPRECATION")
        runCatching { startActivityAndCollapse(intent) }
    }

    private fun renderTile() {
        val tile = qsTile ?: return
        val summary = WidgetState.readSummary(this)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_tile)
        tile.label = "GitHub 更新"
        tile.state = if (summary.pending > 0) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = when {
                summary.pending < 0 -> "点按打开"
                summary.pending == 0 -> "已是最新"
                else -> "待更新 ${summary.pending}"
            }
        }
        tile.updateTile()
    }
}
