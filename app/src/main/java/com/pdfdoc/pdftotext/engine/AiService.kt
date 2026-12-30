package com.pdfdoc.pdftotext.engine

import android.util.Base64
import com.pdfdoc.pdftotext.data.AiAnalysisResult
import com.pdfdoc.pdftotext.data.AiConfig
import com.pdfdoc.pdftotext.data.AiFormatResponse
import com.pdfdoc.pdftotext.data.PageContent
import com.pdfdoc.pdftotext.data.PromptTemplateStore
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

    private val VISION_KEYWORDS = listOf(
        "vision", "-vl", "/vl", "vl-", "llava", "pixtral", "gpt-4o", "gpt-4.1",
        "gpt-4-turbo", "claude-3", "claude-4", "gemini", "gemma-3", "internvl",
        "maverick", "scout", "4v", "omni", "multimodal"
    )

    fun isVisionModel(provider: String, model: String): Boolean {
        val m = model.trim().lowercase()
        if (m.isBlank()) return provider == "gemini"
        if (provider == "gemini") {
            return m.contains("gemini") &&
                !m.contains("embedding") &&
                !m.contains("imagen") &&
                !m.contains("aqa")
        }
        return VISION_KEYWORDS.any { m.contains(it) }
    }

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
                            isVisionModel("openrouter", it) -> 0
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
        imagePath: String?,
        customPrompt: String,
        sendImageIfVision: Boolean = true
    ): Result<AiFormatResponse> = withContext(Dispatchers.IO) {
        if (config.apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("कृपया Settings में AI API Key सेट करें।"))
        }
        val chosenModel = resolveModel(config)
            ?: return@withContext Result.failure(Exception("कोई working model नहीं मिला। Settings में manual model ID डालें।"))

        val shouldSendImage = sendImageIfVision &&
            !imagePath.isNullOrBlank() &&
            isVisionModel(config.provider, chosenModel)

        val effectiveImagePath = if (shouldSendImage) imagePath else null
        val userInstruction = customPrompt.trim().ifBlank {
            PromptTemplateStore.BUILT_IN_TEMPLATES.first().prompt
        }

        val inputLabel = if (effectiveImagePath != null) {
            "OCR TEXT (paired with attached page image):"
        } else {
            "STRUCTURED OCR LAYOUT TEXT (extracted offline via ML Kit bounding boxes; lines preserved and table rows separated by ' | '):"
        }

        val fullPrompt = buildString {
            appendLine(userInstruction)
            appendLine()
            appendLine(inputLabel)
            appendLine(rawText)
        }

        val rawRes = callAi(config, chosenModel, fullPrompt, effectiveImagePath)
        if (rawRes.isFailure) {
            Result.failure(rawRes.exceptionOrNull()!!)
        } else {
            val (text, usedImg) = rawRes.getOrThrow()
            Result.success(AiFormatResponse(text = text, usedImage = usedImg, usedModel = chosenModel))
        }
    }

    suspend fun analyzeAndBuildQuiz(
        config: AiConfig,
        pages: List<PageContent>,
        sourceTitle: String,
        customQuizPrompt: String = PromptTemplateStore.DEFAULT_QUIZ_PROMPT
    ): Result<AiAnalysisResult> = withContext(Dispatchers.IO) {
        if (config.apiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("कृपया Settings में AI API Key सेट करें।"))
        }
        val chosenModel = resolveModel(config)
            ?: return@withContext Result.failure(Exception("कोई working model नहीं मिला। Settings में manual model ID डालें।"))

        val combined = buildString {
            pages.forEach { p ->
                appendLine("=== PAGE ${p.pageNumber} ===")
                appendLine(p.text.take(3500))
                appendLine()
            }
        }.take(24000)

        val cleanedSourceTitle = cleanTopicName(sourceTitle).ifBlank {
            extractFirstHeading(pages).ifBlank { "Document Quiz" }
        }

        val basePrompt = customQuizPrompt.trim().ifBlank { PromptTemplateStore.DEFAULT_QUIZ_PROMPT }
        val prompt = """
$basePrompt

Source filename / topic hint: $cleanedSourceTitle
Remember: NEVER output "Untitled" as title. Use "$cleanedSourceTitle - Set 1" (or a better real topic name ending in " - Set 1").

DOCUMENT TEXT:
$combined
""".trimIndent()

        val rawRes = callAi(config, chosenModel, prompt, null)
        if (rawRes.isFailure) return@withContext Result.failure(rawRes.exceptionOrNull()!!)

        return@withContext try {
            val normalizedObj = normalizeQuizJsonObject(
                rawJson = rawRes.getOrThrow().first,
                fallbackFilename = sourceTitle,
                firstHeading = extractFirstHeading(pages)
            )
            val qArr = normalizedObj.optJSONArray("questions") ?: JSONArray()
            val title = normalizedObj.optString("title", "$cleanedSourceTitle - Set 1")
            val category = normalizedObj.optString("category", "General")
            val subject = normalizedObj.optString("subject", "Mixed")
            val folderPath = normalizedObj.optString("folder_path", "$category/$subject")
            Result.success(
                AiAnalysisResult(
                    isQuizDocument = qArr.length() > 0,
                    documentType = if (qArr.length() > 0) "QUIZ_BOT_JSON" else "GENERAL",
                    summary = "$category / $subject • $title (${qArr.length()} Qs)",
                    totalQuestions = qArr.length(),
                    quizJson = normalizedObj.toString(2),
                    title = title,
                    category = category,
                    subject = subject,
                    folderPath = folderPath
                )
            )
        } catch (_: Exception) {
            Result.failure(Exception("AI ने सही JSON नहीं दिया। कृपया दूसरा model चुनकर दोबारा कोशिश करें।"))
        }
    }

    fun normalizeQuizJson(
        rawJson: String,
        fallbackFilename: String,
        firstHeading: String = ""
    ): String {
        return normalizeQuizJsonObject(rawJson, fallbackFilename, firstHeading).toString(2)
    }

    private fun normalizeQuizJsonObject(
        rawJson: String,
        fallbackFilename: String,
        firstHeading: String
    ): JSONObject {
        val cleaned = extractJsonObjectString(stripCodeFences(rawJson))
            .replace(Regex(",\\s*([}\\]])"), "$1")
        val src = JSONObject(cleaned)

        val derivedTopic = cleanTopicName(fallbackFilename)
            .ifBlank { cleanTopicName(firstHeading) }
            .ifBlank { "Study Quiz" }

        val rawTitle = src.optString("title", "").trim()
        val isUntitled = rawTitle.isBlank() ||
            rawTitle.equals("untitled", ignoreCase = true) ||
            rawTitle.startsWith("untitled", ignoreCase = true) ||
            rawTitle.equals("topic name - set 1", ignoreCase = true)
        val finalTitle = if (isUntitled) {
            val base = truncateChars(derivedTopic, 60).trim()
            if (base.contains("Set ", ignoreCase = true)) base else "$base - Set 1"
        } else {
            rawTitle
        }

        val rawCategory = src.optString("category", "").trim()
        val category = if (rawCategory.isBlank() || rawCategory.equals("Auto Category", true)) "General" else rawCategory

        val rawSubject = src.optString("subject", "").trim()
        val subject = if (rawSubject.isBlank() || rawSubject.equals("Auto Subject", true)) {
            truncateChars(derivedTopic, 40).ifBlank { "Mixed" }
        } else rawSubject

        val rawFolder = src.optString("folder_path", "").trim()
        val folderPath = if (rawFolder.isBlank() || rawFolder.contains("Auto Category", true) || rawFolder.contains("Auto Subject", true)) {
            "$category/$subject"
        } else rawFolder

        val rawTime = src.optInt("time_limit_sec", 600)
        val timeLimitSec = if (rawTime > 0) rawTime else 600

        val srcQuestions = src.optJSONArray("questions") ?: JSONArray()
        val normalizedQuestions = JSONArray()
        for (i in 0 until srcQuestions.length()) {
            val q = srcQuestions.optJSONObject(i) ?: continue

            val rawQEn = q.optString("question_en", "").ifBlank { q.optString("question", "") }.trim()
            val rawQHi = q.optString("question_hi", "").ifBlank { rawQEn }.trim()
            val qEn = truncateChars(rawQEn.ifBlank { rawQHi }, 130)
            val qHi = truncateChars(rawQHi.ifBlank { qEn }, 130)
            if (qEn.isBlank() && qHi.isBlank()) continue

            val optEnList = readStringList(q.optJSONArray("options_en")).ifEmpty {
                readStringList(q.optJSONArray("options"))
            }
            val optHiList = readStringList(q.optJSONArray("options_hi")).ifEmpty { optEnList }

            val normOptEn = JSONArray()
            val normOptHi = JSONArray()
            for (o in 0 until 4) {
                val enVal = optEnList.getOrNull(o)?.trim().orEmpty()
                    .ifBlank { optHiList.getOrNull(o)?.trim().orEmpty() }
                    .ifBlank { "Option ${('A' + o)}" }
                val hiVal = optHiList.getOrNull(o)?.trim().orEmpty()
                    .ifBlank { enVal }
                    .ifBlank { "विकल्प ${('A' + o)}" }
                normOptEn.put(truncateChars(enVal, 40))
                normOptHi.put(truncateChars(hiVal, 40))
            }

            val rawCorrect = q.optInt("correct_index", 0)
            val correctIndex = rawCorrect.coerceIn(0, 3)

            val rawExpEn = q.optString("explanation_en", "").ifBlank { q.optString("explanation", "") }.trim()
            val rawExpHi = q.optString("explanation_hi", "").ifBlank { rawExpEn }.trim()

            normalizedQuestions.put(
                JSONObject()
                    .put("id", "q${normalizedQuestions.length() + 1}")
                    .put("question_en", qEn)
                    .put("question_hi", qHi)
                    .put("options_en", normOptEn)
                    .put("options_hi", normOptHi)
                    .put("correct_index", correctIndex)
                    .put("explanation_en", truncateChars(rawExpEn.ifBlank { "Refer to the source text." }, 90))
                    .put("explanation_hi", truncateChars(rawExpHi.ifBlank { "मूल पाठ देखें।" }, 90))
            )
        }

        return JSONObject()
            .put("category", category)
            .put("subject", subject)
            .put("folder_path", folderPath)
            .put("title", finalTitle)
            .put("time_limit_sec", timeLimitSec)
            .put("negative_marking", 0)
            .put("questions", normalizedQuestions)
    }

    private fun readStringList(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return (0 until arr.length()).map { arr.optString(it, "") }
    }

    private fun truncateChars(value: String, maxLen: Int): String {
        val clean = value.replace(Regex("\\s+"), " ").trim()
        if (clean.length <= maxLen) return clean
        return clean.take((maxLen - 1).coerceAtLeast(1)).trimEnd() + "…"
    }

    private fun cleanTopicName(raw: String): String {
        val cleaned = raw
            .substringBeforeLast('.')
            .replace(Regex("[_\\-]+"), " ")
            .replace(Regex("^#+\\s*"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
        if (cleaned.isBlank() ||
            cleaned.equals("untitled", true) ||
            cleaned.equals("document", true) ||
            cleaned.startsWith("Images ", true)
        ) {
            return ""
        }
        return cleaned
    }

    private fun extractFirstHeading(pages: List<PageContent>): String {
        for (page in pages) {
            for (line in page.text.lines()) {
                val trimmed = line.trim().removePrefix("#").removePrefix("#").trim()
                if (trimmed.length in 3..80 && !trimmed.contains(" | ")) {
                    return trimmed
                }
            }
        }
        return ""
    }

    private fun extractJsonObjectString(text: String): String {
        val firstBrace = text.indexOf('{')
        val lastBrace = text.lastIndexOf('}')
        return if (firstBrace >= 0 && lastBrace > firstBrace) {
            text.substring(firstBrace, lastBrace + 1)
        } else {
            text
        }
    }

    private suspend fun resolveModel(config: AiConfig): String? {
        val manual = config.model.trim()
        if (manual.isNotBlank() && !manual.equals("auto", ignoreCase = true)) return manual
        return if (config.provider == "gemini") {
            "gemini-2.0-flash"
        } else {
            fetchModels(config).getOrNull().orEmpty().firstOrNull()
        }
    }

    private suspend fun callAi(
        config: AiConfig,
        chosenModel: String,
        prompt: String,
        imagePath: String?
    ): Result<Pair<String, Boolean>> {
        val base = config.effectiveBaseUrl()

        return try {
            val base64Img = if (!imagePath.isNullOrBlank() && isVisionModel(config.provider, chosenModel)) {
                val f = File(imagePath)
                if (f.exists() && f.length() < 2_500_000L) {
                    Base64.encodeToString(f.readBytes(), Base64.NO_WRAP)
                } else null
            } else null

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
                Result.success(text.trim() to (base64Img != null))
            } else {
                val msgContent: Any = if (base64Img != null) {
                    JSONArray()
                        .put(JSONObject().put("type", "text").put("text", prompt))
                        .put(
                            JSONObject()
                                .put("type", "image_url")
                                .put("image_url", JSONObject().put("url", "data:image/jpeg;base64,$base64Img"))
                        )
                } else {
                    prompt
                }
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
                Result.success(text.trim() to (base64Img != null))
            }
        } catch (e: Exception) {
            Result.failure(Exception(friendlyError(e)))
        }
    }

    private fun stripCodeFences(s: String): String {
        val trimmed = s.trim()
        if (trimmed.startsWith("```")) {
            val firstNl = trimmed.indexOf('\n')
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
