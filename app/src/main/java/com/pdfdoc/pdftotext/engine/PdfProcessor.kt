package com.pdfdoc.pdftotext.engine

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.devanagari.DevanagariTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.pdfdoc.pdftotext.data.OcrLanguage
import com.pdfdoc.pdftotext.data.PageContent
import com.pdfdoc.pdftotext.data.PageThumb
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
import kotlin.math.abs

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

    sealed class PreviewResult {
        data class Success(val thumbs: List<PageThumb>, val totalPages: Int) : PreviewResult()
        data class Failure(val error: PdfLoadError) : PreviewResult()
    }

    suspend fun generateThumbnails(
        uri: Uri,
        password: String? = null,
        maxPreviewPages: Int = 150
    ): PreviewResult = withContext(Dispatchers.IO) {
        val tempPdf = File(context.cacheDir, "current_input.pdf")
        try {
            context.contentResolver.openInputStream(uri)?.use { input ->
                FileOutputStream(tempPdf).use { output -> input.copyTo(output) }
            } ?: return@withContext PreviewResult.Failure(PdfLoadError.CorruptPdf)
        } catch (e: Exception) {
            return@withContext PreviewResult.Failure(
                PdfLoadError.Generic("PDF पढ़ी नहीं जा सकी: ${e.localizedMessage ?: "अज्ञात"}")
            )
        }

        val thumbDir = File(context.cacheDir, "thumbs").apply {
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
            } catch (_: InvalidPasswordException) {
                return@withContext PreviewResult.Failure(
                    if (password.isNullOrEmpty()) PdfLoadError.PasswordRequired
                    else PdfLoadError.WrongPassword
                )
            } catch (_: Exception) {
                return@withContext PreviewResult.Failure(PdfLoadError.CorruptPdf)
            }
            pdDoc = doc

            val total = doc.numberOfPages
            if (total <= 0) return@withContext PreviewResult.Failure(PdfLoadError.CorruptPdf)

            val renderFile = if (!password.isNullOrEmpty()) {
                val dec = File(context.cacheDir, "current_decrypted.pdf")
                doc.setAllSecurityToBeRemoved(true)
                doc.save(dec)
                dec
            } else tempPdf

            pfd = ParcelFileDescriptor.open(renderFile, ParcelFileDescriptor.MODE_READ_ONLY)
            renderer = PdfRenderer(pfd)

            val count = total.coerceAtMost(maxPreviewPages)
            val thumbs = mutableListOf<PageThumb>()
            for (i in 0 until count) {
                val bmp = renderPageBitmap(renderer, i, maxWidth = 300)
                val out = File(thumbDir, "thumb_${i + 1}.jpg")
                FileOutputStream(out).use { fos ->
                    bmp.compress(Bitmap.CompressFormat.JPEG, 70, fos)
                }
                bmp.recycle()
                thumbs.add(PageThumb(i + 1, out.absolutePath))
            }
            PreviewResult.Success(thumbs, total)
        } catch (_: Exception) {
            PreviewResult.Failure(PdfLoadError.CorruptPdf)
        } finally {
            try { renderer?.close() } catch (_: Exception) {}
            try { pfd?.close() } catch (_: Exception) {}
            try { pdDoc?.close() } catch (_: Exception) {}
        }
    }

    suspend fun processPdf(
        uri: Uri,
        language: OcrLanguage,
        password: String? = null,
        selectedPages: List<Int>? = null,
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
            } catch (_: InvalidPasswordException) {
                return@withContext ProcessResult.Failure(
                    if (password.isNullOrEmpty()) PdfLoadError.PasswordRequired
                    else PdfLoadError.WrongPassword
                )
            } catch (_: Exception) {
                return@withContext ProcessResult.Failure(PdfLoadError.CorruptPdf)
            }
            pdDoc = doc

            val totalInPdf = doc.numberOfPages
            if (totalInPdf <= 0) {
                return@withContext ProcessResult.Failure(PdfLoadError.CorruptPdf)
            }

            val pageList = (selectedPages ?: (1..totalInPdf).toList())
                .filter { it in 1..totalInPdf }
                .distinct()
                .sorted()
                .take(maxPages)

            val warning = if (selectedPages == null && totalInPdf > maxPages) {
                "PDF बहुत बड़ी है ($totalInPdf पेज)। ऐप हैंग न हो इसलिए पहले $maxPages पेज प्रोसेस किए गए।"
            } else null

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

            pageList.forEachIndexed { idx, pageNum ->
                onProgress(
                    ProcessingProgress(idx + 1, pageList.size, "पेज $pageNum (${idx + 1}/${pageList.size}) पढ़ रहे हैं...")
                )

                stripper.startPage = pageNum
                stripper.endPage = pageNum
                val extractedRaw = try {
                    stripper.getText(doc).trim()
                } catch (_: Exception) {
                    ""
                }

                val bitmap = renderPageBitmap(renderer, pageNum - 1, maxWidth = 1400)
                val thumbFile = File(pagesDir, "page_$pageNum.jpg")
                FileOutputStream(thumbFile).use { fos ->
                    bitmap.compress(Bitmap.CompressFormat.JPEG, 78, fos)
                }

                val isLikelyTextPage = extractedRaw.replace("\\s+".toRegex(), "").length >= 25
                val pageContent = if (isLikelyTextPage) {
                    val hasImg = try {
                        doc.getPage(pageNum - 1).resources.xObjectNames.any {
                            doc.getPage(pageNum - 1).resources.isImageXObject(it)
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
                    onProgress(
                        ProcessingProgress(idx + 1, pageList.size, "पेज $pageNum (${idx + 1}/${pageList.size}) ऑफ़लाइन OCR...")
                    )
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
        } catch (_: OutOfMemoryError) {
            ProcessResult.Failure(PdfLoadError.Generic("मेमोरी कम पड़ गई। कृपया कम पेज चुनें।"))
        } catch (e: Exception) {
            ProcessResult.Failure(PdfLoadError.Generic("प्रोसेसिंग में त्रुटि: ${e.localizedMessage ?: "अज्ञात"}"))
        } finally {
            try { renderer?.close() } catch (_: Exception) {}
            try { pfd?.close() } catch (_: Exception) {}
            try { pdDoc?.close() } catch (_: Exception) {}
        }
    }

    suspend fun processImages(
        uris: List<Uri>,
        language: OcrLanguage,
        onProgress: (ProcessingProgress) -> Unit
    ): ProcessResult = withContext(Dispatchers.IO) {
        val pagesDir = File(context.cacheDir, "pages").apply {
            if (exists()) deleteRecursively()
            mkdirs()
        }
        val results = mutableListOf<PageContent>()
        uris.forEachIndexed { idx, uri ->
            val pageNum = idx + 1
            onProgress(ProcessingProgress(pageNum, uris.size, "फ़ोटो $pageNum/${uris.size} पर ऑफ़लाइन OCR..."))
            val bitmap = decodeScaledBitmap(uri, maxWidth = 1400) ?: return@forEachIndexed
            val out = File(pagesDir, "page_$pageNum.jpg")
            FileOutputStream(out).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, fos)
            }
            val ocrText = runOfflineOcr(bitmap, language)
            bitmap.recycle()
            results.add(
                PageContent(
                    pageNumber = pageNum,
                    imagePath = out.absolutePath,
                    text = normalizeLayout(ocrText),
                    source = "IMG",
                    hasEmbeddedImage = true
                )
            )
        }
        if (results.isEmpty()) {
            ProcessResult.Failure(PdfLoadError.NoTextFound)
        } else {
            ProcessResult.Success(results)
        }
    }

    suspend fun reOcrPage(imagePath: String, language: OcrLanguage): String = withContext(Dispatchers.IO) {
        val file = File(imagePath)
        if (!file.exists()) return@withContext ""
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return@withContext ""
        val text = runOfflineOcr(bitmap, language)
        bitmap.recycle()
        normalizeLayout(text)
    }

    private fun decodeScaledBitmap(uri: Uri, maxWidth: Int): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, bounds)
        }
        var sample = 1
        while (bounds.outWidth / sample > maxWidth * 2) sample *= 2
        val opts = BitmapFactory.Options().apply { inSampleSize = sample }
        return context.contentResolver.openInputStream(uri)?.use {
            BitmapFactory.decodeStream(it, null, opts)
        }
    }

    private fun renderPageBitmap(renderer: PdfRenderer, index: Int, maxWidth: Int): Bitmap {
        val page = renderer.openPage(index)
        val scale = (maxWidth.toFloat() / page.width.toFloat()).coerceIn(0.6f, 2.2f)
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
                val formatted = reconstructLinesWithTables(result)
                if (cont.isActive) cont.resume(formatted)
            }
            .addOnFailureListener {
                if (cont.isActive) cont.resume("")
            }
    }

    // Best-effort offline table reconstruction by grouping lines with similar Y coordinates
    private fun reconstructLinesWithTables(result: Text): String {
        val lines = result.textBlocks.flatMap { it.lines }
            .filter { it.boundingBox != null && it.text.isNotBlank() }
            .sortedBy { it.boundingBox!!.top }
        if (lines.isEmpty()) return ""

        val rows = mutableListOf<MutableList<Text.Line>>()
        for (line in lines) {
            val box = line.boundingBox!!
            val lastRow = rows.lastOrNull()
            val lastCenterY = lastRow?.firstOrNull()?.boundingBox?.centerY()
            val tol = (box.height() * 0.6f).coerceAtLeast(10f)
            if (lastRow != null && lastCenterY != null && abs(box.centerY() - lastCenterY) <= tol) {
                lastRow.add(line)
            } else {
                rows.add(mutableListOf(line))
            }
        }

        val sb = StringBuilder()
        for (row in rows) {
            val ordered = row.sortedBy { it.boundingBox!!.left }
            if (ordered.size >= 2) {
                sb.append(ordered.joinToString(" | ") { it.text.trim() })
            } else {
                sb.append(ordered.first().text.trim())
            }
            sb.append("\n")
        }
        return sb.toString().trim()
    }

    private fun mergeHindiEnglish(deva: String, latin: String): String {
        val devaChars = deva.count { it in '\u0900'..'\u097F' }
        return if (devaChars < 5 && latin.length > deva.length) latin else deva.ifBlank { latin }
    }

    private fun normalizeLayout(raw: String): String {
        return raw.replace("\r\n", "\n")
            .replace("\r", "\n")
            .replace(Regex("[ \t]{3,}"), " | ")
            .replace(Regex("\n{3,}"), "\n\n")
            .trim()
    }
}
