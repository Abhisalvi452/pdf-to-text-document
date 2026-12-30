package com.pdfdoc.pdftotext.engine

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import androidx.core.content.FileProvider
import com.pdfdoc.pdftotext.data.PageContent
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

object DocumentExporter {

    private fun exportDir(context: Context): File =
        File(context.cacheDir, "exports").apply { mkdirs() }

    fun exportTxt(context: Context, baseName: String, pages: List<PageContent>): File {
        val out = File(exportDir(context), "$baseName.txt")
        val content = buildString {
            pages.forEachIndexed { idx, p ->
                if (idx > 0) append("\n\n")
                append(p.text.trim())
                append("\n\n— ${p.pageNumber} —")
            }
        }
        out.writeText(content, Charsets.UTF_8)
        return out
    }

    fun exportJson(
        context: Context,
        baseName: String,
        pages: List<PageContent>,
        analysisSummary: String = ""
    ): File {
        val out = File(exportDir(context), "$baseName.json")
        val arr = JSONArray()
        pages.forEach { p ->
            val tables = JSONArray()
            p.text.lines()
                .filter { it.contains(" | ") }
                .forEach { row ->
                    val cells = JSONArray()
                    row.split(" | ").forEach { cells.put(it.trim()) }
                    tables.put(cells)
                }
            arr.put(
                JSONObject()
                    .put("page", p.pageNumber)
                    .put("source", p.source)
                    .put("text", p.text)
                    .put("table_rows", tables)
            )
        }
        val root = JSONObject()
            .put("title", baseName)
            .put("total_pages", pages.size)
            .put("analysis_summary", analysisSummary)
            .put("pages", arr)
        out.writeText(root.toString(2), Charsets.UTF_8)
        return out
    }

    fun exportQuizJson(context: Context, baseName: String, quizJson: String): File {
        val out = File(exportDir(context), "${baseName}_quiz.json")
        val normalized = try {
            AiService.normalizeQuizJson(quizJson, baseName)
        } catch (_: Exception) {
            JSONObject(quizJson).toString(2)
        }
        out.writeText(normalized, Charsets.UTF_8)
        return out
    }

    fun exportReadablePdf(context: Context, baseName: String, pages: List<PageContent>): File {
        val out = File(exportDir(context), "$baseName.pdf")
        val pdf = PdfDocument()
        val pageWidth = 595
        val pageHeight = 842
        val margin = 44f
        val contentWidth = (pageWidth - margin * 2).toInt()

        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 11.5f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = 10f
            textAlign = Paint.Align.CENTER
        }

        pages.forEachIndexed { idx, page ->
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, idx + 1).create()
            val pdfPage = pdf.startPage(info)
            val canvas = pdfPage.canvas
            canvas.drawColor(Color.WHITE)

            val safeText = page.text.ifBlank { " " }
            val layout = StaticLayout.Builder
                .obtain(safeText, 0, safeText.length, textPaint, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(2f, 1.35f)
                .build()

            canvas.save()
            canvas.translate(margin, margin)
            layout.draw(canvas)
            canvas.restore()

            canvas.drawText("${page.pageNumber}", pageWidth / 2f, pageHeight - 24f, footerPaint)
            pdf.finishPage(pdfPage)
        }

        FileOutputStream(out).use { pdf.writeTo(it) }
        pdf.close()
        return out
    }

    fun exportJpgPages(context: Context, baseName: String, pages: List<PageContent>): List<File> {
        val pageWidth = 1080
        val pageHeight = 1528
        val margin = 72f
        val contentWidth = (pageWidth - margin * 2).toInt()
        val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.BLACK
            textSize = 26f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.DKGRAY
            textSize = 22f
            textAlign = Paint.Align.CENTER
        }

        return pages.map { page ->
            val bmp = Bitmap.createBitmap(pageWidth, pageHeight, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(Color.WHITE)

            val safeText = page.text.ifBlank { " " }
            val layout = StaticLayout.Builder
                .obtain(safeText, 0, safeText.length, textPaint, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(4f, 1.38f)
                .build()
            canvas.save()
            canvas.translate(margin, margin)
            layout.draw(canvas)
            canvas.restore()
            canvas.drawText("${page.pageNumber}", pageWidth / 2f, pageHeight - 40f, footerPaint)

            val out = File(exportDir(context), "${baseName}_page_${page.pageNumber}.jpg")
            FileOutputStream(out).use { fos ->
                bmp.compress(Bitmap.CompressFormat.JPEG, 92, fos)
            }
            bmp.recycle()
            out
        }
    }

    fun exportDocx(context: Context, baseName: String, pages: List<PageContent>): File {
        val out = File(exportDir(context), "$baseName.docx")
        val bodyXml = buildString {
            pages.forEachIndexed { pIdx, page ->
                val lines = page.text.split("\n")
                var inTable = false
                for (raw in lines) {
                    val line = raw.trim()
                    if (line.contains(" | ")) {
                        if (!inTable) {
                            append("<w:tbl><w:tblPr><w:tblBorders>")
                            append("<w:top w:val=\"single\" w:sz=\"4\" w:color=\"888888\"/>")
                            append("<w:left w:val=\"single\" w:sz=\"4\" w:color=\"888888\"/>")
                            append("<w:bottom w:val=\"single\" w:sz=\"4\" w:color=\"888888\"/>")
                            append("<w:right w:val=\"single\" w:sz=\"4\" w:color=\"888888\"/>")
                            append("<w:insideH w:val=\"single\" w:sz=\"4\" w:color=\"CCCCCC\"/>")
                            append("<w:insideV w:val=\"single\" w:sz=\"4\" w:color=\"CCCCCC\"/>")
                            append("</w:tblBorders></w:tblPr>")
                            inTable = true
                        }
                        val cells = line.split(" | ").map { it.trim() }
                        append(xmlTableRow(cells))
                        continue
                    } else if (inTable) {
                        append("</w:tbl>")
                        inTable = false
                    }

                    if (line.isEmpty()) {
                        append("<w:p/>")
                    } else {
                        when {
                            line.startsWith("# ") ->
                                append(xmlParagraph(line.removePrefix("# "), bold = true, sizeHalfPt = 32))
                            line.startsWith("## ") ->
                                append(xmlParagraph(line.removePrefix("## "), bold = true, sizeHalfPt = 28))
                            line.startsWith("• ") || line.startsWith("- ") ->
                                append(xmlParagraph("• " + line.substring(2), bold = false, sizeHalfPt = 22))
                            else ->
                                append(xmlParagraph(line, bold = false, sizeHalfPt = 22))
                        }
                    }
                }
                if (inTable) append("</w:tbl>")
                append(xmlParagraph("${page.pageNumber}", bold = false, sizeHalfPt = 18, centered = true))
                if (pIdx < pages.lastIndex) {
                    append("<w:p><w:r><w:br w:type=\"page\"/></w:r></w:p>")
                }
            }
        }

        val documentXml = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<w:document xmlns:w="http://schemas.openxmlformats.org/wordprocessingml/2006/main">
  <w:body>
    $bodyXml
    <w:sectPr/>
  </w:body>
</w:document>"""

        val contentTypes = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types">
  <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
  <Default Extension="xml" ContentType="application/xml"/>
  <Override PartName="/word/document.xml" ContentType="application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml"/>
</Types>"""

        val rels = """<?xml version="1.0" encoding="UTF-8" standalone="yes"?>
<Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships">
  <Relationship Id="rId1" Type="http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument" Target="word/document.xml"/>
</Relationships>"""

        ZipOutputStream(FileOutputStream(out)).use { zip ->
            zip.putNextEntry(ZipEntry("[Content_Types].xml"))
            zip.write(contentTypes.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("_rels/.rels"))
            zip.write(rels.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("word/document.xml"))
            zip.write(documentXml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        return out
    }

    private fun xmlEscape(s: String): String = s
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
        .replace("'", "&apos;")

    private fun xmlParagraph(
        text: String,
        bold: Boolean,
        sizeHalfPt: Int,
        centered: Boolean = false
    ): String {
        val align = if (centered) "<w:jc w:val=\"center\"/>" else ""
        val boldTag = if (bold) "<w:b/>" else ""
        return "<w:p><w:pPr>$align</w:pPr><w:r><w:rPr>$boldTag<w:sz w:val=\"$sizeHalfPt\"/></w:rPr><w:t xml:space=\"preserve\">${xmlEscape(text)}</w:t></w:r></w:p>"
    }

    private fun xmlTableRow(cells: List<String>): String {
        val cellXml = cells.joinToString("") {
            "<w:tc><w:p><w:r><w:t xml:space=\"preserve\">${xmlEscape(it)}</w:t></w:r></w:p></w:tc>"
        }
        return "<w:tr>$cellXml</w:tr>"
    }

    fun saveToDownloads(context: Context, sourceFile: File, mimeType: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, sourceFile.name)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                    ?: return false
                context.contentResolver.openOutputStream(uri)?.use { os ->
                    sourceFile.inputStream().use { it.copyTo(os) }
                }
                true
            } else {
                @Suppress("DEPRECATION")
                val dest = File(
                    Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                    sourceFile.name
                )
                sourceFile.copyTo(dest, overwrite = true)
                true
            }
        } catch (_: Exception) {
            false
        }
    }

    fun shareFile(context: Context, file: File, mimeType: String) {
        val uri: Uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "फ़ाइल शेयर करें (WhatsApp / Telegram)"))
    }
}
