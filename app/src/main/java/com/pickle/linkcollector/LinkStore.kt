package com.pickle.linkcollector

import android.content.Context
import android.content.Intent
import org.json.JSONArray
import java.util.regex.Pattern

object LinkStore {
    private const val PREF_NAME = "pickle_link_store"
    private const val KEY_LINKS = "links_json"
    const val DEFAULT_TARGET = 20

    /** 링크 목록이 바뀔 때마다 앱 내부(플로팅 버블 서비스 등)에 보내는 브로드캐스트 */
    const val ACTION_LINKS_CHANGED = "com.pickle.linkcollector.action.LINKS_CHANGED"

    private val URL_PATTERN = Pattern.compile("https?://\\S+")
    private val IG_SHORTCODE_PATTERN =
        Pattern.compile("instagram\\.com/(?:p|reel|tv)/([A-Za-z0-9_-]+)")

    data class AddResult(
        val addedCount: Int,
        val dupCount: Int,
        val totalCount: Int
    )

    fun extractUrls(rawText: String): List<String> {
        val matcher = URL_PATTERN.matcher(rawText)
        val result = mutableListOf<String>()
        while (matcher.find()) {
            val found = matcher.group().trimEnd(',', '.', ')', ']', ';')
            result.add(canonicalizeUrl(found))
        }
        return result
    }

    fun canonicalizeUrl(url: String): String {
        val igMatcher = IG_SHORTCODE_PATTERN.matcher(url)
        return if (igMatcher.find()) {
            val code = igMatcher.group(1)
            val kind = if (url.contains("/reel/")) "reel" else if (url.contains("/tv/")) "tv" else "p"
            "https://www.instagram.com/$kind/$code/"
        } else {
            url
        }
    }

    private fun dedupKey(url: String): String {
        val igMatcher = IG_SHORTCODE_PATTERN.matcher(url)
        return if (igMatcher.find()) {
            "ig:${igMatcher.group(1)}"
        } else {
            url.trim().lowercase()
        }
    }

    fun getLinks(context: Context): List<String> {
        val prefs = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LINKS, "[]") ?: "[]"
        val arr = JSONArray(raw)
        val list = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            list.add(arr.getString(i))
        }
        return list
    }

    private fun saveLinks(context: Context, list: List<String>) {
        val arr = JSONArray()
        list.forEach { arr.put(it) }
        context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LINKS, arr.toString())
            .apply()
        notifyChanged(context)
    }

    fun notifyChanged(context: Context) {
        try {
            context.sendBroadcast(
                Intent(ACTION_LINKS_CHANGED).setPackage(context.packageName)
            )
        } catch (_: Exception) {
        }
    }

    fun addFromSharedText(context: Context, rawText: String): AddResult {
        val current = getLinks(context).toMutableList()
        val existingKeys = current.map { dedupKey(it) }.toMutableSet()
        val incoming = extractUrls(rawText)

        var added = 0
        var dup = 0
        for (url in incoming) {
            val key = dedupKey(url)
            if (existingKeys.add(key)) {
                current.add(url)
                added++
            } else {
                dup++
            }
        }
        if (added > 0) {
            saveLinks(context, current)
        }
        return AddResult(added, dup, current.size)
    }

    fun removeAt(context: Context, index: Int): List<String> {
        val current = getLinks(context).toMutableList()
        if (index in current.indices) {
            current.removeAt(index)
            saveLinks(context, current)
        }
        return current
    }

    fun clearAll(context: Context) {
        saveLinks(context, emptyList())
    }
}
