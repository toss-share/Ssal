package com.pickle.linkcollector

import android.app.Activity
import android.app.AlertDialog
import android.app.DatePickerDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 히스토리 화면: 전송/비우기 이후에도 남는 영구 기록을 기간별로 조회·삭제·내보내기.
 * - 필터 칩: 오늘 / 최근 7일 / 이번 달 / 전체 / 직접 선택
 * - 중복 DB 불러오기(SAF) · 히스토리 백업(SAF) · 선택 기간 내보내기(SAF)
 */
class HistoryActivity : Activity() {

    private enum class Filter(val label: String) {
        TODAY("오늘"),
        WEEK("최근 7일"),
        MONTH("이번 달"),
        ALL("전체"),
        CUSTOM("직접 선택")
    }

    private lateinit var countBadge: TextView
    private lateinit var importedInfo: TextView
    private lateinit var listContainer: LinearLayout
    private val chipButtons = LinkedHashMap<Filter, Button>()

    private var currentFilter = Filter.TODAY
    private var customStart = 0L
    private var customEnd = 0L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LinkStore.migrateIfNeeded(this)
        setContentView(buildUi())
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP,
        value.toFloat(),
        resources.displayMetrics
    ).toInt()

    private fun roundedBg(color: Int, radiusDp: Int = 12): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
        }

    private fun textColor(hex: String): Int = Color.parseColor(hex)

    // ------------------------------------------------------------------ UI

    private fun buildUi(): ScrollView {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(20), dp(18), dp(32))
        }

        val topRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val backBtn = Button(this).apply {
            text = "← 뒤로"
            setTextColor(textColor("#ECEAF5"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            isAllCaps = false
            background = roundedBg(textColor("#2A273A"), 10)
            setPadding(dp(10), 0, dp(10), 0)
            minHeight = dp(36)
            minimumHeight = dp(36)
            setOnClickListener { finish() }
        }
        topRow.addView(backBtn)
        val title = TextView(this).apply {
            text = "히스토리"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(dp(12), 0, 0, 0)
        }
        topRow.addView(title)
        content.addView(
            topRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        )

        importedInfo = TextView(this).apply {
            text = "가져온 중복 키 0건"
            setTextColor(textColor("#8E8BA3"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 0, 0, dp(6))
        }
        content.addView(importedInfo)

        countBadge = TextView(this).apply {
            text = "총 0개"
            setTextColor(textColor("#B79CFF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 30f)
            setTypeface(Typeface.DEFAULT_BOLD)
            setPadding(0, 0, 0, dp(8))
        }
        content.addView(countBadge)

        // 필터 칩
        val chipRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        for (f in Filter.values()) {
            val chip = Button(this).apply {
                text = f.label
                isAllCaps = false
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                minHeight = dp(38)
                minimumHeight = dp(38)
                setPadding(dp(12), 0, dp(12), 0)
                setOnClickListener { onChipClicked(f) }
            }
            chipButtons[f] = chip
            chipRow.addView(
                chip,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { rightMargin = dp(6) }
            )
        }
        val chipScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            addView(chipRow)
        }
        content.addView(
            chipScroll,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        )

        // 중복 DB 불러오기 / 히스토리 백업
        val ioRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        val importBtn = Button(this).apply {
            text = "중복 DB 불러오기"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            isAllCaps = false
            background = roundedBg(textColor("#2A273A"))
            setOnClickListener { pickImportFile() }
        }
        ioRow.addView(
            importBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(5)
            }
        )
        val backupBtn = Button(this).apply {
            text = "히스토리 백업"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            isAllCaps = false
            background = roundedBg(textColor("#2A273A"))
            setOnClickListener { pickExportFile(REQ_EXPORT_ALL) }
        }
        ioRow.addView(
            backupBtn,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                leftMargin = dp(5)
            }
        )
        content.addView(
            ioRow,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(8) }
        )

        val exportBtn = Button(this).apply {
            text = "선택 기간 내보내기"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f)
            isAllCaps = false
            background = roundedBg(textColor("#3B2F66"))
            setOnClickListener { pickExportFile(REQ_EXPORT_SELECTED) }
        }
        content.addView(
            exportBtn,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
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

    private fun onChipClicked(f: Filter) {
        if (f == Filter.CUSTOM) {
            pickCustomRange()
            return
        }
        currentFilter = f
        refresh()
    }

    private fun pickCustomRange() {
        val cal = Calendar.getInstance()
        DatePickerDialog(
            this,
            { _, y, m, d ->
                val startCal = Calendar.getInstance().apply {
                    set(y, m, d, 0, 0, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val start = startCal.timeInMillis
                DatePickerDialog(
                    this,
                    { _, y2, m2, d2 ->
                        val endCal = Calendar.getInstance().apply {
                            set(y2, m2, d2, 0, 0, 0)
                            set(Calendar.MILLISECOND, 0)
                            add(Calendar.DAY_OF_MONTH, 1)
                        }
                        var s = start
                        var e = endCal.timeInMillis
                        if (e <= s) {
                            val tmp = s
                            s = e - 24L * 60L * 60L * 1000L
                            e = tmp + 24L * 60L * 60L * 1000L
                        }
                        customStart = s
                        customEnd = e
                        currentFilter = Filter.CUSTOM
                        refresh()
                    },
                    y, m, d
                ).show()
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    // ------------------------------------------------------------------ 기간 필터

    private fun boundsFor(f: Filter): Pair<Long, Long> {
        if (f == Filter.ALL) return 0L to Long.MAX_VALUE
        if (f == Filter.CUSTOM) {
            if (customEnd <= customStart) return 0L to 0L
            return customStart to customEnd
        }
        val todayStart = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val tomorrowStart = (todayStart.clone() as Calendar).apply {
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
        return when (f) {
            Filter.TODAY -> todayStart.timeInMillis to tomorrowStart
            Filter.WEEK -> (todayStart.clone() as Calendar).apply {
                add(Calendar.DAY_OF_MONTH, -6)
            }.timeInMillis to tomorrowStart
            Filter.MONTH -> (todayStart.clone() as Calendar).apply {
                set(Calendar.DAY_OF_MONTH, 1)
            }.timeInMillis to tomorrowStart
            else -> 0L to Long.MAX_VALUE
        }
    }

    private fun filterLabel(): String = when (currentFilter) {
        Filter.CUSTOM -> {
            val df = SimpleDateFormat("MM/dd", Locale.KOREA)
            "직접 선택 ${df.format(Date(customStart))}~${df.format(Date(customEnd - 1))}"
        }
        else -> currentFilter.label
    }

    private fun filteredEntries(): List<LinkStore.HistoryEntry> {
        val (start, end) = boundsFor(currentFilter)
        return LinkStore.getHistory(this)
            .filter { it.savedAt in start until end }
            .sortedByDescending { it.savedAt }
    }

    // ------------------------------------------------------------------ 그리기

    private fun refresh() {
        if (!::countBadge.isInitialized) return

        importedInfo.text = "가져온 중복 키 ${LinkStore.getImportedKeys(this).size}건"

        for ((f, chip) in chipButtons) {
            val selected = f == currentFilter
            chip.background = roundedBg(textColor(if (selected) "#7C4DFF" else "#2A273A"), 18)
            chip.setTextColor(if (selected) Color.WHITE else textColor("#B9B6CC"))
        }

        val entries = filteredEntries()
        countBadge.text = "총 ${entries.size}개 · ${filterLabel()}"

        listContainer.removeAllViews()
        if (entries.isEmpty()) {
            val empty = TextView(this).apply {
                text = "이 기간에 담은 링크가 없어요."
                setTextColor(textColor("#6E6C80"))
                gravity = Gravity.CENTER
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(40), 0, dp(40))
            }
            listContainer.addView(empty)
            return
        }

        val df = SimpleDateFormat("MM/dd HH:mm", Locale.KOREA)
        for (entry in entries) {
            val item = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg(textColor("#1D1B29"), 10)
                setPadding(dp(12), dp(8), dp(8), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(7) }
            }

            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
            }
            val timeText = TextView(this).apply {
                text = df.format(Date(entry.savedAt))
                setTextColor(textColor("#8E8BA3"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            }
            col.addView(timeText)
            val urlText = TextView(this).apply {
                text = entry.rawUrl.ifEmpty { entry.key }
                setTextColor(textColor("#ECEAF5"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            }
            col.addView(urlText)
            item.addView(
                col,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )

            val del = Button(this).apply {
                text = "×"
                setTextColor(textColor("#A3A0B8"))
                setBackgroundColor(Color.TRANSPARENT)
                setOnClickListener {
                    LinkStore.removeHistoryEntry(this@HistoryActivity, entry.key, entry.savedAt)
                    refresh()
                }
            }
            item.addView(del, LinearLayout.LayoutParams(dp(40), dp(36)))

            listContainer.addView(item)
        }
    }

    // ------------------------------------------------------------------ SAF 불러오기 / 내보내기

    private fun pickImportFile() {
        val intent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "*/*"
            putExtra(
                Intent.EXTRA_MIME_TYPES,
                arrayOf("text/plain", "text/*", "application/octet-stream")
            )
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQ_IMPORT)
        } catch (e: Exception) {
            Toast.makeText(this, "파일 선택 창을 열지 못했어요", Toast.LENGTH_SHORT).show()
        }
    }

    private fun pickExportFile(requestCode: Int) {
        if (requestCode == REQ_EXPORT_SELECTED && filteredEntries().isEmpty()) {
            Toast.makeText(this, "내보낼 링크가 없어요", Toast.LENGTH_SHORT).show()
            return
        }
        val stamp = SimpleDateFormat("yyyyMMdd-HHmm", Locale.KOREA).format(Date())
        val name = if (requestCode == REQ_EXPORT_ALL) {
            "link-collector-backup-$stamp.txt"
        } else {
            "link-collector-history-$stamp.txt"
        }
        val intent = Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "text/plain"
            putExtra(Intent.EXTRA_TITLE, name)
        }
        try {
            @Suppress("DEPRECATION")
            startActivityForResult(intent, requestCode)
        } catch (e: Exception) {
            Toast.makeText(this, "저장 창을 열지 못했어요", Toast.LENGTH_SHORT).show()
        }
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK) return
        val uri: Uri = data?.data ?: return

        when (requestCode) {
            REQ_IMPORT -> {
                val text = try {
                    contentResolver.openInputStream(uri)
                        ?.bufferedReader(Charsets.UTF_8)
                        ?.use { it.readText() }
                } catch (e: Exception) {
                    null
                }
                if (text == null) {
                    Toast.makeText(this, "파일을 읽지 못했어요", Toast.LENGTH_SHORT).show()
                    return
                }
                val (added, total) = LinkStore.importDedupKeys(this, text)
                AlertDialog.Builder(this)
                    .setTitle("중복 DB 불러오기")
                    .setMessage("새로 추가된 중복 키 ${added}건\n총 ${total}건을 기준으로 중복을 걸러요.")
                    .setPositiveButton("확인", null)
                    .show()
                refresh()
            }

            REQ_EXPORT_ALL -> {
                val ok = writeTextToUri(uri, LinkStore.buildBackupText(this))
                Toast.makeText(
                    this,
                    if (ok) "히스토리 백업을 저장했어요!" else "저장하지 못했어요",
                    Toast.LENGTH_SHORT
                ).show()
            }

            REQ_EXPORT_SELECTED -> {
                val entries = filteredEntries()
                val ok = writeTextToUri(uri, LinkStore.buildHistoryText(entries))
                Toast.makeText(
                    this,
                    if (ok) "${entries.size}개 내보냈어요!" else "저장하지 못했어요",
                    Toast.LENGTH_SHORT
                ).show()
            }
        }
    }

    private fun writeTextToUri(uri: Uri, text: String): Boolean {
        return try {
            contentResolver.openOutputStream(uri, "wt")
                ?.bufferedWriter(Charsets.UTF_8)
                ?.use { it.write(text) }
            true
        } catch (e: Exception) {
            false
        }
    }

    companion object {
        private const val REQ_IMPORT = 101
        private const val REQ_EXPORT_ALL = 102
        private const val REQ_EXPORT_SELECTED = 103
    }
}
