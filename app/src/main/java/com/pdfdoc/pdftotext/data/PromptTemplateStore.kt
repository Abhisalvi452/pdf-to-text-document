package com.pdfdoc.pdftotext.data

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

data class PromptTemplate(
    val id: String,
    val name: String,
    val prompt: String,
    val isBuiltIn: Boolean = false
)

class PromptTemplateStore(context: Context) {
    private val prefs = context.getSharedPreferences("ai_prompt_templates", Context.MODE_PRIVATE)

    private val customKey = "custom_templates"
    private val lastTemplateIdKey = "last_template_id"
    private val sendImageKey = "send_image_if_vision"
    private val quizPromptKey = "quiz_bot_json_prompt"

    fun getBuiltInTemplates(): List<PromptTemplate> = BUILT_IN_TEMPLATES

    fun getCustomTemplates(): List<PromptTemplate> {
        val raw = prefs.getString(customKey, "[]") ?: "[]"
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = obj.optString("id", "").trim()
                val name = obj.optString("name", "").trim()
                val prompt = obj.optString("prompt", "")
                if (id.isBlank() || name.isBlank() || prompt.isBlank()) null
                else PromptTemplate(id = id, name = name, prompt = prompt, isBuiltIn = false)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun getAllTemplates(): List<PromptTemplate> = getBuiltInTemplates() + getCustomTemplates()

    fun saveCustomTemplate(name: String, prompt: String, existingId: String? = null): PromptTemplate {
        val cleanName = name.trim().ifBlank { "Custom Template" }
        val cleanPrompt = prompt.trim()
        val list = getCustomTemplates().toMutableList()
        val targetId = existingId?.takeIf { id -> list.any { it.id == id } }
        val saved = if (targetId != null) {
            val updated = PromptTemplate(id = targetId, name = cleanName, prompt = cleanPrompt, isBuiltIn = false)
            val idx = list.indexOfFirst { it.id == targetId }
            list[idx] = updated
            updated
        } else {
            val newItem = PromptTemplate(
                id = "custom_${System.currentTimeMillis()}",
                name = cleanName,
                prompt = cleanPrompt,
                isBuiltIn = false
            )
            list.add(newItem)
            newItem
        }
        persistCustomTemplates(list)
        setLastSelectedTemplateId(saved.id)
        return saved
    }

    fun deleteCustomTemplate(id: String) {
        val list = getCustomTemplates().filterNot { it.id == id }
        persistCustomTemplates(list)
        if (getLastSelectedTemplateId() == id) {
            setLastSelectedTemplateId(BUILT_IN_TEMPLATES.first().id)
        }
    }

    fun getLastSelectedTemplateId(): String =
        prefs.getString(lastTemplateIdKey, BUILT_IN_TEMPLATES.first().id) ?: BUILT_IN_TEMPLATES.first().id

    fun setLastSelectedTemplateId(id: String) {
        prefs.edit().putString(lastTemplateIdKey, id).apply()
    }

    fun getSendImageIfVision(): Boolean = prefs.getBoolean(sendImageKey, true)

    fun setSendImageIfVision(enabled: Boolean) {
        prefs.edit().putBoolean(sendImageKey, enabled).apply()
    }

    fun getQuizPrompt(): String {
        val saved = prefs.getString(quizPromptKey, null)
        return if (saved.isNullOrBlank()) DEFAULT_QUIZ_PROMPT else saved
    }

    fun saveQuizPrompt(prompt: String) {
        val clean = prompt.trim()
        prefs.edit().putString(quizPromptKey, if (clean.isBlank()) DEFAULT_QUIZ_PROMPT else clean).apply()
    }

    fun resetQuizPrompt(): String {
        prefs.edit().remove(quizPromptKey).apply()
        return DEFAULT_QUIZ_PROMPT
    }

    private fun persistCustomTemplates(list: List<PromptTemplate>) {
        val arr = JSONArray()
        list.forEach { t ->
            arr.put(
                JSONObject()
                    .put("id", t.id)
                    .put("name", t.name)
                    .put("prompt", t.prompt)
            )
        }
        prefs.edit().putString(customKey, arr.toString()).apply()
    }

    companion object {
        val BUILT_IN_TEMPLATES: List<PromptTemplate> = listOf(
            PromptTemplate(
                id = "builtin_as_is_layout",
                name = "As-It-Is Page Layout",
                prompt = """
Match the uploaded PDF/image page layout strictly, as-it-is.
- Preserve every heading, subheading, paragraph order, numbering, bullet list, and exact original Hindi/English wording.
- Fix only obvious OCR typos, broken words, and spacing; DO NOT summarize, rewrite, or add new facts.
- Use # Heading for main titles and ## Subheading for section titles.
- Preserve tabular data as pipe-delimited rows: col1 | col2 | col3.
- Return ONLY the formatted page text with no intro or commentary.
""".trimIndent(),
                isBuiltIn = true
            ),
            PromptTemplate(
                id = "builtin_clean_notes",
                name = "Clean Study Notes",
                prompt = """
Convert this Hindi + English OCR text into clean, readable study notes strictly grounded in the text.
- Organize with # Main Heading and ## Subheadings.
- Turn key facts, definitions, and steps into clear • bullet points.
- Fix OCR errors and broken lines while preserving all original facts and terms.
- Represent comparisons or data lists as pipe-delimited table rows (col1 | col2 | col3).
- Return ONLY the formatted notes with no intro or commentary.
""".trimIndent(),
                isBuiltIn = true
            ),
            PromptTemplate(
                id = "builtin_table_extractor",
                name = "Table Extractor",
                prompt = """
Extract and reconstruct every table and structured row from this Hindi + English page.
- Output tables strictly as pipe-delimited rows: Header1 | Header2 | Header3 followed by each data row.
- Keep column alignment consistent across rows and fix OCR glitches in numbers/labels.
- Keep any table title as # Title or ## Subtitle above the table.
- Keep non-table footnotes/notes concisely below.
- Return ONLY the extracted formatted output with no intro or commentary.
""".trimIndent(),
                isBuiltIn = true
            ),
            PromptTemplate(
                id = "builtin_exam_qa",
                name = "Exam / Q&A Formatter",
                prompt = """
Format this Hindi + English exam paper or Q&A page cleanly.
- Put exam/section title as # Heading or ## Subheading.
- Format each question on its own numbered line (e.g., Q1. ...).
- Keep options neatly listed on separate lines (A) ..., B) ..., C) ..., D) ...).
- Keep Answer / Explanation clearly labeled if present in the source text.
- Fix OCR mistakes strictly without inventing answers or changing meaning.
- Return ONLY the formatted Q&A text with no intro or commentary.
""".trimIndent(),
                isBuiltIn = true
            )
        )

        val DEFAULT_QUIZ_PROMPT: String = """
You are creating a Telegram Quiz Bot JSON file from this Hindi + English document.
Rules:
- Topic ke hisaab se khud best `category`, `subject` aur `folder_path` decide karo.
- Sirf PURE valid JSON do (koi extra text, comment, markdown fence ya trailing comma nahi).
- `*_en` pure English aur `*_hi` pure Hindi (Devanagari) me ho.
- `negative_marking` hamesha `0` rakho.
- Telegram Poll safe lengths strictly follow karo: question max 130 chars, option max 40 chars, explanation max 90 chars.
- Never set `title` to "Untitled"; derive it from the real topic/filename as "Topic Name - Set 1".
- Every question must have sequential id ("q1", "q2", ...), exactly 4 options per language, and `correct_index` in 0..3.
- If the document already contains MCQs/answers, preserve them accurately. If it is notes/book text, extract up to 10 high-quality factual MCQs grounded strictly in the text.

Exact JSON format:
{
  "category": "Auto Category",
  "subject": "Auto Subject",
  "folder_path": "Auto Category/Auto Subject",
  "title": "Topic Name - Set 1",
  "time_limit_sec": 600,
  "negative_marking": 0,
  "questions": [
    {
      "id": "q1",
      "question_en": "Clear English question?",
      "question_hi": "शुद्ध हिंदी में वही प्रश्न?",
      "options_en": ["Option A", "Option B", "Option C", "Option D"],
      "options_hi": ["विकल्प A", "विकल्प B", "विकल्प C", "विकल्प D"],
      "correct_index": 0,
      "explanation_en": "Short English explanation.",
      "explanation_hi": "संक्षिप्त हिंदी व्याख्या।"
    }
  ]
}
""".trimIndent()
    }
}
