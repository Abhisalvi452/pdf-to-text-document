package com.pdfdoc.pdftotext.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

enum class ExportFormat(val label: String, val mime: String) {
    PDF("Readable PDF", "application/pdf"),
    DOCX("Word (.docx)", "application/vnd.openxmlformats-officedocument.wordprocessingml.document"),
    TXT("Text (.txt)", "text/plain")
}

@Composable
fun ExportDialog(
    currentPageNumber: Int,
    totalPages: Int,
    onDismiss: () -> Unit,
    onExport: (format: ExportFormat, onlyCurrentPage: Boolean, share: Boolean) -> Unit
) {
    var selectedFormat by remember { mutableStateOf(ExportFormat.PDF) }
    var onlyCurrent by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Export & Share") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("फ़ॉर्मेट चुनें:")
                ExportFormat.entries.forEach { fmt ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        RadioButton(selected = selectedFormat == fmt, onClick = { selectedFormat = fmt })
                        Text(fmt.label, modifier = Modifier.padding(top = 12.dp))
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Checkbox(checked = onlyCurrent, onCheckedChange = { onlyCurrent = it })
                    Text(
                        "केवल पेज $currentPageNumber (वरना सभी $totalPages पेज)",
                        modifier = Modifier.padding(top = 12.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = { onExport(selectedFormat, onlyCurrent, false) }) {
                Text("Download सेव करें")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = { onExport(selectedFormat, onlyCurrent, true) }) {
                    Text("Share")
                }
                TextButton(onClick = onDismiss) {
                    Text("रद्द")
                }
            }
        }
    )
}
