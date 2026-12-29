package com.pdfdoc.pdftotext.engine

import android.content.ContentValues
import android.content.Context
import android.content.Intent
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
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/**
 * Pure offline exporter for:
 *  - Readable Text PDF (with only page number in footer)
 *  - Word .docx (lightweight OOXML zip writer - zero bloated libs!)
 *  - Plain text .txt
 *  - Save to Downloads folder + WhatsApp/Telegram share sheet
 */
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

    fun exportReadablePdf(context: Context, baseName: String, pages: List<PageContent>): File {
        val out = File(exportDir(context), "$baseName.pdf")
        val pdf = PdfDocument()
        val pageWidth = 595 // A4 pt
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
            val docPageNum = idx + 1
            val info = PdfDocument.PageInfo.Builder(pageWidth, pageHeight, docPageNum).create()
            val pdfPage = pdf.startPage(info)
            val canvas = pdfPage.canvas
            canvas.drawColor(Color.WHITE)

            val layout = StaticLayout.Builder
                .obtain(page.text.ifBlank { " " }, 0, page.text.ifBlank { " " }.length, textPaint, contentWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(2f, 1.35f)
                .build()

            canvas.save()
            canvas.translate(margin, margin)
            layout.draw(canvas)
            canvas.restore()

            // Only page number in footer (as requested)
            canvas.drawText("${page.pageNumber}", pageWidth / 2f, pageHeight - 24f, footerPaint)
            pdf.finishPage(pdfPage)
        }

        FileOutputStream(out).use { pdf.writeTo(it) }
        pdf.close()
        return out
    }

    fun exportDocx(context: Context, baseName: String, pages: List<PageContent>): File {
        val out = File(exportDir(context), "$baseName.docx")
        val bodyXml = buildString {
            pages.forEachIndexed { pIdx, page ->
                val lines = page.text.split("\n")
                for (raw in lines) {
                    val line = raw.trim()
                    if (line.isEmpty()) {
                        append("<w:p/>")
                        continue
                    }
                    when {
                        line.startsWith("# ") -> {
                            append(xmlParagraph(line.removePrefix("# "), bold = true, sizeHalfPt = 32))
                        }
                        line.startsWith("## ") -> {
                            append(xmlParagraph(line.removePrefix("## "), bold = true, sizeHalfPt = 28))
                        }
                        line.startsWith("• ") || line.startsWith("- ") -> {
                            append(xmlParagraph("• " + line.substring(2), bold = false, sizeHalfPt = 22))
                        }
                        line.contains(" | ") -> {
                            val cells = line.split(" | ").map { it.trim() }
                            append(xmlTableRow(cells))
                        }
                        else -> {
                            append(xmlParagraph(line, bold = false, sizeHalfPt = 22))
                        }
                    }
                }
                // Footer page number line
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
        return "<w:tbl><w:tr>$cellXml</w:tr></w:tbl>"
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
