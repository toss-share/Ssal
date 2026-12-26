package com.pickle.linkcollector

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

class MainActivity : Activity() {

    private lateinit var countText: TextView
    private lateinit var listContainer: LinearLayout
    private lateinit var queueHeader: TextView
    private lateinit var floatingSwitch: Switch
    private lateinit var autoShareSwitch: Switch
    private lateinit var clearClipSwitch: Switch
    private lateinit var restoreBtn: Button
    private val targetButtons = LinkedHashMap<Int, Button>()
    private var pendingOverlayRequest = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LinkStore.migrateIfNeeded(this)
        requestNotifPermissionIfNeeded()
        setContentView(buildUi())
        refreshAll()
    }

    override fun onResume() {
        super.onResume()
        refreshAll()
        syncFloatingState()
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

    private fun roundedBg(color: Int, radiusDp: Int = 14): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun textColor(hex: String): Int = Color.parseColor(hex)

    // ------------------------------------------------------------------ UI

    private fun buildUi(): ScrollView {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(24), dp(18), dp(32))
        }

        val title = TextView(this).apply {
            text = "링크담기"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setTypeface(Typeface.DEFAULT_BOLD)
        }
        content.addView(title)

        val subtitle = TextView(this).apply {
            text = "v1.2.0 · 화면 위 버블로 링크를 모아 피클로 한 방에"
            setTextColor(textColor("#8E8BA3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, dp(8))
        }
        content.addView(subtitle)

        countText = TextView(this).apply {
            text = "0 / ${LinkStore.DEFAULT_TARGET}"
            setTextColor(textColor("#B79CFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 38f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, dp(2), 0, dp(8))
        }
        content.addView(countText)

        // 목표 개수 선택: 10 / 20 / 30
        val targetRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val targetLabel = TextView(this).apply {
            text = "목표"
            setTextColor(textColor("#9A98AD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, dp(8), 0)
        }
        targetRow.addView(targetLabel)
        for (n in LinkStore.TARGET_OPTIONS) {
            val btn = Button(this).apply {
                text = "${n}개"
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                minHeight = dp(40)
                minimumHeight = dp(40)
                setPadding(dp(6), 0, dp(6), 0)
                setOnClickListener {
                    LinkStore.setTarget(this@MainActivity, n)
                    refreshAll()
                }
            }
            targetButtons[n] = btn
            targetRow.addView(
                btn,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    leftMargin = dp(5)
                }
            )
        }
        content.addView(
            targetRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        )

        // 큰 전송 버튼
        val sendBtn = Button(this).apply {
            text = "피클로 한 방에 보내기"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            isAllCaps = false
            background = roundedBg(textColor("#7C4DFF"))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { sendBatch() }
        }
        content.addView(
            sendBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )

        // 방금 보낸 묶음 복구
        restoreBtn = Button(this).apply {
            text = "방금 보낸 묶음 복구 (0개)"
            setTextColor(textColor("#ECEAF5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            isAllCaps = false
            background = roundedBg(textColor("#2A273A"))
            visibility = View.GONE
            setOnClickListener { restoreLastBatch() }
        }
        content.addView(
            restoreBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )

        // 히스토리 / 전체 복사
        val navRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val historyBtn = Button(this).apply {
            text = "히스토리"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            isAllCaps = false
            background = roundedBg(textColor("#2A273A"))
            setOnClickListener {
                startActivity(Intent(this@MainActivity, HistoryActivity::class.java))
            }
        }
        navRow.addView(
            historyBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(5)
            }
        )
        val copyBtn = Button(this).apply {
            text = "전체 복사"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            isAllCaps = false
            background = roundedBg(textColor("#2A273A"))
            setOnClickListener { copyAllLinks() }
        }
        navRow.addView(
            copyBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(5)
            }
        )
        content.addView(
            navRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        )

        // 설정 카드 (스위치 3개)
        val settingsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg(textColor("#1D1B29"), 14)
            setPadding(dp(14), dp(10), dp(10), dp(10))
        }
        val settingsTitle = TextView(this).apply {
            text = "설정"
            setTextColor(textColor("#8E8BA3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, dp(4))
        }
        settingsCard.addView(settingsTitle)

        floatingSwitch = Switch(this).apply {
            showText = false
            setOnCheckedChangeListener { _, isChecked -> onFloatingToggled(isChecked) }
        }
        settingsCard.addView(settingRow("🫧 플로팅 버튼", floatingSwitch))

        autoShareSwitch = Switch(this).apply {
            showText = false
            setOnCheckedChangeListener { _, isChecked ->
                LinkStore.setAutoShare(this@MainActivity, isChecked)
            }
        }
        settingsCard.addView(settingRow("🚀 목표 달성 시 자동 공유창 열기", autoShareSwitch))

        clearClipSwitch = Switch(this).apply {
            showText = false
            setOnCheckedChangeListener { _, isChecked ->
                LinkStore.setClearClipboard(this@MainActivity, isChecked)
            }
        }
        settingsCard.addView(settingRow("🧹 담은 뒤 클립보드 비우기", clearClipSwitch))

        content.addView(
            settingsCard,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        )

        val hint = TextView(this).apply {
            text = "인스타·유튜브 등 모든 http/https 링크를 담을 수 있어요.\n버블 탭 = 클립보드 링크 담기 · 길게 누르기 = 방금 담은 1개 취소 · 드래그 후 하단 ✕ = 버블 끄기"
            setTextColor(textColor("#7C7992"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11.5f)
            setPadding(0, 0, 0, dp(14))
        }
        content.addView(hint)

        // 대기열 헤더 + 전체 비우기
        val queueRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        queueHeader = TextView(this).apply {
            text = "대기 중인 링크 (0)"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            setTypeface(Typeface.DEFAULT_BOLD)
        }
        queueRow.addView(
            queueHeader,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        val clearBtn = Button(this).apply {
            text = "전체 비우기"
            setTextColor(textColor("#FF7A8A"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            isAllCaps = false
            background = roundedBg(textColor("#2A222A"), 10)
            setPadding(dp(10), dp(4), dp(10), dp(4))
            minHeight = dp(36)
            minimumHeight = dp(36)
            setOnClickListener { confirmClear() }
        }
        queueRow.addView(
            clearBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        content.addView(
            queueRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        content.addView(
            listContainer,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )

        return ScrollView(this).apply {
            setBackgroundColor(textColor("#111018"))
            isFillViewport = true
            addView(content)
        }
    }

    private fun settingRow(labelText: String, sw: Switch): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(6))
        }
        val label = TextView(this).apply {
            text = labelText
            setTextColor(textColor("#ECEAF5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        row.addView(
            label,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        row.addView(
            sw,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        )
        return row
    }

    // ------------------------------------------------------------------ 상태 갱신

    private fun refreshAll() {
        if (!::countText.isInitialized) return
        val links = LinkStore.getLinks(this)
        val target = LinkStore.getTarget(this)
        countText.text = "${links.size} / $target"
        updateTargetButtons(target)

        val batchCount = LinkStore.getLastSentBatch(this).size
        if (batchCount > 0) {
            restoreBtn.visibility = View.VISIBLE
            restoreBtn.isEnabled = true
            restoreBtn.text = "방금 보낸 묶음 복구 (${batchCount}개)"
        } else {
            restoreBtn.visibility = View.GONE
            restoreBtn.isEnabled = false
            restoreBtn.text = "방금 보낸 묶음 복구 (0개)"
        }

        refreshSwitches()
        renderList(links)
    }

    private fun updateTargetButtons(target: Int) {
        for ((n, btn) in targetButtons) {
            val selected = n == target
            btn.background = roundedBg(textColor(if (selected) "#7C4DFF" else "#2A273A"), 12)
            btn.setTextColor(if (selected) Color.WHITE else textColor("#B9B6CC"))
        }
    }

    private fun refreshSwitches() {
        autoShareSwitch.setOnCheckedChangeListener(null)
        autoShareSwitch.isChecked = LinkStore.isAutoShare(this)
        autoShareSwitch.setOnCheckedChangeListener { _, isChecked ->
            LinkStore.setAutoShare(this@MainActivity, isChecked)
        }
        clearClipSwitch.setOnCheckedChangeListener(null)
        clearClipSwitch.isChecked = LinkStore.isClearClipboard(this)
        clearClipSwitch.setOnCheckedChangeListener { _, isChecked ->
            LinkStore.setClearClipboard(this@MainActivity, isChecked)
        }
        updateFloatingSwitch()
    }

    private fun renderList(links: List<String>) {
        queueHeader.text = "대기 중인 링크 (${links.size})"
        listContainer.removeAllViews()

        if (links.isEmpty()) {
            val empty = TextView(this).apply {
                text = "아직 담긴 링크가 없어요.\n인스타에서 공유 → '링크담기'를 눌러 보세요!"
                setTextColor(textColor("#6E6C80"))
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(40), 0, dp(40))
            }
            listContainer.addView(empty)
            return
        }

        links.forEachIndexed { idx, url ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(textColor("#1D1B29"), 10)
                setPadding(dp(12), dp(10), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val label = TextView(this).apply {
                text = "${idx + 1}. $url"
                setTextColor(textColor("#ECEAF5"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            }
            item.addView(
                label,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )

            val del = Button(this).apply {
                text = "×"
                setTextColor(textColor("#A3A0B8"))
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener {
                    LinkStore.removeFromQueueAt(this@MainActivity, idx)
                    refreshAll()
                }
            }
            item.addView(del, LinearLayout.LayoutParams(dp(40), dp(36)))

            listContainer.addView(item)
        }
    }

    // ------------------------------------------------------------------ 동작

    private fun sendBatch() {
        val urls = LinkStore.takeBatchForSend(this)
        if (urls.isEmpty()) {
            Toast.makeText(this, "담긴 링크가 없어요", Toast.LENGTH_SHORT).show()
            return
        }
        BatchActions.launchShare(this, urls, "피클로 보내기")
        refreshAll()
        Toast.makeText(
            this,
            "${urls.size}개를 피클로 보내요! (방금 보낸 묶음 복구 가능)",
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun restoreLastBatch() {
        val restored = LinkStore.restoreLastSentBatch(this)
        refreshAll()
        if (restored > 0) {
            Toast.makeText(this, "${restored}개를 대기열에 복구했어요!", Toast.LENGTH_SHORT).show()
        } else {
            Toast.makeText(this, "복구할 링크가 없어요 (이미 대기열에 있어요)", Toast.LENGTH_SHORT).show()
        }
    }

    private fun copyAllLinks() {
        val links = LinkStore.getLinks(this)
        if (links.isEmpty()) {
            Toast.makeText(this, "담긴 링크가 없어요", Toast.LENGTH_SHORT).show()
            return
        }
        val text = links.joinToString("\n")
        val cb = getSystemService(ClipboardManager::class.java)
        cb?.setPrimaryClip(ClipData.newPlainText("pickle-links", text))
        Toast.makeText(this, "${links.size}개 링크 복사 완료!", Toast.LENGTH_SHORT).show()
    }

    private fun confirmClear() {
        val count = LinkStore.getLinks(this).size
        if (count == 0) {
            Toast.makeText(this, "이미 비어 있어요", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("목록 비우기")
            .setMessage("대기 중인 링크 ${count}개를 모두 지울까요?\n(히스토리에는 그대로 남아요)")
            .setPositiveButton("비우기") { _, _ ->
                LinkStore.clearAll(this)
                refreshAll()
                Toast.makeText(this, "비웠어요!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("취소", null)
            .show()
    }

    // ------------------------------------------------------------------ 플로팅 버블

    private fun updateFloatingSwitch() {
        if (!::floatingSwitch.isInitialized) return
        val checked = FloatingBubbleService.isEnabled(this) && Settings.canDrawOverlays(this)
        floatingSwitch.setOnCheckedChangeListener(null)
        floatingSwitch.isChecked = checked
        floatingSwitch.setOnCheckedChangeListener { _, isChecked -> onFloatingToggled(isChecked) }
    }

    private fun syncFloatingState() {
        val enabled = FloatingBubbleService.isEnabled(this)
        val canOverlay = Settings.canDrawOverlays(this)

        if (pendingOverlayRequest) {
            pendingOverlayRequest = false
            if (canOverlay) {
                startFloating(showToast = true)
                return
            }
            FloatingBubbleService.setEnabled(this, false)
            Toast.makeText(this, "권한이 없으면 플로팅 버튼을 켤 수 없어요", Toast.LENGTH_SHORT).show()
            updateFloatingSwitch()
            return
        }

        if (enabled) {
            if (canOverlay) {
                if (!FloatingBubbleService.isRunning) {
                    startFloating(showToast = false)
                    return
                }
            } else {
                FloatingBubbleService.setEnabled(this, false)
            }
        }
        updateFloatingSwitch()
    }

    private fun onFloatingToggled(checked: Boolean) {
        if (checked) {
            if (!Settings.canDrawOverlays(this)) {
                pendingOverlayRequest = true
                updateFloatingSwitch()
                Toast.makeText(this, "다른 앱 위에 표시 권한을 허용해 주세요", Toast.LENGTH_LONG).show()
                val intent = Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
                try {
                    startActivity(intent)
                } catch (e: Exception) {
                    try {
                        startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                    } catch (_: Exception) {
                    }
                }
                return
            }
            startFloating(showToast = true)
        } else {
            stopFloating()
        }
    }

    private fun startFloating(showToast: Boolean) {
        FloatingBubbleService.setEnabled(this, true)
        val intent = Intent(this, FloatingBubbleService::class.java)
            .setAction(FloatingBubbleService.ACTION_START)
        try {
            ContextCompat.startForegroundService(this, intent)
            if (showToast) {
                Toast.makeText(this, "플로팅 버튼을 켰어요! 인스타 화면에서 버블을 탭해 보세요", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            FloatingBubbleService.setEnabled(this, false)
            Toast.makeText(this, "플로팅 버튼을 켜지 못했어요", Toast.LENGTH_SHORT).show()
        }
        updateFloatingSwitch()
    }

    private fun stopFloating() {
        FloatingBubbleService.setEnabled(this, false)
        try {
            stopService(Intent(this, FloatingBubbleService::class.java))
        } catch (_: Exception) {
        }
        updateFloatingSwitch()
        Toast.makeText(this, "플로팅 버튼을 껐어요", Toast.LENGTH_SHORT).show()
    }

    private fun requestNotifPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(
                    this,
                    android.Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                ActivityCompat.requestPermissions(
                    this,
                    arrayOf(android.Manifest.permission.POST_NOTIFICATIONS),
                    100
                )
            }
        }
    }
}
