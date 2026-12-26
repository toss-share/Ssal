package com.pickle.linkcollector

import android.app.Activity
import android.content.Context
import android.content.Intent

/** 목표 달성 자동 공유·공유 시트 실행 공용 헬퍼 (ClipboardGrabActivity · ShareReceiverActivity · MainActivity 공용) */
object BatchActions {

    /**
     * 대기열이 목표 개수에 도달했을 때 호출.
     * - 자동 공유 ON: 직전 대기열을 lastSentBatch로 백업 + 대기열 비움 + ACTION_SEND 공유 시트 실행 → true
     * - 자동 공유 OFF: 기존처럼 달성 알림만 표시 → false
     */
    fun onTargetReached(activity: Activity, count: Int): Boolean {
        if (LinkStore.isAutoShare(activity)) {
            val urls = LinkStore.takeBatchForSend(activity)
            if (urls.isNotEmpty()) {
                launchShare(activity, urls, "피클로 보내기")
                return true
            }
        }
        LinkNotifications.showFullNotification(activity, count)
        return false
    }

    /** URL 리스트를 줄바꿈으로 이어 ACTION_SEND(text/plain) 공유 시트를 띄운다 */
    fun launchShare(context: Context, urls: List<String>, title: String) {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, urls.joinToString("\n"))
        }
        val chooser = Intent.createChooser(send, title)
        if (context !is Activity) {
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        try {
            context.startActivity(chooser)
        } catch (_: Exception) {
        }
    }
}
