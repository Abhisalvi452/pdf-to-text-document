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
import com.pdfdoc.pdftotext.engine.AiService
import com.pdfdoc.pdftotext.engine.DocumentExporter
import com.pdfdoc.pdftotext.engine.PageRangeParser
import com.pdfdoc.pdftotext.engine.PdfProcessor
import com.pdfdoc.pdftotext.ui.screens.*
import com.pdfdoc.pdftotext.ui.theme.PdfToTextTheme
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val processor = PdfProcessor(applicationContext)
        val recentsStore = RecentFilesStore(applicationContext)
        val docCache = DocCache(applicationContext)
        val aiSettings = AiSettings(applicationContext)
        val promptStore = PromptTemplateStore(applicationContext)

        setContent {
            var darkMode by remember { mutableStateOf(false) }
            var selectedLanguage by remember { mutableStateOf(OcrLanguage.MIXED) }
            var recentFiles by remember { mutableStateOf(recentsStore.getAll()) }
            var aiConfig by remember { mutableStateOf(aiSettings.get()) }
            var promptTemplates by remember { mutableStateOf(promptStore.getAllTemplates()) }
            var lastTemplateId by remember { mutableStateOf(promptStore.getLastSelectedTemplateId()) }
            var sendImageIfVision by remember { mutableStateOf(promptStore.getSendImageIfVision()) }
            var quizPrompt by remember { mutableStateOf(promptStore.getQuizPrompt()) }
            var showFormatDialogIndex by remember { mutableStateOf<Int?>(null) }
            var pages by remember { mutableStateOf<List<PageContent>>(emptyList()) }
            var currentIndex by remember { mutableStateOf(0) }
            var currentDocName by remember { mutableStateOf("Document") }
            var currentProjectId by remember { mutableStateOf("") }
            var currentUri by remember { mutableStateOf<Uri?>(null) }
            var warningText by remember { mutableStateOf<String?>(null) }
            var errorText by remember { mutableStateOf<String?>(null) }
            var progress by remember { mutableStateOf<ProcessingProgress?>(null) }
            var askPassword by remember { mutableStateOf(false) }
            var passwordInput by remember { mutableStateOf("") }
            var pendingThumbs by remember { mutableStateOf<List<PageThumb>>(emptyList()) }
            var pendingTotalPages by remember { mutableStateOf(0) }
            var showExport by remember { mutableStateOf(false) }
            var showAiSettings by remember { mutableStateOf(false) }
            var analysisResult by remember { mutableStateOf<AiAnalysisResult?>(null) }
            var analysisSummary by remember { mutableStateOf("") }
            var quizJson by remember { mutableStateOf("") }

            val scope = rememberCoroutineScope()

            fun persistCurrentProject(updatedPages: List<PageContent> = pages, summary: String = analysisSummary, qJson: String = quizJson) {
                val uriStr = currentUri?.toString() ?: ""
                if (currentProjectId.isNotBlank() && updatedPages.isNotEmpty()) {
                    docCache.save(currentProjectId, uriStr, currentDocName, selectedLanguage.label, updatedPages, summary, qJson)
                    recentsStore.add(
                        RecentFile(uriStr, currentDocName, selectedLanguage.label, System.currentTimeMillis(), true, currentProjectId)
                    )
                    recentFiles = recentsStore.getAll()
                }
            }

            fun openPdfPreview(uri: Uri, password: String? = null, forceNewProjectId: Boolean = false) {
                val isNewTask = forceNewProjectId || currentUri != uri || currentProjectId.isBlank()
                currentUri = uri
                errorText = null
                warningText = null
                val name = resolveFileName(uri)
                currentDocName = name.substringBeforeLast('.')
                if (isNewTask) {
                    currentProjectId = docCache.projectIdFor("${uri}_${System.currentTimeMillis()}")
                }

                scope.launch {
                    progress = ProcessingProgress(0, 1, "PDF पेज प्रीव्यू बन रहा है...")
                    when (val res = processor.generateThumbnails(uri, password)) {
                        is PdfProcessor.PreviewResult.Success -> {
                            progress = null
                            askPassword = false
                            pendingThumbs = res.thumbs
                            pendingTotalPages = res.totalPages
                        }
                        is PdfProcessor.PreviewResult.Failure -> {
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

            fun scanPdfPages(uri: Uri, selected: List<Int>?, password: String? = null) {
                pendingThumbs = emptyList()
                scope.launch {
                    progress = ProcessingProgress(0, 1, "PDF प्रोसेस हो रही है...")
                    when (val res = processor.processPdf(uri, selectedLanguage, password, selected) { p ->
                        progress = p
                    }) {
                        is PdfProcessor.ProcessResult.Success -> {
                            progress = null
                            pages = res.pages
                            warningText = res.warning
                            currentIndex = 0
                            passwordInput = ""
                            analysisSummary = ""
                            quizJson = ""
                            persistCurrentProject(res.pages, "", "")
                        }
                        is PdfProcessor.ProcessResult.Failure -> {
                            progress = null
                            errorText = res.error.message
                        }
                    }
                }
            }

            val pdfPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
                if (uri != null) {
                    try {
                        contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: Exception) {}
                    // Always start a fresh task when browsing a PDF (never auto-load cache)
                    openPdfPreview(uri, password = null, forceNewProjectId = true)
                }
            }

            val imagePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
                if (uris.isNotEmpty()) {
                    currentUri = uris.first()
                    currentDocName = "Images_${System.currentTimeMillis() % 100000}"
                    currentProjectId = docCache.projectIdFor("${uris.joinToString("|")}_${System.currentTimeMillis()}")
                    scope.launch {
                        progress = ProcessingProgress(0, uris.size, "फ़ोटो प्रोसेस हो रही हैं...")
                        when (val res = processor.processImages(uris, selectedLanguage) { p -> progress = p }) {
                            is PdfProcessor.ProcessResult.Success -> {
                                progress = null
                                pages = res.pages
                                currentIndex = 0
                                persistCurrentProject(res.pages, "", "")
                            }
                            is PdfProcessor.ProcessResult.Failure -> {
                                progress = null
                                errorText = res.error.message
                            }
                        }
                    }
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

                        pendingThumbs.isNotEmpty() -> {
                            PageSelectScreen(
                                docName = currentDocName,
                                thumbs = pendingThumbs,
                                totalPages = pendingTotalPages,
                                onScanFull = {
                                    val u = currentUri
                                    if (u != null) scanPdfPages(u, null, passwordInput.ifBlank { null })
                                },
                                onScanSelected = { sel ->
                                    val u = currentUri
                                    if (u != null) scanPdfPages(u, sel, passwordInput.ifBlank { null })
                                },
                                onCancel = { pendingThumbs = emptyList() }
                            )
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
                                        persistCurrentProject(nextList)
                                    }
                                },
                                onReOcrPage = { idx ->
                                    val target = pages.getOrNull(idx)
                                    val imgPath = target?.imagePath
                                    if (target != null && imgPath != null) {
                                        val pNum = target.pageNumber
                                        scope.launch {
                                            progress = ProcessingProgress(pNum, pages.size, "पेज $pNum का दोबारा OCR...")
                                            val reText = processor.reOcrPage(imgPath, selectedLanguage)
                                            progress = null
                                            if (reText.isNotBlank()) {
                                                val next = pages.mapIndexed { i, item ->
                                                    if (i == idx) item.copy(previousText = item.text, text = reText, source = "OCR")
                                                    else item
                                                }
                                                pages = next
                                                persistCurrentProject(next)
                                            } else {
                                                Toast.makeText(this@MainActivity, "कोई टेक्स्ट नहीं मिला", Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    }
                                },
                                onAiFormatPage = { idx ->
                                    val cfg = aiConfig
                                    val target = pages.getOrNull(idx)
                                    if (cfg == null || cfg.apiKey.isBlank()) {
                                        showAiSettings = true
                                        Toast.makeText(this@MainActivity, "पहले AI Settings में API Key डालें", Toast.LENGTH_SHORT).show()
                                    } else if (target != null) {
                                        showFormatDialogIndex = idx
                                    }
                                },
                                onAiQuizAnalyze = {
                                    val cfg = aiConfig
                                    if (cfg == null || cfg.apiKey.isBlank()) {
                                        showAiSettings = true
                                        Toast.makeText(this@MainActivity, "पहले AI Settings में API Key डालें", Toast.LENGTH_SHORT).show()
                                    } else {
                                        scope.launch {
                                            progress = ProcessingProgress(1, 1, "AI Document Analysis & Quiz JSON बन रहा है...")
                                            val res = AiService.analyzeAndBuildQuiz(cfg, pages, currentDocName, quizPrompt)
                                            progress = null
                                            if (res.isSuccess) {
                                                val ar = res.getOrThrow()
                                                analysisResult = ar
                                                analysisSummary = ar.summary
                                                quizJson = ar.quizJson
                                                persistCurrentProject(pages, ar.summary, ar.quizJson)
                                            } else {
                                                Toast.makeText(this@MainActivity, res.exceptionOrNull()?.message ?: "Analysis Error", Toast.LENGTH_LONG).show()
                                            }
                                        }
                                    }
                                },
                                onSaveCache = {
                                    persistCurrentProject()
                                    Toast.makeText(this@MainActivity, "Project Save हो गया ✓", Toast.LENGTH_SHORT).show()
                                },
                                onOpenExport = { showExport = true },
                                onOpenAiSettings = { showAiSettings = true },
                                onBackHome = { pages = emptyList() }
                            )
                        }

                        else -> {
                            HomeScreen(
                                selectedLanguage = selectedLanguage,
                                onLanguageChange = { selectedLanguage = it },
                                recentFiles = recentFiles,
                                hasAiKey = aiConfig?.apiKey?.isNotBlank() == true,
                                onPickPdf = { pdfPicker.launch(arrayOf("application/pdf")) },
                                onPickImages = { imagePicker.launch(arrayOf("image/*")) },
                                onOpenAiSettings = { showAiSettings = true },
                                onOpenRecent = { rf ->
                                    val cached = if (rf.projectId.isNotBlank()) docCache.load(rf.projectId) else null
                                    if (cached != null && cached.pages.isNotEmpty()) {
                                        currentProjectId = cached.projectId
                                        currentDocName = cached.name
                                        currentUri = if (cached.uriString.isNotBlank()) Uri.parse(cached.uriString) else null
                                        pages = cached.pages
                                        analysisSummary = cached.analysisSummary
                                        quizJson = cached.quizJson
                                        currentIndex = 0
                                    } else {
                                        openPdfPreview(Uri.parse(rf.uriString), forceNewProjectId = true)
                                    }
                                },
                                onDeleteRecent = { rf ->
                                    if (rf.projectId.isNotBlank()) docCache.delete(rf.projectId)
                                    recentsStore.remove(rf.projectId, rf.uriString)
                                    recentFiles = recentsStore.getAll()
                                    Toast.makeText(this@MainActivity, "'${rf.name}' history से हटाया गया", Toast.LENGTH_SHORT).show()
                                },
                                onClearAllRecents = {
                                    docCache.clearAll()
                                    recentsStore.clearAll()
                                    recentFiles = emptyList()
                                    Toast.makeText(this@MainActivity, "पूरी history और cached files साफ़ हो गईं", Toast.LENGTH_SHORT).show()
                                },
                                errorText = errorText
                            )
                        }
                    }

                    if (showAiSettings) {
                        AiSettingsDialog(
                            current = aiConfig,
                            currentQuizPrompt = quizPrompt,
                            defaultQuizPrompt = PromptTemplateStore.DEFAULT_QUIZ_PROMPT,
                            onSave = { cfg, newQuizPrompt ->
                                aiSettings.save(cfg)
                                aiConfig = cfg
                                promptStore.saveQuizPrompt(newQuizPrompt)
                                quizPrompt = promptStore.getQuizPrompt()
                                showAiSettings = false
                                Toast.makeText(this@MainActivity, "AI & JSON Settings सेव हो गई!", Toast.LENGTH_SHORT).show()
                            },
                            onResetQuizPrompt = {
                                quizPrompt = promptStore.resetQuizPrompt()
                            },
                            onClear = {
                                aiSettings.clear()
                                aiConfig = null
                                showAiSettings = false
                                Toast.makeText(this@MainActivity, "API Key हटाई गई (Templates सुरक्षित हैं)", Toast.LENGTH_SHORT).show()
                            },
                            onDismiss = { showAiSettings = false }
                        )
                    }

                    showFormatDialogIndex?.let { targetIdx ->
                        val cfg = aiConfig
                        val target = pages.getOrNull(targetIdx)
                        if (cfg != null && target != null) {
                            AiFormatDialog(
                                pageNumber = target.pageNumber,
                                aiConfig = cfg,
                                templates = promptTemplates,
                                initialSelectedId = lastTemplateId,
                                initialSendImageIfVision = sendImageIfVision,
                                hasPageImage = !target.imagePath.isNullOrBlank(),
                                onSelectTemplate = { tplId ->
                                    promptStore.setLastSelectedTemplateId(tplId)
                                    lastTemplateId = tplId
                                },
                                onSaveTemplate = { name, prompt, existingCustomId ->
                                    val saved = promptStore.saveCustomTemplate(name, prompt, existingCustomId)
                                    promptTemplates = promptStore.getAllTemplates()
                                    lastTemplateId = saved.id
                                    saved
                                },
                                onDeleteTemplate = { id ->
                                    promptStore.deleteCustomTemplate(id)
                                    promptTemplates = promptStore.getAllTemplates()
                                    lastTemplateId = promptStore.getLastSelectedTemplateId()
                                },
                                onToggleSendImage = { enabled ->
                                    promptStore.setSendImageIfVision(enabled)
                                    sendImageIfVision = enabled
                                },
                                onRunFormat = { customPrompt, useImage ->
                                    showFormatDialogIndex = null
                                    scope.launch {
                                        progress = ProcessingProgress(targetIdx + 1, pages.size, "AI से पेज ${target.pageNumber} फॉर्मेट हो रहा है...")
                                        val res = AiService.formatPage(
                                            config = cfg,
                                            rawText = target.text,
                                            imagePath = target.imagePath,
                                            customPrompt = customPrompt,
                                            sendImageIfVision = useImage
                                        )
                                        progress = null
                                        if (res.isSuccess) {
                                            val out = res.getOrThrow()
                                            val next = pages.mapIndexed { i, item ->
                                                if (i == targetIdx) item.copy(previousText = item.text, text = out.text, source = "AI")
                                                else item
                                            }
                                            pages = next
                                            persistCurrentProject(next)
                                            val modeMsg = if (out.usedImage) "Vision + Image (${out.usedModel})" else "OCR Layout Text (${out.usedModel})"
                                            Toast.makeText(this@MainActivity, "AI Format Done via $modeMsg (Undo उपलब्ध)", Toast.LENGTH_LONG).show()
                                        } else {
                                            Toast.makeText(this@MainActivity, res.exceptionOrNull()?.message ?: "AI Error", Toast.LENGTH_LONG).show()
                                        }
                                    }
                                },
                                onDismiss = { showFormatDialogIndex = null }
                            )
                        }
                    }

                    analysisResult?.let { ar ->
                        QuizResultDialog(
                            analysis = ar,
                            onSaveQuizJson = {
                                val file = DocumentExporter.exportQuizJson(this@MainActivity, currentDocName, ar.quizJson)
                                val ok = DocumentExporter.saveToDownloads(this@MainActivity, file, "application/json")
                                Toast.makeText(
                                    this@MainActivity,
                                    if (ok) "Quiz JSON Downloads में सेव: ${file.name}" else "सेव में त्रुटि",
                                    Toast.LENGTH_LONG
                                ).show()
                            },
                            onShareQuizJson = {
                                val file = DocumentExporter.exportQuizJson(this@MainActivity, currentDocName, ar.quizJson)
                                DocumentExporter.shareFile(this@MainActivity, file, "application/json")
                            },
                            onDismiss = { analysisResult = null }
                        )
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
                                    currentUri?.let { openPdfPreview(it, passwordInput) }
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
                            hasQuizJson = quizJson.isNotBlank(),
                            onDismiss = { showExport = false },
                            onExport = { fmt, rangeStr, share ->
                                showExport = false
                                if (fmt == ExportFormat.QUIZ_JSON) {
                                    val f = DocumentExporter.exportQuizJson(this@MainActivity, currentDocName, quizJson)
                                    if (share) DocumentExporter.shareFile(this@MainActivity, f, fmt.mime)
                                    else {
                                        val ok = DocumentExporter.saveToDownloads(this@MainActivity, f, fmt.mime)
                                        Toast.makeText(this@MainActivity, if (ok) "Saved: ${f.name}" else "Error", Toast.LENGTH_LONG).show()
                                    }
                                } else {
                                    val parsed = PageRangeParser.parse(rangeStr, pages.size)
                                    if (parsed.isFailure) {
                                        Toast.makeText(this@MainActivity, parsed.exceptionOrNull()?.message ?: "Invalid range", Toast.LENGTH_LONG).show()
                                    } else {
                                        val selectedIndices = parsed.getOrThrow().map { it - 1 }.filter { it in pages.indices }
                                        val exportPages = selectedIndices.map { pages[it] }
                                        if (fmt == ExportFormat.JPG) {
                                            val files = DocumentExporter.exportJpgPages(this@MainActivity, currentDocName, exportPages)
                                            if (share && files.isNotEmpty()) {
                                                DocumentExporter.shareFile(this@MainActivity, files.first(), fmt.mime)
                                            } else {
                                                var savedCount = 0
                                                files.forEach { jf ->
                                                    if (DocumentExporter.saveToDownloads(this@MainActivity, jf, fmt.mime)) savedCount++
                                                }
                                                Toast.makeText(this@MainActivity, "$savedCount JPG pages saved to Downloads", Toast.LENGTH_LONG).show()
                                            }
                                        } else {
                                            val file = when (fmt) {
                                                ExportFormat.PDF -> DocumentExporter.exportReadablePdf(this@MainActivity, currentDocName, exportPages)
                                                ExportFormat.DOCX -> DocumentExporter.exportDocx(this@MainActivity, currentDocName, exportPages)
                                                ExportFormat.TXT -> DocumentExporter.exportTxt(this@MainActivity, currentDocName, exportPages)
                                                ExportFormat.JSON -> DocumentExporter.exportJson(this@MainActivity, currentDocName, exportPages, analysisSummary)
                                                else -> DocumentExporter.exportTxt(this@MainActivity, currentDocName, exportPages)
                                            }
                                            if (share) {
                                                DocumentExporter.shareFile(this@MainActivity, file, fmt.mime)
                                            } else {
                                                val ok = DocumentExporter.saveToDownloads(this@MainActivity, file, fmt.mime)
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    if (ok) "Downloads में सेव: ${file.name}" else "सेव करने में त्रुटि",
                                                    Toast.LENGTH_LONG
                                                ).show()
                                            }
                                        }
                                    }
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
