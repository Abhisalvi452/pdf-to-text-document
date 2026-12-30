package com.pdfdoc.pdftotext.engine

import android.util.Base64
import com.pdfdoc.pdftotext.data.AiAnalysisResult
import com.pdfdoc.pdftotext.data.AiConfig
import com.pdfdoc.pdftotext.data.PageContent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

object AiService {

    suspend fun fetchModels(config: AiConfig): Result<List<String>> = withContext(Dispatchers.IO) {
        val base = config.effectiveBaseUrl()
        if (config.apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("कृपया पहले API Key डालें।"))
        }
        try {
            when (config.provider) {
                "gemini" -> {
                    val url = "$base/models?key=${config.apiKey}"
                    val resp = httpGet(url, emptyMap())
                    val json = JSONObject(resp)
                    val arr = json.optJSONArray("models") ?: JSONArray()
                    val list = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val name = obj.optString("name", "").removePrefix("models/")
                        val methods = obj.optJSONArray("supportedGenerationMethods") ?: JSONArray()
                        val supportsGen = (0 until methods.length()).any {
                            methods.optString(it) == "generateContent"
                        }
                        if (supportsGen && name.isNotBlank()) list.add(name)
                    }
                    val sorted = list.sortedBy {
                        when {
                            it.contains("flash", ignoreCase = true) -> 0
                            it.contains("pro", ignoreCase = true) -> 1
                            else -> 2
                        }
                    }
                    Result.success(sorted)
                }
                "openrouter" -> {
                    val resp = httpGet(
                        "$base/models",
                        mapOf("Authorization" to "Bearer ${config.apiKey}")
                    )
                    val arr = JSONObject(resp).optJSONArray("data") ?: JSONArray()
                    val freeModels = mutableListOf<String>()
                    val otherModels = mutableListOf<String>()
                    for (i in 0 until arr.length()) {
                        val obj = arr.getJSONObject(i)
                        val id = obj.optString("id", "")
                        if (id.isBlank()) continue
                        val pricing = obj.optJSONObject("pricing")
                        val promptPrice = pricing?.optString("prompt", "1") ?: "1"
                        val completionPrice = pricing?.optString("completion", "1") ?: "1"
                        val isFree = id.endsWith(":free") || (promptPrice == "0" && completionPrice == "0")
                        if (isFree) freeModels.add(id) else otherModels.add(id)
                    }
                    val sortedFree = freeModels.sortedBy {
                        when {
                            it.contains("vision", true) || it.contains("gemini", true) || it.contains("vl", true) -> 0
                            else -> 1
                        }
                    }
                    Result.success(if (sortedFree.isNotEmpty()) sortedFree else otherModels.take(25))
                }
                else -> {
                    val resp = httpGet(
                        "$base/models",
                        mapOf("Authorization" to "Bearer ${config.apiKey}")
                    )
                    val arr = JSONObject(resp).optJSONArray("data") ?: JSONArray()
                    val list = (0 until arr.length()).mapNotNull {
                        arr.optJSONObject(it)?.optString("id")?.takeIf { s -> s.isNotBlank() }
                    }
                    Result.success(list)
                }
            }
        } catch (e: Exception) {
            Result.failure(Exception(friendlyError(e)))
        }
    }

    suspend fun formatPage(
        config: AiConfig,
        rawText: String,
        imagePath: String?
    ): Result<String> = withContext(Dispatchers.IO) {
        if (config.apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("कृपया Settings में AI API Key सेट करें।"))
        }
        val prompt = buildString {
            appendLine("You are a careful document formatting assistant for Hindi + English OCR output.")
            appendLine("Fix OCR mistakes, broken lines, and spacing. Preserve original meaning strictly—DO NOT add new facts.")
            appendLine("Format clearly using:")
            appendLine("- # Heading / ## Subheading where appropriate")
            appendLine("- Clean paragraphs and • bullet lists")
            appendLine("- Pipe-delimited Markdown tables (col1 | col2 | col3) if tabular data is visible")
            appendLine("Return ONLY the cleaned formatted text, no intro or commentary.")
            appendLine()
            appendLine("OCR TEXT:")
            appendLine(rawText)
        }
        callAi(config, prompt, imagePath)
    }

    suspend fun analyzeAndBuildQuiz(
        config: AiConfig,
        pages: List<PageContent>,
        sourceTitle: String
    ): Result<AiAnalysisResult> = withContext(Dispatchers.IO) {
        if (config.apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("कृपया Settings में AI API Key सेट करें।"))
        }
        val combined = buildString {
            pages.forEach { p ->
                appendLine("=== PAGE ${p.pageNumber} ===")
                appendLine(p.text.take(3500))
                appendLine()
            }
        }.take(24000)

        val prompt = buildString {
            appendLine("Analyze this document (Hindi + English) and return STRICT VALID JSON ONLY (no markdown fences, no commentary).")
            appendLine("Determine if it contains questions/answers, MCQs, exam paper, or study material suitable for a Telegram Quiz Bot.")
            appendLine("Use this EXACT JSON schema:")
            appendLine("{")
            appendLine("  "source_title": "$sourceTitle",")
            appendLine("  "is_quiz_document": true,")
            appendLine("  "document_type": "MCQ_EXAM | QA_BOOK | NOTES | TABLE | GENERAL",")
            appendLine("  "summary": "short 1-2 line summary in Hindi/English",")
            appendLine("  "total_questions": 0,")
            appendLine("  "questions": [")
            appendLine("    {")
            appendLine("      "id": 1,")
            appendLine("      "page": 1,")
            appendLine("      "question_en": "max 250 chars",")
            appendLine("      "question_hi": "max 250 chars",")
            appendLine("      "options_en": ["opt1", "opt2", "opt3", "opt4"],")
            appendLine("      "options_hi": ["विकल्प1", "विकल्प2", "विकल्प3", "विकल्प4"],")
            appendLine("      "correct_index": 0,")
            appendLine("      "explanation_en": "max 180 chars",")
            appendLine("      "explanation_hi": "max 180 chars"")
            appendLine("    }")
            appendLine("  ]")
            appendLine("}")
            appendLine("If exact answers are in the text use them; if it is notes/book without MCQs, extract up to 10 high-quality factual MCQs grounded strictly in the text. Keep options count exactly 4 and correct_index 0..3.")
            appendLine()
            appendLine("DOCUMENT TEXT:")
            appendLine(combined)
        }

        val rawRes = callAi(config, prompt, null)
        if (rawRes.isFailure) return@withContext Result.failure(rawRes.exceptionOrNull()!!)

        return@withContext try {
            val cleaned = stripCodeFences(rawRes.getOrThrow())
            val obj = JSONObject(cleaned)
            val qArr = obj.optJSONArray("questions") ?: JSONArray()
            obj.put("total_questions", qArr.length())
            Result.success(
                AiAnalysisResult(
                    isQuizDocument = obj.optBoolean("is_quiz_document", qArr.length() > 0),
                    documentType = obj.optString("document_type", "GENERAL"),
                    summary = obj.optString("summary", ""),
                    totalQuestions = qArr.length(),
                    quizJson = obj.toString(2)
                )
            )
        } catch (e: Exception) {
            Result.failure(Exception("AI ने सही JSON नहीं दिया। कृपया दूसरा model चुनकर दोबारा कोशिश करें।"))
        }
    }

    private suspend fun callAi(
        config: AiConfig,
        prompt: String,
        imagePath: String?
    ): Result<String> {
        val base = config.effectiveBaseUrl()
        val chosenModel = config.model.trim().ifBlank {
            if (config.provider == "gemini") "gemini-2.0-flash"
            else {
                val live = fetchModels(config).getOrNull().orEmpty()
                live.firstOrNull() ?: return Result.failure(Exception("कोई working model नहीं मिला। Settings में manual model ID डालें।"))
            }
        }

        return try {
            val base64Img = imagePath?.let { path ->
                val f = File(path)
                if (f.exists() && f.length() < 2_500_000L) {
                    Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
                } else null
            }

            if (config.provider == "gemini") {
                val parts = JSONArray().put(JSONObject().put("text", prompt))
                if (base64Img != null) {
                    parts.put(
                        JSONObject().put(
                            "inline_data",
                            JSONObject().put("mime_type", "image/jpeg").put("data", base64Img)
                        )
                    )
                }
                val body = JSONObject().put(
                    "contents",
                    JSONArray().put(JSONObject().put("parts", parts))
                )
                val url = "$base/models/$chosenModel:generateContent?key=${config.apiKey}"
                val resp = httpPost(url, body.toString(), emptyMap())
                val json = JSONObject(resp)
                val text = json.getJSONArray("candidates")
                    .getJSONObject(0)
                    .getJSONObject("content")
                    .getJSONArray("parts")
                    .getJSONObject(0)
                    .getString("text")
                Result.success(text.trim())
            } else {
                val contentArr = JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
                if (base64Img != null && (chosenModel.contains("vision", true) || chosenModel.contains("gemini", true) || chosenModel.contains("vl", true))) {
                    contentArr.put(
                        JSONObject()
                            .put("type", "image_url")
                            .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$base64Img"))
                    )
                }
                val msgContent: Any = if (contentArr.length() == 1) prompt else contentArr
                val body = JSONObject()
                    .put("model", chosenModel)
                    .put("messages", JSONArray().put(JSONObject().put("role", "user").put("content", msgContent)))
                val headers = mutableMapOf("Authorization" to "Bearer ${config.apiKey}")
                if (config.provider == "openrouter") {
                    headers["HTTP-Referer"] = "https://github.com/abhisalvi452/pdf-to-text-document"
                    headers["X-Title"] = "PDF TO TEXT DOCUMENT"
                }
                val resp = httpPost("$base/chat/completions", body.toString(), headers)
                val json = JSONObject(resp)
                val text = json.getJSONArray("choices")
                    .getJSONObject(0)
                    .getJSONObject("message")
                    .getString("content")
                Result.success(text.trim())
            }
        } catch (e: Exception) {
            Result.failure(Exception(friendlyError(e)))
        }
    }

    private fun stripCodeFences(s: String): String {
        val trimmed = s.trim()
        if (trimmed.startsWith("```")) {
            val firstNl = trimmed.indexOf('
')
            val withoutOpen = if (firstNl >= 0) trimmed.substring(firstNl + 1) else trimmed
            return withoutOpen.removeSuffix("```").trim()
        }
        return trimmed
    }

    private fun friendlyError(e: Exception): String {
        val msg = e.message ?: "अज्ञात त्रुटि"
        return when {
            msg.contains("429") -> "Rate limit (429): कृपया थोड़ा रुकें या दूसरा free model चुनें।"
            msg.contains("401") || msg.contains("403") -> "API Key गलत या अमान्य है।"
            msg.contains("Unable to resolve host", true) -> "इंटरनेट कनेक्शन नहीं है। ऑफ़लाइन मोड काम करता रहेगा।"
            else -> "AI त्रुटि: $msg"
        }
    }

    private fun httpGet(urlStr: String, headers: Map<String, String>): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 20000
            readTimeout = 30000
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        return readConnection(conn)
    }

    private fun httpPost(urlStr: String, body: String, headers: Map<String, String>): String {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = 25000
            readTimeout = 60000
            setRequestProperty("Content-Type", "application/json; charset=UTF-8")
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
        return readConnection(conn)
    }

    private fun readConnection(conn: HttpURLConnection): String {
        val code = conn.responseCode
        val stream = if (code in 200..299) conn.inputStream else conn.errorStream
        val text = if (stream != null) {
            BufferedReader(InputStreamReader(stream, Charsets.UTF_8)).use { it.readText() }
        } else ""
        conn.disconnect()
        if (code !in 200..299) {
            throw IllegalStateException("HTTP $code: ${text.take(240)}")
        }
        return text
    }
}
