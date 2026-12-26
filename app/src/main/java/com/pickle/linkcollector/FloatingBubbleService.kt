package com.pickle.linkcollector

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.service.quicksettings.TileService
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import kotlin.math.hypot
import kotlin.math.max

/**
 * 화면 위에 떠 있는 N/목표 원형 버블 (포그라운드 서비스).
 * - 드래그: 위치 이동. 드래그를 시작하면 하단 중앙에 ✕ 닫기 타겟이 뜨고, 그 안에서 떼면 버블 종료.
 *         바깥에서 떼면 기존처럼 좌/우 가장자리로 스냅.
 * - 탭: ClipboardGrabActivity 실행 → 클립보드의 링크를 LinkStore에 저장
 * - 길게 누르기(600ms): 방금 담은 마지막 1개 취소(Undo)
 */
class FloatingBubbleService : Service() {

    private var windowManager: WindowManager? = null
    private var bubble: TextView? = null
    private var layoutParams: WindowManager.LayoutParams? = null
    private var receiverRegistered = false
    private var foregroundStarted = false

    private var downRawX = 0f
    private var downRawY = 0f
    private var startX = 0
    private var startY = 0
    private var moved = false
    private var longPressFired = false
    private var lastTapAt = 0L

    // 닫기 타겟 오버레이
    private var closeView: TextView? = null
    private var closeParams: WindowManager.LayoutParams? = null
    private var closeCenterX = 0
    private var closeCenterY = 0
    private var hoveringClose = false

    private val handler = Handler(Looper.getMainLooper())

    private val longPressRunnable = Runnable {
        if (!moved && bubble != null) {
            longPressFired = true
            onBubbleLongPress()
        }
    }

    private val touchSlop: Int by lazy { ViewConfiguration.get(this).scaledTouchSlop }

    private val linksChangedReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refreshBubble()
        }
    }

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WindowManager::class.java)
        createChannel()
        try {
            ContextCompat.registerReceiver(
                this,
                linksChangedReceiver,
                IntentFilter(LinkStore.ACTION_LINKS_CHANGED),
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        } catch (_: Exception) {
            receiverRegistered = false
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }

        if (!startAsForeground(countNow())) {
            setEnabled(this, false)
            stopSelf()
            return START_NOT_STICKY
        }

        ensureBubble()
        isRunning = true
        requestTileUpdate(this)
        refreshBubble()
        return START_STICKY
    }

    override fun onDestroy() {
        super.onDestroy()
        isRunning = false
        requestTileUpdate(this)
        handler.removeCallbacks(longPressRunnable)
        hideCloseTarget()
        removeBubble()
        if (receiverRegistered) {
            try {
                unregisterReceiver(linksChangedReceiver)
            } catch (_: Exception) {
            }
            receiverRegistered = false
        }
        try {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } catch (_: Exception) {
        }
        foregroundStarted = false
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        clampCurrentPosition()
    }

    // ---------------------------------------------------------------- foreground notification

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "링크담기 플로팅 버튼",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "화면 위 N/목표 버블을 켜 둔 동안 표시되는 알림"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
        }
    }

    private fun startAsForeground(count: Int): Boolean {
        val notification = buildNotification(count)
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            } else {
                startForeground(NOTIF_ID, notification)
            }
            foregroundStarted = true
            true
        } catch (e: Exception) {
            // 매니페스트 기본 타입으로 한 번 더 시도
            try {
                startForeground(NOTIF_ID, notification)
                foregroundStarted = true
                true
            } catch (e2: Exception) {
                false
            }
        }
    }

    private fun buildNotification(count: Int): Notification {
        val target = LinkStore.getTarget(this)
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            10,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = Intent(this, FloatingBubbleService::class.java).setAction(ACTION_STOP)
        val stopPi = PendingIntent.getService(
            this,
            11,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_share)
            .setContentTitle("링크담기 플로팅 버튼 켜짐")
            .setContentText("$count/$target · 화면 위 버블을 탭해 링크를 담아요")
            .setContentIntent(openPi)
            .addAction(0, "끄기", stopPi)
            .setOngoing(true)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updateNotification(count: Int) {
        if (!foregroundStarted) return
        try {
            val nm = NotificationManagerCompat.from(this)
            if (nm.areNotificationsEnabled()) {
                nm.notify(NOTIF_ID, buildNotification(count))
            }
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- bubble window

    private fun overlayType(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY
        } else {
            @Suppress("DEPRECATION")
            WindowManager.LayoutParams.TYPE_PHONE
        }

    private fun ensureBubble() {
        if (bubble != null) {
            refreshBubble()
            return
        }
        val wm = windowManager ?: return
        val size = dp(56f)
        val (sw, sh) = screenSize()
        val lp = WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = max(0, sw - size - dp(8f))
            y = (sh * 0.62f).toInt().coerceIn(0, max(0, sh - size))
        }

        val view = TextView(this).apply {
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            includeFontPadding = false
            elevation = dp(6f).toFloat()
            contentDescription = "링크담기 플로팅 버튼"
            setOnTouchListener { v, event -> onBubbleTouch(v, event) }
        }

        try {
            wm.addView(view, lp)
        } catch (e: Exception) {
            bubble = null
            return
        }
        bubble = view
        layoutParams = lp
        refreshBubble()
    }

    private fun removeBubble() {
        val view = bubble ?: return
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
        }
        bubble = null
        layoutParams = null
    }

    private fun refreshBubble() {
        val count = countNow()
        val target = LinkStore.getTarget(this)
        bubble?.let { view ->
            view.text = "$count/$target"
            view.background = bubbleDrawable(count >= target)
        }
        updateNotification(count)
    }

    private fun bubbleDrawable(full: Boolean): GradientDrawable {
        val bg = if (full) {
            Color.parseColor("#D91FC77C") // 목표 달성: 반투명 초록 강조
        } else {
            Color.parseColor("#D97C4DFF") // 반투명 보라
        }
        return GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(bg)
            setStroke(dp(1.5f).coerceAtLeast(2), Color.parseColor("#99FFFFFF"))
        }
    }

    // ---------------------------------------------------------------- ✕ 닫기 타겟

    private fun showCloseTarget() {
        if (closeView != null) return
        val wm = windowManager ?: return
        val (sw, sh) = screenSize()
        val size = dp(CLOSE_SIZE_DP)
        closeCenterX = sw / 2
        closeCenterY = sh - dp(CLOSE_BOTTOM_MARGIN_DP) - size / 2

        val lp = WindowManager.LayoutParams(
            size,
            size,
            overlayType(),
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = closeCenterX - size / 2
            y = closeCenterY - size / 2
        }

        val view = TextView(this).apply {
            text = "✕"
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            setTypeface(Typeface.DEFAULT_BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            includeFontPadding = false
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#CCE53935"))
                setStroke(dp(2f).coerceAtLeast(2), Color.parseColor("#FFFF8A80"))
            }
        }

        try {
            wm.addView(view, lp)
        } catch (_: Exception) {
            return
        }
        closeView = view
        closeParams = lp
        hoveringClose = false
    }

    private fun resizeCloseTarget(large: Boolean) {
        val wm = windowManager ?: return
        val view = closeView ?: return
        val lp = closeParams ?: return
        val size = dp(if (large) CLOSE_SIZE_LARGE_DP else CLOSE_SIZE_DP)
        if (lp.width == size && lp.height == size) return
        lp.width = size
        lp.height = size
        lp.x = closeCenterX - size / 2
        lp.y = closeCenterY - size / 2
        try {
            wm.updateViewLayout(view, lp)
        } catch (_: Exception) {
        }
    }

    private fun hideCloseTarget() {
        val view = closeView ?: return
        try {
            windowManager?.removeView(view)
        } catch (_: Exception) {
        }
        closeView = null
        closeParams = null
        hoveringClose = false
    }

    private fun updateCloseHover() {
        if (closeView == null) return
        val lp = layoutParams ?: return
        val bubbleCx = lp.x + lp.width / 2f
        val bubbleCy = lp.y + lp.height / 2f
        val dist = hypot(
            (bubbleCx - closeCenterX).toDouble(),
            (bubbleCy - closeCenterY).toDouble()
        )
        val inside = dist <= dp(CLOSE_HIT_RADIUS_DP)
        if (inside != hoveringClose) {
            hoveringClose = inside
            resizeCloseTarget(inside)
            if (inside) vibrate(20)
        }
    }

    // ---------------------------------------------------------------- touch

    private fun onBubbleTouch(view: View, event: MotionEvent): Boolean {
        val wm = windowManager ?: return false
        val lp = layoutParams ?: return false
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downRawX = event.rawX
                downRawY = event.rawY
                startX = lp.x
                startY = lp.y
                moved = false
                longPressFired = false
                hoveringClose = false
                handler.removeCallbacks(longPressRunnable)
                handler.postDelayed(longPressRunnable, LONG_PRESS_MS)
                return true
            }

            MotionEvent.ACTION_MOVE -> {
                if (longPressFired) return true
                val dx = event.rawX - downRawX
                val dy = event.rawY - downRawY
                if (!moved && hypot(dx, dy) > touchSlop) {
                    moved = true
                    handler.removeCallbacks(longPressRunnable)
                    showCloseTarget()
                    vibrate(10)
                }
                if (moved) {
                    val (sw, sh) = screenSize()
                    lp.x = (startX + dx).toInt().coerceIn(0, max(0, sw - lp.width))
                    lp.y = (startY + dy).toInt().coerceIn(0, max(0, sh - lp.height))
                    try {
                        wm.updateViewLayout(view, lp)
                    } catch (_: Exception) {
                    }
                    updateCloseHover()
                }
                return true
            }

            MotionEvent.ACTION_UP -> {
                handler.removeCallbacks(longPressRunnable)
                if (longPressFired) {
                    longPressFired = false
                    return true
                }
                if (moved) {
                    val overClose = hoveringClose
                    hideCloseTarget()
                    if (overClose) {
                        stopFromBubble()
                    } else {
                        snapToEdge()
                    }
                } else {
                    onBubbleTap()
                }
                return true
            }

            MotionEvent.ACTION_CANCEL -> {
                handler.removeCallbacks(longPressRunnable)
                longPressFired = false
                hideCloseTarget()
                if (moved) snapToEdge()
                return true
            }
        }
        return false
    }

    private fun stopFromBubble() {
        setEnabled(this, false)
        Toast.makeText(this, "플로팅 버튼을 껐어요", Toast.LENGTH_SHORT).show()
        stopSelf()
    }

    private fun onBubbleLongPress() {
        vibrate(45)
        val res = LinkStore.undoLast(this)
        val target = LinkStore.getTarget(this)
        if (res == null) {
            Toast.makeText(this, "되돌릴 링크가 없어요", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(
                this,
                "방금 담은 1개 취소! (${res.totalCount}/$target)",
                Toast.LENGTH_SHORT
            ).show()
        }
        refreshBubble()
    }

    private fun snapToEdge() {
        val wm = windowManager ?: return
        val view = bubble ?: return
        val lp = layoutParams ?: return
        val (sw, sh) = screenSize()
        val margin = dp(6f)
        val mid = lp.x + lp.width / 2
        lp.x = if (mid < sw / 2) margin else max(0, sw - lp.width - margin)
        lp.y = lp.y.coerceIn(0, max(0, sh - lp.height))
        try {
            wm.updateViewLayout(view, lp)
        } catch (_: Exception) {
        }
    }

    private fun clampCurrentPosition() {
        val wm = windowManager ?: return
        val view = bubble ?: return
        val lp = layoutParams ?: return
        val (sw, sh) = screenSize()
        lp.x = lp.x.coerceIn(0, max(0, sw - lp.width))
        lp.y = lp.y.coerceIn(0, max(0, sh - lp.height))
        try {
            wm.updateViewLayout(view, lp)
        } catch (_: Exception) {
        }
    }

    private fun onBubbleTap() {
        val now = SystemClock.uptimeMillis()
        if (now - lastTapAt < 400) return
        lastTapAt = now

        val intent = Intent(this, ClipboardGrabActivity::class.java).apply {
            addFlags(
                Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_NO_ANIMATION or
                    Intent.FLAG_ACTIVITY_EXCLUDE_FROM_RECENTS
            )
        }
        try {
            startActivity(intent)
        } catch (e: Exception) {
            Toast.makeText(this, "클립보드를 열지 못했어요", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------------------------------------------------------------- helpers

    private fun countNow(): Int = LinkStore.getLinks(this).size

    private fun screenSize(): Pair<Int, Int> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager?.currentWindowMetrics?.bounds
            if (bounds != null) return bounds.width() to bounds.height()
        }
        @Suppress("DEPRECATION")
        val dm = resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    private fun dp(value: Float): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value,
        resources.displayMetrics
    ).toInt()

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

    companion object {
        const val ACTION_START = "com.pickle.linkcollector.action.START_FLOATING"
        const val ACTION_STOP = "com.pickle.linkcollector.action.STOP_FLOATING"

        private const val CHANNEL_ID = "pickle_link_collector_floating"
        private const val NOTIF_ID = 2001
        private const val PREF_NAME = "pickle_floating_prefs"
        private const val KEY_ENABLED = "enabled"

        private const val LONG_PRESS_MS = 600L
        private const val CLOSE_SIZE_DP = 56f
        private const val CLOSE_SIZE_LARGE_DP = 72f
        private const val CLOSE_HIT_RADIUS_DP = 68f
        private const val CLOSE_BOTTOM_MARGIN_DP = 110f

        @Volatile
        var isRunning: Boolean = false

        fun isEnabled(context: Context): Boolean =
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_ENABLED, false)

        fun setEnabled(context: Context, enabled: Boolean) {
            context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_ENABLED, enabled)
                .apply()
            requestTileUpdate(context)
        }

        fun requestTileUpdate(context: Context) {
            try {
                TileService.requestListeningState(
                    context,
                    ComponentName(context, FloatingBubbleTileService::class.java)
                )
            } catch (_: Exception) {
            }
        }
    }
}
