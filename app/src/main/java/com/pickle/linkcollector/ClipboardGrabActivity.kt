package com.pickle.linkcollector

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.view.View
import android.widget.Toast

/**
 * 플로팅 버블 탭 시 실행되는 투명·무애니메이션 초경량 액티비티.
 *
 * Android 10+ 에서는 FLAG_NOT_FOCUSABLE 오버레이(버블)가 클립보드를 읽을 수 없기 때문에,
 * 실제 포커스를 가진 이 액티비티가 onWindowFocusChanged(true) 시점에 클립보드를 읽고
 * 링크 저장 → 진동/토스트 → (설정 ON이면) 클립보드 비우기 → 즉시 finish() 한다.
 */
class ClipboardGrabActivity : Activity() {

    private var handled = false
    private var attempts = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)

        // 완전 투명한 빈 뷰 — 화면에 아무것도 그리지 않음
        val empty = View(this).apply { setBackgroundColor(Color.TRANSPARENT) }
        setContentView(empty)
        window.setBackgroundDrawableResource(android.R.color.transparent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && !handled) {
            window.decorView.postDelayed({ tryGrab() }, 80)
        }
    }

    override fun onResume() {
        super.onResume()
        if (!handled && hasWindowFocus()) {
            window.decorView.postDelayed({ tryGrab() }, 80)
        }
    }

    private fun tryGrab() {
        if (handled || isFinishing) return

        val text = readClipboardText()
        if (text == null) {
            // Android 10+ 는 포커스 직후 클립보드 판정이 반영되기까지 아주 짧게 걸릴 수 있어 몇 번 재시도
            if (attempts < 5) {
                attempts++
                window.decorView.postDelayed({ tryGrab() }, 100)
            } else {
                handled = true
                vibrate(20)
                Toast.makeText(this, "클립보드에 링크가 없어요", Toast.LENGTH_SHORT).show()
                finishNow()
            }
            return
        }

        handled = true
        handleText(text)
    }

    private fun readClipboardText(): String? {
        return try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
            val clip = cm?.primaryClip ?: return null
            if (clip.itemCount == 0) return null
            val text = clip.getItemAt(0).coerceToText(this)?.toString()
            text?.takeIf { it.isNotBlank() }
        } catch (e: Exception) {
            null
        }
    }

    private fun handleText(text: String) {
        val urls = LinkStore.extractUrls(text)
        if (urls.isEmpty()) {
            vibrate(20)
            Toast.makeText(this, "클립보드에 링크가 없어요", Toast.LENGTH_SHORT).show()
            finishNow()
            return
        }

        val res = LinkStore.addFromSharedText(this, urls.first())
        val total = res.totalCount
        val target = LinkStore.getTarget(this)
        val dupMsg = LinkStore.dupMessage(res)

        when {
            res.addedCount == 0 && dupMsg != null -> {
                vibrate(25)
                Toast.makeText(this, dupMsg, Toast.LENGTH_SHORT).show()
            }

            res.addedCount == 0 -> {
                vibrate(20)
                Toast.makeText(this, "클립보드에 링크가 없어요", Toast.LENGTH_SHORT).show()
            }

            total >= target -> {
                vibrate(60)
                val autoShared = BatchActions.onTargetReached(this, total)
                if (autoShared) {
                    Toast.makeText(this, "${target}개 달성! 피클 공유창을 열어요", Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(this, "${target}개 달성! 피클로 보내세요", Toast.LENGTH_LONG).show()
                }
            }

            else -> {
                vibrate(30)
                Toast.makeText(this, "담았어요! ($total/$target)", Toast.LENGTH_SHORT).show()
            }
        }

        // 담은 뒤(또는 중복 확인 완료 뒤) 클립보드 자동 비우기 (기본 ON)
        if (LinkStore.isClearClipboard(this)) {
            clearClipboard()
        }

        finishNow()
    }

    private fun clearClipboard() {
        try {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                cm.clearPrimaryClip()
            } else {
                @Suppress("DEPRECATION")
                cm.setPrimaryClip(ClipData.newPlainText("", ""))
            }
        } catch (_: Exception) {
        }
    }

    private fun finishNow() {
        finish()
        @Suppress("DEPRECATION")
        overridePendingTransition(0, 0)
    }

    private fun vibrate(durationMs: Long) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                val v = vm?.defaultVibrator ?: return
                v.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
            } else {
                @Suppress("DEPRECATION")
                val v = getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator ?: return
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    v.vibrate(durationMs)
                }
            }
        } catch (_: Exception) {
        }
    }
}
