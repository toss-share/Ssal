package com.pickle.linkcollector

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.widget.Toast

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
            LinkNotifications.showFullNotification(this, total)
        }

        finish()
    }
}
