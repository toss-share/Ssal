package com.pickle.linkcollector

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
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
    private lateinit var floatingSwitch: Switch
    private var pendingOverlayRequest = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNotifPermissionIfNeeded()
        setContentView(buildUi())
        updateFloatingSwitch()
    }

    override fun onResume() {
        super.onResume()
        refreshList()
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

    private fun buildUi(): LinearLayout {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#111018"))
            setPadding(dp(18), dp(24), dp(18), dp(18))
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT
            )
        }

        val title = TextView(this).apply {
            text = "링크담기"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            setPadding(0, 0, 0, dp(4))
        }
        root.addView(title)

        countText = TextView(this).apply {
            text = "0 / ${LinkStore.DEFAULT_TARGET}"
            setTextColor(Color.parseColor("#B79CFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 38f)
            setPadding(0, dp(2), 0, dp(10))
        }
        root.addView(countText)

        root.addView(
            buildFloatingRow(),
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        )

        val hint = TextView(this).apply {
            text = "인스타에서 공유 → '링크담기' 1탭으로 자동 누적 (중복 자동 컷)"
            setTextColor(Color.parseColor("#9A98AD"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(14))
        }
        root.addView(hint)

        val sendBtn = Button(this).apply {
            text = "피클로 한 방에 보내기"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            isAllCaps = false
            background = roundedBg(Color.parseColor("#7C4DFF"))
            setPadding(dp(16), dp(14), dp(16), dp(14))
            setOnClickListener { shareAllLinks() }
        }
        root.addView(
            sendBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }

        val copyBtn = Button(this).apply {
            text = "전체 복사"
            setTextColor(Color.WHITE)
            isAllCaps = false
            background = roundedBg(Color.parseColor("#2A273A"))
            setOnClickListener { copyAllLinks() }
        }
        row.addView(
            copyBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(6)
            }
        )

        val clearBtn = Button(this).apply {
            text = "비우기"
            setTextColor(Color.parseColor("#FF7A8A"))
            isAllCaps = false
            background = roundedBg(Color.parseColor("#2A222A"))
            setOnClickListener { confirmClear() }
        }
        row.addView(
            clearBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(6)
            }
        )
        root.addView(row)

        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        scroll.addView(listContainer)
        root.addView(scroll)

        return root
    }

    private fun buildFloatingRow(): LinearLayout {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBg(Color.parseColor("#1D1B29"), 14)
            setPadding(dp(14), dp(8), dp(10), dp(8))
        }

        val label = TextView(this).apply {
            text = "🫧 플로팅 버튼 (화면 위 N/20)"
            setTextColor(Color.parseColor("#ECEAF5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

        floatingSwitch = Switch(this).apply {
            showText = false
            setOnCheckedChangeListener { _, isChecked -> onFloatingToggled(isChecked) }
        }
        row.addView(
            floatingSwitch,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        )
        return row
    }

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

    private fun refreshList() {
        val links = LinkStore.getLinks(this)
        countText.text = "${links.size} / ${LinkStore.DEFAULT_TARGET}"
        listContainer.removeAllViews()

        if (links.isEmpty()) {
            val empty = TextView(this).apply {
                text = "아직 담긴 링크가 없어요.\n인스타에서 공유 → '링크담기'를 눌러 보세요!"
                setTextColor(Color.parseColor("#6E6C80"))
                gravity = Gravity.CENTER
                setPadding(0, dp(48), 0, dp(48))
            }
            listContainer.addView(empty)
            return
        }

        links.forEachIndexed { idx, url ->
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(Color.parseColor("#1D1B29"), 10)
                setPadding(dp(12), dp(10), dp(8), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
            }

            val label = TextView(this).apply {
                text = "${idx + 1}. $url"
                setTextColor(Color.parseColor("#ECEAF5"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            }
            item.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

            val del = Button(this).apply {
                text = "×"
                setTextColor(Color.parseColor("#A3A0B8"))
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener {
                    LinkStore.removeAt(this@MainActivity, idx)
                    refreshList()
                }
            }
            item.addView(del, LinearLayout.LayoutParams(dp(40), dp(36)))

            listContainer.addView(item)
        }
    }

    private fun joinedText(): String? {
        val links = LinkStore.getLinks(this)
        if (links.isEmpty()) {
            Toast.makeText(this, "담긴 링크가 없어요", Toast.LENGTH_SHORT).show()
            return null
        }
        return links.joinToString("\n\n")
    }

    private fun shareAllLinks() {
        val text = joinedText() ?: return
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        startActivity(Intent.createChooser(sendIntent, "피클로 보내기"))
    }

    private fun copyAllLinks() {
        val text = joinedText() ?: return
        val cb = getSystemService(ClipboardManager::class.java)
        cb?.setPrimaryClip(ClipData.newPlainText("pickle-links", text))
        val count = LinkStore.getLinks(this).size
        Toast.makeText(this, "${count}개 링크 복사 완료!", Toast.LENGTH_SHORT).show()
    }

    private fun confirmClear() {
        val count = LinkStore.getLinks(this).size
        if (count == 0) {
            Toast.makeText(this, "이미 비어 있어요", Toast.LENGTH_SHORT).show()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("목록 비우기")
            .setMessage("담아 둔 링크 ${count}개를 모두 지울까요?")
            .setPositiveButton("비우기") { _, _ ->
                LinkStore.clearAll(this)
                refreshList()
                Toast.makeText(this, "비웠어요!", Toast.LENGTH_SHORT).show()
            }
            .setNegativeButton("취소", null)
            .show()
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
