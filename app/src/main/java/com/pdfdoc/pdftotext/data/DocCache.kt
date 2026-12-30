package com.pdfdoc.pdftotext.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

data class CachedProject(
    val projectId: String,
    val uriString: String,
    val name: String,
    val language: String,
    val pages: List<PageContent>,
    val analysisSummary: String,
    val quizJson: String,
    val updatedAt: Long
)

class DocCache(private val context: Context) {

    private fun rootDir(): File = File(context.filesDir, "projects").apply { mkdirs() }

    fun projectIdFor(key: String): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(key.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
            .take(16)
    }

    private fun projectFile(projectId: String): File =
        File(File(rootDir(), projectId).apply { mkdirs() }, "project.json")

    fun hasCache(projectId: String): Boolean =
        projectId.isNotBlank() && projectFile(projectId).exists()

    fun save(
        projectId: String,
        uriString: String,
        name: String,
        language: String,
        pages: List<PageContent>,
        analysisSummary: String = "",
        quizJson: String = ""
    ) {
        try {
            val projDir = File(rootDir(), projectId).apply { mkdirs() }
            val arr = JSONArray()
            pages.forEach { p ->
                var persistedImg = p.imagePath
                if (!p.imagePath.isNullOrBlank()) {
                    val src = File(p.imagePath)
                    if (src.exists() && !src.absolutePath.startsWith(projDir.absolutePath)) {
                        val dst = File(projDir, "page_${p.pageNumber}.jpg")
                        src.copyTo(dst, overwrite = true)
                        persistedImg = dst.absolutePath
                    }
                }
                arr.put(
                    JSONObject()
                        .put("pageNumber", p.pageNumber)
                        .put("imagePath", persistedImg ?: "")
                        .put("text", p.text)
                        .put("source", p.source)
                        .put("hasEmbeddedImage", p.hasEmbeddedImage)
                )
            }
            val root = JSONObject()
                .put("projectId", projectId)
                .put("uriString", uriString)
                .put("name", name)
                .put("language", language)
                .put("analysisSummary", analysisSummary)
                .put("quizJson", quizJson)
                .put("updatedAt", System.currentTimeMillis())
                .put("pages", arr)
            projectFile(projectId).writeText(root.toString(), Charsets.UTF_8)
        } catch (_: Exception) {
        }
    }

    fun load(projectId: String): CachedProject? {
        val file = projectFile(projectId)
        if (!file.exists()) return null
        return try {
            val root = JSONObject(file.readText(Charsets.UTF_8))
            val arr = root.getJSONArray("pages")
            val pages = (0 until arr.length()).map { i ->
                val obj = arr.getJSONObject(i)
                val img = obj.optString("imagePath", "")
                PageContent(
                    pageNumber = obj.getInt("pageNumber"),
                    imagePath = img.ifBlank { null },
                    text = obj.optString("text", ""),
                    source = obj.optString("source", "TEXT"),
                    hasEmbeddedImage = obj.optBoolean("hasEmbeddedImage", false)
                )
            }
            CachedProject(
                projectId = root.getString("projectId"),
                uriString = root.optString("uriString", ""),
                name = root.optString("name", "Document"),
                language = root.optString("language", OcrLanguage.MIXED.label),
                pages = pages,
                analysisSummary = root.optString("analysisSummary", ""),
                quizJson = root.optString("quizJson", ""),
                updatedAt = root.optLong("updatedAt", 0L)
            )
        } catch (_: Exception) {
            null
        }
    }

    fun delete(projectId: String) {
        if (projectId.isBlank()) return
        try {
            val projDir = File(rootDir(), projectId)
            if (projDir.exists()) {
                projDir.deleteRecursively()
            }
        } catch (_: Exception) {
        }
    }

    fun clearAll() {
        try {
            val root = rootDir()
            if (root.exists()) {
                root.listFiles()?.forEach { child ->
                    try {
                        child.deleteRecursively()
                    } catch (_: Exception) {
                    }
                }
            }
        } catch (_: Exception) {
        }
    }
}
