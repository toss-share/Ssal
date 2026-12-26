package com.pickle.linkcollector

import android.app.Activity
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

class ShareReceiverActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val sharedText = if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            intent.getStringExtra(Intent.EXTRA_TEXT)
        } else {
            null
        }

        if (sharedText.isNullOrBlank()) {
            Toast.makeText(this, "링크가 비어 있어요", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        val res = LinkStore.addFromSharedText(this, sharedText)
        val total = res.totalCount
        val target = LinkStore.DEFAULT_TARGET

        val msg = when {
            res.addedCount == 0 && res.dupCount > 0 -> "이미 있어요! ($total/$target)"
            res.addedCount == 0 -> "인식된 링크가 없어요"
            res.dupCount > 0 -> "${res.addedCount}개 저장 · ${res.dupCount}개 중복 ($total/$target)"
            else -> "저장됨! ($total/$target)"
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

        if (res.addedCount > 0 && total >= target) {
            showFullNotification(total)
        }

        finish()
    }

    private fun showFullNotification(count: Int) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
        }

        val channelId = "pickle_link_collector_full"
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                channelId,
                "링크 20개 달성 알림",
                NotificationManager.IMPORTANCE_HIGH
            )
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }

        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pi = PendingIntent.getActivity(
            this,
            0,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, channelId)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("링크 ${count}개 다 모였어요!")
            .setContentText("탭해서 피클로 한 방에 보내기")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(pi)
            .build()

        NotificationManagerCompat.from(this).notify(1001, notification)
    }
}
