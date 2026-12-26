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
        val target = LinkStore.getTarget(this)
        val dupMsg = LinkStore.dupMessage(res)

        val msg = when {
            res.addedCount == 0 && dupMsg != null -> "$dupMsg ($total/$target)"
            res.addedCount == 0 -> "인식된 링크가 없어요"
            dupMsg != null -> "${res.addedCount}개 저장 · $dupMsg ($total/$target)"
            else -> "저장됨! ($total/$target)"
        }
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()

        if (res.addedCount > 0 && total >= target) {
            BatchActions.onTargetReached(this, total)
        }

        finish()
    }
}
