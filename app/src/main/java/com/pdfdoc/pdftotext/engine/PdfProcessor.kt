package com.pdfdoc.pdftotext.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.pdfdoc.pdftotext.data.OcrLanguage
import com.pdfdoc.pdftotext.data.PageContent
import com.pdfdoc.pdftotext.data.PdfLoadError
import com.pdfdoc.pdftotext.data.ProcessingProgress
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.math.min

class PdfProcessor(private val context: Context) {

    private val latinRecognizer by lazy {
        TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
    }
    private val devanagariRecognizer by lazy {
        TextRecognition.getClient(DevanagariTextRecognizerOptions.Builder().build())
    }

    sealed class ProcessResult {
        data class Success(val pages: List<PageContent>, val warning: String? = null) : ProcessResult()
        data class Failure(val error: PdfLoadError) : ProcessResult()
    }

    suspend fun processPdf(
        uri: Uri,
        language: OcrLanguage,
        password: String? = null,
        maxPages: Int = 150,
        onProgress: (ProcessingProgress) -> Unit
    ): ProcessResult = withContext(Dispatchers.IO) {
        val tempPdf = File(context.cacheDir, "current_input.pdf")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempPdf).use { output -> input.copyTo(output) }
            } ?: return@withContext ProcessResult.Failure(PdfLoadError.CorruptPdf)
        } catch (e: Exception) {
            return@withContext ProcessResult.Failure(
                PdfLoadError.Generic("PDF पढ़ी नहीं जा सकी: ${e.localizedMessage ?: "अज्ञात त्रुटि"}")
            )
        }

        val pagesDir = File(context.cacheDir, "pages").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }

        var pdDoc: PDDocument? = null
        var pfd: ParcelFileDescriptor? = null
        var renderer: PdfRenderer? = null

        try {
            val doc: PDDocument = try {
                if (password.isNullOrEmpty()) PDDocument.load(tempPdf)
                else PDDocument.load(tempPdf, password)
            } catch (e: InvalidPasswordException) {
                return@withContext ProcessResult.Failure(
                    if (password.isNullOrEmpty()) PdfLoadError.PasswordRequired
                    else PdfLoadError.WrongPassword
                )
            } catch (e: Exception) {
                return@withContext ProcessResult.Failure(PdfLoadError.CorruptPdf)
            }
            pdDoc = doc

            val totalInPdf = doc.numberOfPages
            if (totalInPdf <= 0) {
                return@withContext ProcessResult.Failure(PdfLoadError.CorruptPdf)
            }

            val warning = if (totalInPdf > maxPages) {
                "PDF बहुत बड़ी है ($totalInPdf पेज)। ऐप को हैंग होने से बचाने के लिए पहले $maxPages पेज प्रोसेस किए गए।"
            } else null

            val pagesToProcess = min(totalInPdf, maxPages)

            // If unlocked with password, save decrypted temp copy for Android PdfRenderer
            val renderFile = if (!password.isNullOrEmpty()) {
                val dec = File(context.cacheDir, "current_decrypted.pdf")
                doc.setAllSecurityToBeRemoved(true)
                doc.save(dec)
                dec
            } else tempPdf

            pfd = ParcelFileDescriptor.open(renderFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)

            val stripper = PDFTextStripper()
            val results = mutableListOf<PageContent>()

            for (i in 0 until pagesToProcess) {
                val pageNum = i + 1
                onProgress(ProcessingProgress(pageNum, pagesToProcess, "पेज $pageNum/$pagesToProcess पढ़ रहे हैं..."))

                // 1) Try direct embedded text extraction first (fast & lossless for text PDFs)
                stripper.startPage = pageNum
                stripper.endPage = pageNum
                val extractedRaw = try {
                    stripper.getText(doc).trim()
                } catch (_: Exception) {
                    ""
                }

                // 2) Render page bitmap for preview + offline OCR when page is scanned/image
                val bitmap = renderPageBitmap(renderer, i, maxWidth = 1400)
                val thumbFile = File(pagesDir, "page_$pageNum.jpg")
                FileOutputStream(thumbFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 78, fos)
                }

                val isLikelyTextPage = extractedRaw.replace("\\s+".toRegex(), "").length >= 25
                val pageContent = if (isLikelyTextPage) {
                    val hasImg = try {
                        doc.getPage(i).resources.xObjectNames.any {
                            doc.getPage(i).resources.isImageXObject(it)
                        }
                    } catch (_: Exception) {
                        false
                    }
                    PageContent(
                        pageNumber = pageNum,
                        imagePath = thumbFile.absolutePath,
                        text = normalizeLayout(extractedRaw),
                        source = "TEXT",
                        hasEmbeddedImage = hasImg
                    )
                } else {
                    onProgress(ProcessingProgress(pageNum, pagesToProcess, "पेज $pageNum/$pagesToProcess ऑफ़लाइन OCR चल रहा है..."))
                    val ocrText = runOfflineOcr(bitmap, language)
                    PageContent(
                        pageNumber = pageNum,
                        imagePath = thumbFile.absolutePath,
                        text = normalizeLayout(ocrText),
                        source = "OCR",
                        hasEmbeddedImage = true
                    )
                }

                bitmap.recycle()
                results.add(pageContent)
            }

            if (results.all { it.text.isBlank() }) {
                return@withContext ProcessResult.Failure(PdfLoadError.NoTextFound)
            }

            ProcessResult.Success(results, warning)
        } catch (e: OutOfMemoryError) {
            ProcessResult.Failure(PdfLoadError.Generic("मेमोरी कम पड़ गई। कृपया छोटी PDF या कम पेज चुनें।"))
        } catch (e: Exception) {
            ProcessResult.Failure(PdfLoadError.Generic("प्रोसेसिंग में त्रुटि: ${e.localizedMessage ?: "अज्ञात"}"))
        } finally {
            try { renderer?.close() } catch (_: Exception) {}
            try { pfd?.close() } catch (_: Exception) {}
            try { pdDoc?.close() } catch (_: Exception) {}
        }
    }

    suspend fun reOcrPage(imagePath: String, language: OcrLanguage): String = withContext(Dispatchers.IO) {
        val file = File(imagePath)
        if (!file.exists()) return@withContext ""
        val bitmap = android.graphics.BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext ""
        val text = runOfflineOcr(bitmap, language)
        bitmap.recycle()
        normalizeLayout(text)
    }

    private fun renderPageBitmap(renderer: PdfRenderer, index: Int, maxWidth: Int): Bitmap {
        val page = renderer.openPage(index)
        val scale = (maxWidth.toFloat() / page.width.toFloat()).coerceIn(1.0f, 2.2f)
        val w = (page.width * scale).toInt().coerceAtLeast(1)
        val h = (page.height * scale).toInt().coerceAtLeast(1)
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
        page.close()
        return bitmap
    }

    private suspend fun runOfflineOcr(bitmap: Bitmap, language: OcrLanguage): String {
        val image = InputImage.fromBitmap(bitmap, 0)
        return when (language) {
            OcrLanguage.ENGLISH -> recognizeWith(latinRecognizer, image)
            OcrLanguage.HINDI -> recognizeWith(devanagariRecognizer, image)
            OcrLanguage.MIXED -> {
                val deva = recognizeWith(devanagariRecognizer, image)
                val latin = recognizeWith(latinRecognizer, image)
                mergeHindiEnglish(deva, latin)
            }
        }
    }

    private suspend fun recognizeWith(
        recognizer: com.google.mlkit.vision.text.TextRecognizer,
        image: InputImage
    ): String = suspendCancellableCoroutine { cont ->
        recognizer.process(image)
            .addOnSuccessListener { result ->
                val sb = StringBuilder()
                result.textBlocks.forEach { block ->
                    sb.append(block.text.trim()).append("\n\n")
                }
                if (cont.isActive) cont.resume(sb.toString().trim())
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume("")
            }
    }

    private fun mergeHindiEnglish(deva: String, latin: String): String {
        // Devanagari recognizer already captures English words in mixed lines well.
        // If Devanagari result is sparse compared to Latin, prefer Latin.
        val devaChars = deva.count { it in '\u0900'..'\u097F' }
        return if (devaChars < 5 && latin.length > deva.length) latin else deva.ifBlank { latin }
    }

    private fun normalizeLayout(raw: String): String {
        return raw.replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(Regex("[ \t]{3,}"), " | ") // Simple table column preservation
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }
}
