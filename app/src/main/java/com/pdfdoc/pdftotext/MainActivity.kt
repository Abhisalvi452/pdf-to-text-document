package com.pdfdoc.pdftotext

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.pdfdoc.pdftotext.data.*
import com.pdfdoc.pdftotext.engine.DocumentExporter
import com.pdfdoc.pdftotext.engine.PdfProcessor
import com.pdfdoc.pdftotext.ui.screens.ExportDialog
import com.pdfdoc.pdftotext.ui.screens.ExportFormat
import com.pdfdoc.pdftotext.ui.screens.HomeScreen
import com.pdfdoc.pdftotext.ui.screens.ReaderScreen
import com.pdfdoc.pdftotext.ui.theme.PdfToTextTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val processor = PdfProcessor(applicationContext)
        val recentsStore = RecentFilesStore(applicationContext)

        setContent {
            var darkMode by remember { mutableStateOf(false) }
            var selectedLanguage by remember { mutableStateOf(OcrLanguage.MIXED) }
            var recentFiles by remember { mutableStateOf(recentsStore.getAll()) }
            var pages by remember { mutableStateOf<List<PageContent>>(emptyList()) }
            var currentIndex by remember { mutableStateOf(0) }
            var currentDocName by remember { mutableStateOf("Document") }
            var currentUri by remember { mutableStateOf<Uri?>(null) }
            var warningText by remember { mutableStateOf<String?>(null) }
            var errorText by remember { mutableStateOf<String?>(null) }
            var progress by remember { mutableStateOf<ProcessingProgress?>(null) }
            var askPassword by remember { mutableStateOf(false) }
            var passwordInput by remember { mutableStateOf("") }
            var showExport by remember { mutableStateOf(false) }

            val scope = rememberCoroutineScope()

            fun startLoad(uri: Uri, password: String? = null) {
                currentUri = uri
                errorText = null
                warningText = null
                val name = resolveFileName(uri)
                currentDocName = name.substringBeforeLast('.')
                scope.launch {
                    progress = ProcessingProgress(0, 1, "PDF खुल रही है...")
                    when (val res = processor.processPdf(uri, selectedLanguage, password) { p ->
                        progress = p
                    }) {
                        is PdfProcessor.ProcessResult.Success -> {
                            progress = null
                            pages = res.pages
                            warningText = res.warning
                            currentIndex = 0
                            askPassword = false
                            passwordInput = ""
                            recentsStore.add(
                                RecentFile(uri.toString(), name, selectedLanguage.label, System.currentTimeMillis())
                            )
                            recentFiles = recentsStore.getAll()
                        }
                        is PdfProcessor.ProcessResult.Failure -> {
                            progress = null
                            when (res.error) {
                                PdfLoadError.PasswordRequired, PdfLoadError.WrongPassword -> {
                                    askPassword = true
                                    errorText = res.error.message
                                }
                                else -> errorText = res.error.message
                            }
                        }
                    }
                }
            }

            val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) {
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: Exception) {}
                    startLoad(uri)
                }
            }

            PdfToTextTheme(darkMode = darkMode) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    when {
                        progress != null -> {
                            val p = progress!!
                            Column(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(24.dp),
                                verticalArrangement = Arrangement.Center,
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                CircularProgressIndicator()
                                Spacer(Modifier.height(16.dp))
                                Text(p.statusText)
                                Spacer(Modifier.height(8.dp))
                                if (p.totalPages > 0) {
                                    LinearProgressIndicator(
                                        progress = { p.currentPage.toFloat() / p.totalPages.toFloat() },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                            }
                        }

                        pages.isNotEmpty() -> {
                            ReaderScreen(
                                pages = pages,
                                currentIndex = currentIndex,
                                darkMode = darkMode,
                                warningMessage = warningText,
                                onToggleDarkMode = { darkMode = !darkMode },
                                onIndexChange = { currentIndex = it },
                                onUpdatePageText = { idx, newText, saveUndo ->
                                    pages = pages.mapIndexed { i, item ->
                                        if (i == idx) {
                                            item.copy(
                                                text = newText,
                                                previousText = if (saveUndo) item.text else item.previousText
                                            )
                                        } else item
                                    }
                                },
                                onUndoPage = { idx ->
                                    pages = pages.mapIndexed { i, item ->
                                        if (i == idx && item.previousText != null) {
                                            item.copy(text = item.previousText, previousText = null)
                                        } else item
                                    }
                                },
                                onDeletePage = { idx ->
                                    if (pages.size > 1) {
                                        val nextList = pages.toMutableList().apply { removeAt(idx) }
                                        pages = nextList
                                        currentIndex = idx.coerceAtMost(nextList.lastIndex)
                                    }
                                },
                                onReOcrPage = { idx ->
                                    val target = pages.getOrNull(idx)
                                    val imgPath = target?.imagePath
                                    if (target != null && imgPath != null) {
                                        val docName = target.pageNumber
                                        scope.launch {
                                            progress = ProcessingProgress(docName, pages.size, "पेज $docName का दोबारा OCR...")
                                            val reText = processor.reOcrPage(imgPath, selectedLanguage)
                                            progress = null
                                            if (reText.isNotBlank()) {
                                                pages = pages.mapIndexed { i, item ->
                                                    if (i == idx) item.copy(previousText = item.text, text = reText, source = "OCR")
                                                    else item
                                                }
                                            } else {
                                                Toast.makeText(this@MainActivity, "कोई टेक्स्ट नहीं मिला", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                },
                                onOpenExport = { showExport = true },
                                onBackHome = { pages = emptyList() }
                            )
                        }

                        else -> {
                            HomeScreen(
                                selectedLanguage = selectedLanguage,
                                onLanguageChange = { selectedLanguage = it },
                                recentFiles = recentFiles,
                                onPickPdf = { picker.launch(arrayOf("application/pdf")) },
                                onOpenRecent = { rf -> startLoad(Uri.parse(rf.uriString)) },
                                errorText = errorText
                            )
                        }
                    }

                    if (askPassword) {
                        AlertDialog(
                            onDismissRequest = { askPassword = false },
                            title = { Text("PDF पासवर्ड डालें") },
                            text = {
                                OutlinedTextField(
                                    value = passwordInput,
                                    onValueChange = { passwordInput = it },
                                    singleLine = true,
                                    label = { Text("Password") }
                                )
                            },
                            confirmButton = {
                                Button(onClick = {
                                    currentUri?.let { startLoad(it, passwordInput) }
                                }) { Text("खोलें") }
                            },
                            dismissButton = {
                                TextButton(onClick = { askPassword = false }) { Text("रद्द") }
                            }
                        )
                    }

                    if (showExport && pages.isNotEmpty()) {
                        ExportDialog(
                            currentPageNumber = pages[currentIndex].pageNumber,
                            totalPages = pages.size,
                            onDismiss = { showExport = false },
                            onExport = { fmt, onlyCurrent, share ->
                                showExport = false
                                val exportPages = if (onlyCurrent) listOf(pages[currentIndex]) else pages
                                val file = when (fmt) {
                                    ExportFormat.PDF -> DocumentExporter.exportReadablePdf(this@MainActivity, currentDocName, exportPages)
                                    ExportFormat.DOCX -> DocumentExporter.exportDocx(this@MainActivity, currentDocName, exportPages)
                                    ExportFormat.TXT -> DocumentExporter.exportTxt(this@MainActivity, currentDocName, exportPages)
                                }
                                if (share) {
                                    DocumentExporter.shareFile(this@MainActivity, file, fmt.mime)
                                } else {
                                    val saved = DocumentExporter.saveToDownloads(this@MainActivity, file, fmt.mime)
                                    val msg = if (saved) "Downloads फ़ोल्डर में सेव हो गया: ${file.name}" else "सेव करने में त्रुटि हुई"
                                    Toast.makeText(this@MainActivity, msg, Toast.LENGTH_LONG).show()
                                }
                            }
                        )
                    }
                }
            }
        }
    }

    private fun resolveFileName(uri: Uri): String {
        var name = "Document.pdf"
        contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (idx >= 0 && cursor.moveToFirst()) {
                name = cursor.getString(idx) ?: name
            }
        }
        return name
    }
}
