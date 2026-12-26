package com.pickle.linkcollector

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.widget.Toast
import androidx.core.content.ContextCompat

/**
 * 폴드 등 상단바 빠른 설정 패널용 타일 "링크담기 버블".
 * 1탭으로 플로팅 버블 ON/OFF, 권한이 없으면 '다른 앱 위에 표시' 설정 화면을 연다.
 */
class FloatingBubbleTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        updateTile()
    }

    override fun onClick() {
        super.onClick()
        val enabled = FloatingBubbleService.isEnabled(this)
        val running = FloatingBubbleService.isRunning

        if (enabled || running) {
            FloatingBubbleService.setEnabled(this, false)
            try {
                stopService(Intent(this, FloatingBubbleService::class.java))
            } catch (_: Exception) {
            }
            Toast.makeText(this, "플로팅 버튼을 껐어요", Toast.LENGTH_SHORT).show()
        } else {
            if (!Settings.canDrawOverlays(this)) {
                Toast.makeText(this, "다른 앱 위에 표시 권한을 허용해 주세요", Toast.LENGTH_LONG).show()
                openOverlaySettings()
                updateTile()
                return
            }
            FloatingBubbleService.setEnabled(this, true)
            val intent = Intent(this, FloatingBubbleService::class.java)
                .setAction(FloatingBubbleService.ACTION_START)
            try {
                ContextCompat.startForegroundService(this, intent)
                Toast.makeText(this, "플로팅 버튼을 켰어요", Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
                FloatingBubbleService.setEnabled(this, false)
                Toast.makeText(this, "플로팅 버튼을 켜지 못했어요", Toast.LENGTH_SHORT).show()
            }
        }
        updateTile()
    }

    private fun openOverlaySettings() {
        val intent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:$packageName")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val pi = PendingIntent.getActivity(
                    this,
                    0,
                    intent,
                    PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
                )
                startActivityAndCollapse(pi)
            } else {
                @Suppress("DEPRECATION")
                startActivityAndCollapse(intent)
            }
        } catch (_: Exception) {
            try {
                startActivity(intent)
            } catch (_: Exception) {
            }
        }
    }

    private fun updateTile() {
        val tile: Tile = qsTile ?: return
        val active = FloatingBubbleService.isEnabled(this) && FloatingBubbleService.isRunning
        tile.state = if (active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = "링크담기 버블"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            tile.subtitle = if (active) "켜짐" else "꺼짐"
        }
        try {
            val iconRes = if (active) R.drawable.ic_tile_bubble_on else R.drawable.ic_tile_bubble
            tile.icon = Icon.createWithResource(this, iconRes)
        } catch (_: Exception) {
        }
        tile.updateTile()
    }
}
