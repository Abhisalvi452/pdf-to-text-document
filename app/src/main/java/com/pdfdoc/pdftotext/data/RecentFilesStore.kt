package com.pdfdoc.pdftotext.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

class RecentFilesStore(context: Context) {
    private val prefs = context.getSharedPreferences("pdf_to_text_recents", Context.MODE_PRIVATE)
    private val key = "recent_list"

    fun getAll(): List<RecentFile> {
        val raw = prefs.getString(key, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                RecentFile(
                    uriString = obj.getString("uri"),
                    name = obj.getString("name"),
                    language = obj.optString("lang", OcrLanguage.MIXED.name),
                    timestamp = obj.optLong("ts", System.currentTimeMillis())
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun add(file: RecentFile) {
        val current = getAll().filterNot { it.uriString == file.uriString }.toMutableList()
        current.add(0, file)
        val trimmed = current.take(15)
        val arr = JSONArray()
        trimmed.forEach {
            arr.put(
                JSONObject()
                    .put("uri", it.uriString)
                    .put("name", it.name)
                    .put("lang", it.language)
                    .put("ts", it.timestamp)
            )
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }
}
