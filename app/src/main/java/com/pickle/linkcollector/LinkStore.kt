package com.pickle.linkcollector

import android.content.Context
import android.content.Intent
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.regex.Pattern

/**
 * 링크담기 v1.2 저장소.
 *
 * - 대기열(queue): QueueItem(rawUrl, savedAt) — 화면 위 버블/메인 목록에 보이는 현재 묶음
 * - 영구 히스토리(history): HistoryEntry(normalizedKey, rawUrl, savedAt) — 전송/비우기 이후에도 남는 기록
 * - 가져온 중복 키(importedDedupKeys): dedup-latest.txt 등 외부 중복 DB에서 불러온 키 Set
 * - lastSentBatch: 마지막으로 보낸 묶음 URL 리스트 (복구용)
 * - 목표 개수(10/20/30, 기본 20) · 자동 공유(기본 ON) · 클립보드 비우기(기본 ON)
 */
object LinkStore {
    private const val PREF_NAME = "pickle_link_store"
    private const val KEY_QUEUE = "links_json"
    private const val KEY_HISTORY = "history_json"
    private const val KEY_TARGET = "target_count"
    private const val KEY_AUTO_SHARE = "auto_share"
    private const val KEY_CLEAR_CLIP = "clear_clipboard"
    private const val KEY_LAST_BATCH = "last_sent_batch"
    private const val KEY_IMPORTED = "imported_dedup_keys"
    private const val KEY_MIGRATED = "schema_v12"

    const val DEFAULT_TARGET = 20
    val TARGET_OPTIONS = listOf(10, 20, 30)

    /** 링크 목록이 바뀔 때마다 앱 내부(플로팅 버블 서비스 등)에 보내는 브로드캐스트 */
    const val ACTION_LINKS_CHANGED = "com.pickle.linkcollector.action.LINKS_CHANGED"

    private val URL_PATTERN = Pattern.compile("https?://\\S+")
    private val IG_SHORTCODE_PATTERN =
        Pattern.compile("instagram\\.com/(?:p|reels|reel|tv)/([A-Za-z0-9_-]+)")
    private val TOKEN_PATTERN = Regex("^[a-z][a-z0-9_]*:[A-Za-z0-9_-]+$")

    private val TRACKING_PARAMS = setOf(
        "fbclid", "gclid", "igsh", "igshid", "si", "ref", "src", "source",
        "dmpr", "cnvx", "jplx", "lqvp", "avpt", "knvt", "hvrq",
        "mc_cid", "mc_eid", "_ga", "_gl", "spm", "share"
    )

    data class QueueItem(val url: String, val savedAt: Long)

    data class HistoryEntry(val key: String, val rawUrl: String, val savedAt: Long)

    data class AddResult(
        val addedCount: Int,
        val dupCount: Int,
        val totalCount: Int,
        val dupInHistory: Int,
        val dupExternal: Int,
        val lastDupSavedAt: Long,
        val added: List<HistoryEntry>
    )

    data class UndoResult(
        val removedUrl: String,
        val totalCount: Int,
        val removedFromHistory: Boolean
    )

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    // ------------------------------------------------------------------ 정규화 키

    /** 모든 http:// / https:// 링크 허용. 플랫폼별 고유 키로 정규화한다. */
    fun normalizeKey(raw: String): String {
        val s = raw.trim()
            .trim('`', '<', '>', '"', '\'')
            .trimEnd(',', '.', ')', ']', ';')
        if (s.isEmpty()) return ""
        if (!s.startsWith("http://", ignoreCase = true) && !s.startsWith("https://", ignoreCase = true)) {
            if (TOKEN_PATTERN.matches(s)) {
                val idx = s.indexOf(':')
                return s.substring(0, idx).lowercase(Locale.ROOT) + ":" + s.substring(idx + 1)
            }
            return s.lowercase(Locale.ROOT).trimEnd('/')
        }

        val uri = try {
            Uri.parse(s)
        } catch (_: Exception) {
            null
        } ?: return s.lowercase(Locale.ROOT)

        val host = (uri.host ?: "").lowercase(Locale.ROOT).removePrefix("www.")
        val path = uri.path ?: ""

        // Instagram: /p/<code>, /reel/<code>, /reels/<code>, /tv/<code> → ig:<code>
        if (host == "instagram.com" || host.endsWith(".instagram.com") || host == "instagr.am") {
            val m = Regex("^/(?:p|reels|reel|tv)/([A-Za-z0-9_-]+)").find(path)
            if (m != null) return "ig:" + m.groupValues[1]
        }

        // YouTube: watch?v=<id>, youtu.be/<id>, /shorts/<id> → yt:<id>
        if (host == "youtu.be") {
            val seg = path.trim('/').split('/').firstOrNull { it.isNotBlank() }
            if (!seg.isNullOrBlank()) return "yt:$seg"
        }
        if (host == "youtube.com" || host.endsWith(".youtube.com")) {
            val v = uri.getQueryParameter("v")
            if (!v.isNullOrBlank()) return "yt:$v"
            val m = Regex("^/(?:shorts|live|embed)/([A-Za-z0-9_-]+)").find(path)
            if (m != null) return "yt:" + m.groupValues[1]
        }

        // 외부 dedup-latest.txt 와 같은 플랫폼 키 표기 (gf:/gfs:/nf:/nm:/moa:/bapdodi:)
        if (host == "docs.google.com") {
            val m = Regex("/forms/d/(?:e/)?([^/]+)").find(path)
            if (m != null) return "gf:" + m.groupValues[1]
        }
        if (host == "forms.gle") {
            val code = path.trim('/').split('/').firstOrNull { it.isNotBlank() }
            if (!code.isNullOrBlank()) return "gfs:$code"
        }
        if (host == "form.naver.com") {
            val m = Regex("/response/([^/]+)").find(path)
            if (m != null) return "nf:" + m.groupValues[1]
        }
        if (host == "naver.me") {
            val code = path.trim('/').split('/').firstOrNull { it.isNotBlank() }
            if (!code.isNullOrBlank()) return "nm:$code"
        }
        if (host == "moaform.com" || host.endsWith(".moaform.com")) {
            val m = Regex("/q/([^/]+)").find(path)
            if (m != null) return "moa:" + m.groupValues[1]
        }
        if (host == "event.bapdodi.cloud") {
            val m = Regex("/event/([^/]+)").find(path)
            if (m != null) return "bapdodi:" + m.groupValues[1]
        }

        // 기타 URL: 스킴·www.·추적 쿼리·해시·끝 / 정리한 소문자 URL
        val normPath = path.replace(Regex("/+"), "/").trimEnd('/').lowercase(Locale.ROOT)
        val params = ArrayList<Pair<String, String>>()
        try {
            val names = uri.queryParameterNames
            if (names != null) {
                for (name in names) {
                    val ln = name.lowercase(Locale.ROOT)
                    if (ln.startsWith("utm_") || ln in TRACKING_PARAMS) continue
                    val values = uri.getQueryParameters(name)
                    if (values.isNullOrEmpty()) {
                        params.add(ln to "")
                    } else {
                        for (v in values) params.add(ln to v.lowercase(Locale.ROOT))
                    }
                }
            }
        } catch (_: Exception) {
        }
        params.sortWith(compareBy({ it.first }, { it.second }))
        val query = params.joinToString("&") { (k, v) -> if (v.isEmpty()) k else "$k=$v" }
        val base = host + normPath
        return if (query.isEmpty()) base else "$base?$query"
    }

    fun extractUrls(rawText: String): List<String> {
        val matcher = URL_PATTERN.matcher(rawText)
        val result = mutableListOf<String>()
        while (matcher.find()) {
            val found = matcher.group().trimEnd(',', '.', ')', ']', ';', '"', '\'')
            result.add(canonicalizeUrl(found))
        }
        return result
    }

    fun canonicalizeUrl(url: String): String {
        val igMatcher = IG_SHORTCODE_PATTERN.matcher(url)
        return if (igMatcher.find()) {
            val code = igMatcher.group(1)
            val kind = when {
                url.contains("/reels/") || url.contains("/reel/") -> "reel"
                url.contains("/tv/") -> "tv"
                else -> "p"
            }
            "https://www.instagram.com/$kind/$code/"
        } else {
            url
        }
    }

    // ------------------------------------------------------------------ 마이그레이션

    /** v1.1(문자열 배열 대기열) → v1.2(QueueItem + 영구 히스토리) 1회 이전 */
    fun migrateIfNeeded(context: Context) {
        val p = prefs(context)
        if (p.getBoolean(KEY_MIGRATED, false)) return
        val now = System.currentTimeMillis()
        val queue = getQueue(context).map { if (it.savedAt <= 0L) it.copy(savedAt = now) else it }
        val history = getHistory(context).toMutableList()
        val keys = history.mapTo(HashSet()) { it.key }
        var historyChanged = false
        for (item in queue) {
            val k = normalizeKey(item.url)
            if (k.isNotEmpty() && keys.add(k)) {
                history.add(HistoryEntry(k, item.url, item.savedAt))
                historyChanged = true
            }
        }
        if (queue.isNotEmpty()) saveQueueRaw(context, queue)
        if (historyChanged) saveHistoryRaw(context, history)
        p.edit().putBoolean(KEY_MIGRATED, true).apply()
    }

    // ------------------------------------------------------------------ 대기열

    fun getQueue(context: Context): List<QueueItem> {
        val raw = prefs(context).getString(KEY_QUEUE, "[]") ?: "[]"
        val arr = try {
            JSONArray(raw)
        } catch (_: Exception) {
            JSONArray()
        }
        val out = ArrayList<QueueItem>()
        for (i in 0 until arr.length()) {
            when (val el = arr.opt(i)) {
                is String -> out.add(QueueItem(el, 0L))
                is JSONObject -> {
                    val u = el.optString("u")
                    if (u.isNotEmpty()) out.add(QueueItem(u, el.optLong("t", 0L)))
                }
            }
        }
        return out
    }

    fun getLinks(context: Context): List<String> = getQueue(context).map { it.url }

    private fun saveQueueRaw(context: Context, list: List<QueueItem>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("u", it.url).put("t", it.savedAt))
        }
        prefs(context).edit().putString(KEY_QUEUE, arr.toString()).apply()
    }

    fun notifyChanged(context: Context) {
        try {
            context.sendBroadcast(Intent(ACTION_LINKS_CHANGED).setPackage(context.packageName))
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------------ 영구 히스토리

    fun getHistory(context: Context): List<HistoryEntry> {
        val raw = prefs(context).getString(KEY_HISTORY, "[]") ?: "[]"
        val arr = try {
            JSONArray(raw)
        } catch (_: Exception) {
            JSONArray()
        }
        val out = ArrayList<HistoryEntry>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val k = o.optString("k")
            val u = o.optString("u")
            if (k.isEmpty() && u.isEmpty()) continue
            out.add(HistoryEntry(k.ifEmpty { normalizeKey(u) }, u, o.optLong("t", 0L)))
        }
        return out
    }

    private fun saveHistoryRaw(context: Context, list: List<HistoryEntry>) {
        val arr = JSONArray()
        list.forEach {
            arr.put(JSONObject().put("k", it.key).put("u", it.rawUrl).put("t", it.savedAt))
        }
        prefs(context).edit().putString(KEY_HISTORY, arr.toString()).apply()
    }

    fun removeHistoryEntry(context: Context, key: String, savedAt: Long): Boolean {
        val history = getHistory(context).toMutableList()
        val idx = history.indexOfLast { it.key == key && it.savedAt == savedAt }
        if (idx < 0) return false
        history.removeAt(idx)
        saveHistoryRaw(context, history)
        return true
    }

    // ------------------------------------------------------------------ 설정 값

    fun getTarget(context: Context): Int {
        val v = prefs(context).getInt(KEY_TARGET, DEFAULT_TARGET)
        return if (v in TARGET_OPTIONS) v else DEFAULT_TARGET
    }

    fun setTarget(context: Context, value: Int) {
        if (value !in TARGET_OPTIONS) return
        prefs(context).edit().putInt(KEY_TARGET, value).apply()
        notifyChanged(context)
    }

    fun isAutoShare(context: Context): Boolean = prefs(context).getBoolean(KEY_AUTO_SHARE, true)

    fun setAutoShare(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_SHARE, value).apply()
    }

    fun isClearClipboard(context: Context): Boolean = prefs(context).getBoolean(KEY_CLEAR_CLIP, true)

    fun setClearClipboard(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_CLEAR_CLIP, value).apply()
    }

    // ------------------------------------------------------------------ 가져온 외부 중복 키

    fun getImportedKeys(context: Context): Set<String> {
        val raw = prefs(context).getString(KEY_IMPORTED, "") ?: ""
        if (raw.isEmpty()) return HashSet()
        val set = HashSet<String>()
        for (line in raw.split('\n')) {
            val k = line.trim()
            if (k.isNotEmpty()) set.add(k)
        }
        return set
    }

    private fun saveImportedKeys(context: Context, keys: Set<String>) {
        prefs(context).edit().putString(KEY_IMPORTED, keys.joinToString("\n")).apply()
    }

    /** dedup-latest.txt(파이프 5열) · 한 줄 키(ig:.. / yt:..) · 한 줄 URL 모두 유연하게 파싱 */
    fun parseKeys(text: String): Set<String> {
        val keys = HashSet<String>()
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            if (line.isEmpty() || line.startsWith("#")) continue
            val fields = line.split('|', '\t', ',', ' ')
            for (rawField in fields) {
                val field = rawField.trim().trim('`', '<', '>', '"', '\'')
                if (field.isEmpty()) continue
                val m = URL_PATTERN.matcher(field)
                var foundUrl = false
                while (m.find()) {
                    val u = m.group().trimEnd(',', '.', ')', ']', ';', '|', '"', '\'')
                    val k = normalizeKey(u)
                    if (k.isNotEmpty()) keys.add(k)
                    foundUrl = true
                }
                if (foundUrl) continue
                val token = field.trimEnd(',', '.', ')', ']', ';')
                if (TOKEN_PATTERN.matches(token)) {
                    val k = normalizeKey(token)
                    if (k.isNotEmpty()) keys.add(k)
                }
            }
        }
        return keys
    }

    /** @return (새로 추가된 키 수, 전체 가져온 키 수) */
    fun importDedupKeys(context: Context, text: String): Pair<Int, Int> {
        val parsed = parseKeys(text)
        val existing = getImportedKeys(context).toMutableSet()
        var added = 0
        for (k in parsed) {
            if (existing.add(k)) added++
        }
        if (added > 0) saveImportedKeys(context, existing)
        return added to existing.size
    }

    // ------------------------------------------------------------------ 담기 / 중복 컷

    fun addFromSharedText(context: Context, rawText: String): AddResult {
        migrateIfNeeded(context)
        val queue = getQueue(context).toMutableList()
        val history = getHistory(context).toMutableList()
        val imported = getImportedKeys(context)

        val queueByKey = HashMap<String, QueueItem>()
        for (q in queue) queueByKey[normalizeKey(q.url)] = q
        val historyByKey = HashMap<String, HistoryEntry>()
        for (h in history) historyByKey[h.key] = h

        val incoming = extractUrls(rawText)
        var added = 0
        var dupHistory = 0
        var dupExternal = 0
        var lastDupAt = 0L
        val addedEntries = ArrayList<HistoryEntry>()
        val now = System.currentTimeMillis()

        for (url in incoming) {
            val key = normalizeKey(url)
            if (key.isEmpty()) continue
            val hist = historyByKey[key]
            if (queueByKey.containsKey(key) || hist != null) {
                dupHistory++
                val t = queueByKey[key]?.savedAt?.takeIf { it > 0L }
                    ?: hist?.savedAt?.takeIf { it > 0L }
                    ?: now
                if (t > lastDupAt) lastDupAt = t
                continue
            }
            if (imported.contains(key)) {
                dupExternal++
                continue
            }
            val entry = HistoryEntry(key, url, now)
            queue.add(QueueItem(url, now))
            queueByKey[key] = QueueItem(url, now)
            history.add(entry)
            historyByKey[key] = entry
            addedEntries.add(entry)
            added++
        }

        if (added > 0) {
            saveQueueRaw(context, queue)
            saveHistoryRaw(context, history)
            notifyChanged(context)
        }

        return AddResult(
            addedCount = added,
            dupCount = dupHistory + dupExternal,
            totalCount = queue.size,
            dupInHistory = dupHistory,
            dupExternal = dupExternal,
            lastDupSavedAt = lastDupAt,
            added = addedEntries
        )
    }

    fun formatMonthDay(millis: Long): String {
        val t = if (millis > 0L) millis else System.currentTimeMillis()
        return SimpleDateFormat("MM/dd", Locale.KOREA).format(Date(t))
    }

    fun dupMessage(res: AddResult): String? = when {
        res.dupInHistory > 0 -> "이미 담은 링크예요! (${formatMonthDay(res.lastDupSavedAt)})"
        res.dupExternal > 0 -> "기존 중복 목록에 있어요!"
        else -> null
    }

    /** 버블 길게 누르기 = 방금 담은 마지막 1개 취소 (해당 저장 시각의 히스토리 1건도 함께 롤백) */
    fun undoLast(context: Context): UndoResult? {
        migrateIfNeeded(context)
        val queue = getQueue(context).toMutableList()
        if (queue.isEmpty()) return null
        val last = queue.removeAt(queue.size - 1)
        val key = normalizeKey(last.url)
        val history = getHistory(context).toMutableList()
        var removedHistory = false
        val idx = history.indexOfLast { it.key == key && it.savedAt == last.savedAt }
        if (idx >= 0) {
            history.removeAt(idx)
            removedHistory = true
        }
        saveQueueRaw(context, queue)
        if (removedHistory) saveHistoryRaw(context, history)
        notifyChanged(context)
        return UndoResult(last.url, queue.size, removedHistory)
    }

    fun removeFromQueueAt(context: Context, index: Int): List<String> {
        val queue = getQueue(context).toMutableList()
        if (index in queue.indices) {
            queue.removeAt(index)
            saveQueueRaw(context, queue)
            notifyChanged(context)
        }
        return queue.map { it.url }
    }

    /** 대기열만 비움 — 히스토리는 그대로 보존 */
    fun clearAll(context: Context) {
        saveQueueRaw(context, emptyList())
        notifyChanged(context)
    }

    // ------------------------------------------------------------------ 보낸 묶음 백업 / 복구

    fun getLastSentBatch(context: Context): List<String> {
        val raw = prefs(context).getString(KEY_LAST_BATCH, "[]") ?: "[]"
        val arr = try {
            JSONArray(raw)
        } catch (_: Exception) {
            JSONArray()
        }
        val out = ArrayList<String>()
        for (i in 0 until arr.length()) {
            val s = arr.optString(i)
            if (s.isNotBlank()) out.add(s)
        }
        return out
    }

    private fun saveLastSentBatch(context: Context, urls: List<String>) {
        val arr = JSONArray()
        urls.forEach { arr.put(it) }
        prefs(context).edit().putString(KEY_LAST_BATCH, arr.toString()).apply()
    }

    /** 대기열을 lastSentBatch로 백업한 뒤 대기열을 비우고, 보낼 URL 리스트를 돌려준다 */
    fun takeBatchForSend(context: Context): List<String> {
        migrateIfNeeded(context)
        val queue = getQueue(context)
        if (queue.isEmpty()) return emptyList()
        val urls = queue.map { it.url }
        saveLastSentBatch(context, urls)
        saveQueueRaw(context, emptyList())
        notifyChanged(context)
        return urls
    }

    /** 방금 보낸 묶음을 현재 대기열에 중복 제외하고 다시 채운다 */
    fun restoreLastSentBatch(context: Context): Int {
        migrateIfNeeded(context)
        val batch = getLastSentBatch(context)
        if (batch.isEmpty()) return 0
        val queue = getQueue(context).toMutableList()
        val history = getHistory(context).toMutableList()
        val queueKeys = queue.mapTo(HashSet()) { normalizeKey(it.url) }
        val historyKeys = history.mapTo(HashSet()) { it.key }
        val now = System.currentTimeMillis()
        var restored = 0
        for (url in batch) {
            val key = normalizeKey(url)
            if (key.isEmpty() || !queueKeys.add(key)) continue
            queue.add(QueueItem(url, now))
            if (historyKeys.add(key)) history.add(HistoryEntry(key, url, now))
            restored++
        }
        if (restored > 0) {
            saveQueueRaw(context, queue)
            saveHistoryRaw(context, history)
            notifyChanged(context)
        }
        return restored
    }

    // ------------------------------------------------------------------ 내보내기

    fun buildHistoryText(entries: List<HistoryEntry>): String {
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA)
        val sb = StringBuilder()
        sb.append("# 링크담기 히스토리 내보내기 (").append(entries.size).append("건)\n")
        for (h in entries.sortedBy { it.savedAt }) {
            sb.append(h.key).append('\t').append(h.rawUrl).append('\t')
                .append(df.format(Date(h.savedAt))).append('\n')
        }
        return sb.toString()
    }

    fun buildBackupText(context: Context): String {
        val history = getHistory(context)
        val imported = getImportedKeys(context)
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.KOREA)
        val sb = StringBuilder()
        sb.append("# 링크담기 백업 ").append(df.format(Date())).append('\n')
        sb.append("# 히스토리 (").append(history.size).append("건)\n")
        for (h in history.sortedBy { it.savedAt }) {
            sb.append(h.key).append('\t').append(h.rawUrl).append('\t')
                .append(df.format(Date(h.savedAt))).append('\n')
        }
        sb.append("# 가져온 중복 키 (").append(imported.size).append("건)\n")
        for (k in imported.sorted()) sb.append(k).append('\n')
        return sb.toString()
    }
}
