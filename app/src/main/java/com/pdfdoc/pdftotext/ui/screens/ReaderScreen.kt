package com.pdfdoc.pdftotext.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pdfdoc.pdftotext.data.DoubtWord
import com.pdfdoc.pdftotext.data.PageContent
import com.pdfdoc.pdftotext.engine.OfflineTextFixer

private sealed class PreviewBlock {
    data class Heading(val level: Int, val text: String) : PreviewBlock()
    data class Bullet(val text: String) : PreviewBlock()
    data class Paragraph(val text: String) : PreviewBlock()
    data class Table(val rows: List<List<String>>) : PreviewBlock()
}

private fun parsePreviewBlocks(rawText: String): List<PreviewBlock> {
    val blocks = mutableListOf<PreviewBlock>()
    val tableBuffer = mutableListOf<List<String>>()

    fun flushTable() {
        if (tableBuffer.isNotEmpty()) {
            blocks.add(PreviewBlock.Table(tableBuffer.toList()))
            tableBuffer.clear()
        }
    }

    for (rawLine in rawText.split("\n")) {
        val line = rawLine.trim()
        if (line.isEmpty()) {
            flushTable()
            continue
        }
        val isMarkdownSeparator = line.contains("|") && line.replace("|", "").replace("-", "").replace(":", "").trim().isEmpty()
        if (isMarkdownSeparator) {
            continue
        }
        if (line.contains(" | ") || (line.startsWith("|") && line.endsWith("|") && line.count { it == '|' } >= 2)) {
            val cleanedLine = line.trim().removePrefix("|").removeSuffix("|")
            val cells = cleanedLine.split("|").map { it.trim() }
            if (cells.size >= 2) {
                tableBuffer.add(cells)
                continue
            }
        }
        flushTable()
        when {
            line.startsWith("## ") -> blocks.add(PreviewBlock.Heading(2, line.removePrefix("## ").trim()))
            line.startsWith("# ") -> blocks.add(PreviewBlock.Heading(1, line.removePrefix("# ").trim()))
            line.startsWith("• ") -> blocks.add(PreviewBlock.Bullet(line.removePrefix("• ").trim()))
            line.startsWith("- ") -> blocks.add(PreviewBlock.Bullet(line.removePrefix("- ").trim()))
            line.startsWith("* ") -> blocks.add(PreviewBlock.Bullet(line.removePrefix("* ").trim()))
            else -> blocks.add(PreviewBlock.Paragraph(line))
        }
    }
    flushTable()
    return blocks
}

private fun highlightSearchText(text: String, query: String): AnnotatedString {
    val trimmedQuery = query.trim()
    if (trimmedQuery.isEmpty()) return AnnotatedString(text)
    return buildAnnotatedString {
        append(text)
        val lowerText = text.lowercase()
        val lowerQuery = trimmedQuery.lowercase()
        var start = 0
        while (start < lowerText.length) {
            val idx = lowerText.indexOf(lowerQuery, start)
            if (idx < 0) break
            addStyle(
                style = SpanStyle(background = Color(0xFFFFEB3B), color = Color.Black),
                start = idx,
                end = (idx + lowerQuery.length).coerceAtMost(text.length)
            )
            start = idx + lowerQuery.length.coerceAtLeast(1)
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    pages: List<PageContent>,
    currentIndex: Int,
    darkMode: Boolean,
    warningMessage: String?,
    onToggleDarkMode: () -> Unit,
    onIndexChange: (Int) -> Unit,
    onUpdatePageText: (Int, String, Boolean) -> Unit,
    onUndoPage: (Int) -> Unit,
    onDeletePage: (Int) -> Unit,
    onReOcrPage: (Int) -> Unit,
    onAiFormatPage: (Int) -> Unit,
    onAiQuizAnalyze: () -> Unit,
    onSaveCache: () -> Unit,
    onOpenExport: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onBackHome: () -> Unit
) {
    val page = pages.getOrNull(currentIndex) ?: return
    var fontSize by remember { mutableStateOf(16f) }
    var searchQuery by remember { mutableStateOf("") }
    var showSearch by remember { mutableStateOf(false) }
    var isPreviewMode by remember { mutableStateOf(false) }
    var showPreviewDiff by remember { mutableStateOf(false) }
    var selectedDoubt by remember { mutableStateOf<DoubtWord?>(null) }
    val clipboard = LocalClipboardManager.current

    val doubts = remember(page.text) { OfflineTextFixer.findDoubtWords(page.text) }
    val previewBlocks = remember(page.text) { parsePreviewBlocks(page.text) }
    val pageBitmap = remember(page.imagePath) {
        page.imagePath?.let { BitmapFactory.decodeFile(it) }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        TopAppBar(
            title = {
                Text("पेज ${page.pageNumber}/${pages.size} (${page.source})", fontSize = 14.sp)
            },
            navigationIcon = {
                IconButton(onClick = onBackHome) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back")
                }
            },
            actions = {
                IconButton(onClick = onSaveCache) {
                    Icon(Icons.Default.Save, contentDescription = "Save")
                }
                IconButton(onClick = onOpenAiSettings) {
                    Icon(Icons.Default.Settings, contentDescription = "AI Settings")
                }
                IconButton(onClick = { showSearch = !showSearch }) {
                    Icon(Icons.Default.Search, contentDescription = "Search")
                }
                IconButton(onClick = { fontSize = (fontSize - 2f).coerceAtLeast(12f) }) {
                    Icon(Icons.Default.Remove, contentDescription = "A-")
                }
                IconButton(onClick = { fontSize = (fontSize + 2f).coerceAtMost(28f) }) {
                    Icon(Icons.Default.Add, contentDescription = "A+")
                }
                IconButton(onClick = onToggleDarkMode) {
                    Icon(
                        if (darkMode) Icons.Default.LightMode else Icons.Default.DarkMode,
                        contentDescription = "Theme"
                    )
                }
            }
        )

        if (!warningMessage.isNullOrBlank()) {
            Text(
                text = warningMessage,
                fontSize = 12.sp,
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xFFFFF3CD))
                    .padding(8.dp),
                color = Color(0xFF5D4037)
            )
        }

        if (showSearch) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("शब्द खोजें (Search word)...") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
            )
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (pageBitmap != null) {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Image(
                        bitmap = pageBitmap.asImageBitmap(),
                        contentDescription = "Original Page",
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp),
                        contentScale = ContentScale.Fit
                    )
                }
            }

            // Offline & OCR Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Button(
                    onClick = {
                        val fixed = OfflineTextFixer.autoFix(page.text)
                        onUpdatePageText(currentIndex, fixed, true)
                        showPreviewDiff = true
                    },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) { Text("Offline Fix", fontSize = 12.sp) }

                OutlinedButton(
                    onClick = { onUndoPage(currentIndex) },
                    enabled = page.previousText != null,
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                ) { Text("Undo", fontSize = 12.sp) }

                OutlinedButton(
                    onClick = { onReOcrPage(currentIndex) },
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp)
                ) { Text("Re-OCR", fontSize = 12.sp) }
            }

            // Optional AI Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                FilledTonalButton(
                    onClick = { onAiFormatPage(currentIndex) },
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) { Text("AI Format", fontSize = 12.sp) }

                FilledTonalButton(
                    onClick = onAiQuizAnalyze,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 6.dp)
                ) { Text("AI Quiz JSON", fontSize = 12.sp) }
            }

            // Mobile-friendly Edit Text / Preview switch
            Surface(
                shape = MaterialTheme.shapes.medium,
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(4.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    if (!isPreviewMode) {
                        Button(
                            onClick = { isPreviewMode = false },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Text("Edit Text", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        OutlinedButton(
                            onClick = { isPreviewMode = true },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Text("Preview", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    } else {
                        OutlinedButton(
                            onClick = { isPreviewMode = false },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Text("Edit Text", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                        Button(
                            onClick = { isPreviewMode = true },
                            modifier = Modifier.weight(1f),
                            contentPadding = PaddingValues(vertical = 8.dp)
                        ) {
                            Text("Preview", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                }
            }

            if (!isPreviewMode) {
                // Quick Formatting Bar (Edit mode)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    AssistChip(
                        onClick = { onUpdatePageText(currentIndex, "# " + page.text, true) },
                        label = { Text("H1", fontSize = 11.sp) }
                    )
                    AssistChip(
                        onClick = { onUpdatePageText(currentIndex, page.text + "\n• ", true) },
                        label = { Text("• Bullet", fontSize = 11.sp) }
                    )
                    AssistChip(
                        onClick = { onUpdatePageText(currentIndex, page.text + "\nCol1 | Col2", true) },
                        label = { Text("Table", fontSize = 11.sp) }
                    )
                    AssistChip(
                        onClick = { clipboard.setText(AnnotatedString(page.text)) },
                        label = { Text("Copy", fontSize = 11.sp) }
                    )
                }

                if (doubts.isNotEmpty()) {
                    Text(
                        "संशय वाले शब्द (टैप करके ठीक करें):",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        doubts.take(8).forEach { doubt ->
                            Surface(
                                color = Color(0xFFFFF176),
                                shape = MaterialTheme.shapes.small,
                                modifier = Modifier.clickable { selectedDoubt = doubt }
                            ) {
                                Text(
                                    text = doubt.word,
                                    color = Color.Black,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp)
                                )
                            }
                        }
                    }
                }

                if (searchQuery.isNotBlank()) {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = highlightSearchText(page.text, searchQuery),
                            fontSize = fontSize.sp,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }

                OutlinedTextField(
                    value = page.text,
                    onValueChange = { onUpdatePageText(currentIndex, it, false) },
                    label = { Text("Editable Text (पेज ${page.pageNumber})") },
                    textStyle = TextStyle().copy(
                        fontSize = fontSize.sp,
                        lineHeight = (fontSize * 1.45f).sp
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 260.dp)
                )
            } else {
                // Mobile-friendly formatted Preview mode
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (previewBlocks.isEmpty()) {
                            Text(
                                text = "कोई टेक्स्ट उपलब्ध नहीं है।",
                                fontSize = fontSize.sp,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.6f)
                            )
                        } else {
                            previewBlocks.forEach { block ->
                                when (block) {
                                    is PreviewBlock.Heading -> {
                                        val hSize = if (block.level == 1) (fontSize + 5f).sp else (fontSize + 2.5f).sp
                                        Text(
                                            text = highlightSearchText(block.text, searchQuery),
                                            fontSize = hSize,
                                            lineHeight = (fontSize * 1.6f).sp,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        if (block.level == 1) {
                                            HorizontalDivider()
                                        }
                                    }

                                    is PreviewBlock.Bullet -> {
                                        Row(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .padding(start = 6.dp),
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            Text(
                                                text = "•",
                                                fontSize = fontSize.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = MaterialTheme.colorScheme.primary
                                            )
                                            Text(
                                                text = highlightSearchText(block.text, searchQuery),
                                                fontSize = fontSize.sp,
                                                lineHeight = (fontSize * 1.45f).sp,
                                                modifier = Modifier.weight(1f)
                                            )
                                        }
                                    }

                                    is PreviewBlock.Paragraph -> {
                                        Text(
                                            text = highlightSearchText(block.text, searchQuery),
                                            fontSize = fontSize.sp,
                                            lineHeight = (fontSize * 1.48f).sp
                                        )
                                    }

                                    is PreviewBlock.Table -> {
                                        val maxCols = block.rows.maxOfOrNull { it.size } ?: 1
                                        val borderColor = MaterialTheme.colorScheme.outline
                                        val headerBg = MaterialTheme.colorScheme.surfaceVariant
                                        val needsScroll = maxCols > 3
                                        val tableModifier = if (needsScroll) {
                                            Modifier
                                                .fillMaxWidth()
                                                .horizontalScroll(rememberScrollState())
                                                .border(1.dp, borderColor)
                                        } else {
                                            Modifier
                                                .fillMaxWidth()
                                                .border(1.dp, borderColor)
                                        }
                                        Column(modifier = tableModifier) {
                                            block.rows.forEachIndexed { rIdx, row ->
                                                val isHeader = rIdx == 0 && block.rows.size > 1
                                                Row(
                                                    modifier = Modifier
                                                        .then(if (needsScroll) Modifier.wrapContentWidth() else Modifier.fillMaxWidth())
                                                        .background(if (isHeader) headerBg else Color.Transparent)
                                                ) {
                                                    for (cIdx in 0 until maxCols) {
                                                        val cellText = row.getOrElse(cIdx) { "" }
                                                        val cellMod = if (needsScroll) {
                                                            Modifier
                                                                .width(128.dp)
                                                                .border(0.5.dp, borderColor.copy(alpha = 0.6f))
                                                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                                        } else {
                                                            Modifier
                                                                .weight(1f)
                                                                .border(0.5.dp, borderColor.copy(alpha = 0.6f))
                                                                .padding(horizontal = 8.dp, vertical = 6.dp)
                                                        }
                                                        Box(modifier = cellMod) {
                                                            Text(
                                                                text = highlightSearchText(cellText, searchQuery),
                                                                fontSize = (fontSize - 1.5f).coerceAtLeast(11f).sp,
                                                                lineHeight = (fontSize * 1.3f).sp,
                                                                fontWeight = if (isHeader) FontWeight.Bold else FontWeight.Normal
                                                            )
                                                        }
                                                    }
                                                }
                                                if (rIdx < block.rows.lastIndex) {
                                                    HorizontalDivider(color = borderColor.copy(alpha = 0.6f))
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        Surface(tonalElevation = 3.dp, modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                OutlinedButton(
                    onClick = { onIndexChange((currentIndex - 1).coerceAtLeast(0)) },
                    enabled = currentIndex > 0
                ) { Text("पिछला") }

                IconButton(
                    onClick = { onDeletePage(currentIndex) },
                    enabled = pages.size > 1
                ) {
                    Icon(Icons.Default.Delete, contentDescription = "Delete Page")
                }

                Button(onClick = onOpenExport) {
                    Text("Export")
                }

                OutlinedButton(
                    onClick = { onIndexChange((currentIndex + 1).coerceAtMost(pages.lastIndex)) },
                    enabled = currentIndex < pages.lastIndex
                ) { Text("अगला") }
            }
        }
    }

    if (showPreviewDiff && page.previousText != null) {
        AlertDialog(
            onDismissRequest = { showPreviewDiff = false },
            title = { Text("Before / After Preview") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text("पहले (Before):", fontWeight = FontWeight.Bold)
                    Text(page.previousText.take(300), fontSize = 12.sp)
                    Text("अब (After):", fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.primary)
                    Text(page.text.take(300), fontSize = 12.sp)
                }
            },
            confirmButton = {
                TextButton(onClick = { showPreviewDiff = false }) { Text("रखें") }
            },
            dismissButton = {
                TextButton(onClick = {
                    onUndoPage(currentIndex)
                    showPreviewDiff = false
                }) { Text("Undo") }
            }
        )
    }

    selectedDoubt?.let { doubt ->
        AlertDialog(
            onDismissRequest = { selectedDoubt = null },
            title = { Text("शब्द सुधारें: ${doubt.word}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (doubt.suggestions.isEmpty()) {
                        Text("कोई ऑटो सुझाव नहीं मिला। नीचे एडिटर में सीधे बदलें।")
                    } else {
                        doubt.suggestions.forEach { sug ->
                            Button(
                                onClick = {
                                    val updated = page.text.replaceFirst(doubt.word, sug)
                                    onUpdatePageText(currentIndex, updated, true)
                                    selectedDoubt = null
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) { Text(sug) }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedDoubt = null }) { Text("बंद") }
            }
        )
    }
}
