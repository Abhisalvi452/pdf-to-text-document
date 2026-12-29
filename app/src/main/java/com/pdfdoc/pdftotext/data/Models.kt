package com.pdfdoc.pdftotext.data

enum class OcrLanguage(val label: String) {
    ENGLISH("English"),
    HINDI("हिन्दी (Hindi)"),
    MIXED("हिन्दी + English")
}

data class PageContent(
    val pageNumber: Int,
    val imagePath: String?,
    val text: String,
    val source: String, // "TEXT" or "OCR"
    val previousText: String? = null,
    val hasEmbeddedImage: Boolean = false
)

data class RecentFile(
    val uriString: String,
    val name: String,
    val language: String,
    val timestamp: Long
)

data class DoubtWord(
    val word: String,
    val startIndex: Int,
    val endIndex: Int,
    val suggestions: List<String>
)

data class ProcessingProgress(
    val currentPage: Int,
    val totalPages: Int,
    val statusText: String
)

sealed class PdfLoadError(val message: String) {
    data object PasswordRequired : PdfLoadError("यह PDF पासवर्ड से लॉक है। कृपया पासवर्ड डालें।")
    data object WrongPassword : PdfLoadError("गलत पासवर्ड। कृपया दोबारा कोशिश करें।")
    data object CorruptPdf : PdfLoadError("यह PDF फ़ाइल खराब (corrupt) है या खुल नहीं रही।")
    data object NoTextFound : PdfLoadError("इस PDF में कोई पढ़ने लायक टेक्स्ट नहीं मिला।")
    data class TooLarge(val pages: Int) : PdfLoadError("PDF बहुत बड़ी है ($pages पेज)। केवल पहले 150 पेज प्रोसेस होंगे।")
    data class Generic(val detail: String) : PdfLoadError(detail)
}
