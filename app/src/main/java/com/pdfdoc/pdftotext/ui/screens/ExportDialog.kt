package com.pdfdoc.pdftotext.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class ExportFormat(val label: String, val mime: String) {
    PDF("Readable PDF", "application/pdf"),
    DOCX("Word (.docx)", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    TXT("Text (.txt)", "text/plain"),
    JPG("Image (.jpg)", "image/jpeg"),
    JSON("Document (.json)", "application/json"),
    QUIZ_JSON("Quiz Bot (.json)", "application/json")
}

@Composable
fun ExportDialog(
    currentPageNumber: Int,
    totalPages: Int,
    hasQuizJson: Boolean,
    onDismiss: () -> Unit,
    onExport: (format: ExportFormat, pageRangeText: String, share: Boolean) -> Unit
) {
    var selectedFormat by remember { mutableStateOf(ExportFormat.PDF) }
    var rangeText by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export & Share") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("फ़ॉर्मेट चुनें:")
                ExportFormat.entries.forEach { fmt ->
                    val enabled = fmt != ExportFormat.QUIZ_JSON || hasQuizJson
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RadioButton(
                            selected = selectedFormat == fmt,
                            onClick = { if (enabled) selectedFormat = fmt },
                            enabled = enabled
                        )
                        Text(
                            text = if (fmt == ExportFormat.QUIZ_JSON && !hasQuizJson) "${fmt.label} (पहले AI Quiz चलाएँ)" else fmt.label,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(top = 12.dp)
                        )
                    }
                }
                if (selectedFormat != ExportFormat.QUIZ_JSON) {
                    OutlinedTextField(
                        value = rangeText,
                        onValueChange = { rangeText = it },
                        label = { Text("Pages (blank = all, e.g. 1, 3, 5-8)") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text("अभी खुला पेज: $currentPageNumber / कुल: $totalPages", fontSize = 11.sp)
                }
            }
        },
        confirmButton = {
            Button(onClick = { onExport(selectedFormat, rangeText, false) }) {
                Text("Download")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { onExport(selectedFormat, rangeText, true) }) {
                    Text("Share")
                }
                TextButton(onClick = onDismiss) {
                    Text("रद्द")
                }
            }
        }
    )
}
