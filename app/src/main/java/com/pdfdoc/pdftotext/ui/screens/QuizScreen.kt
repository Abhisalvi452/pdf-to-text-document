package com.pdfdoc.pdftotext.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pdfdoc.pdftotext.data.AiAnalysisResult

@Composable
fun QuizResultDialog(
    analysis: AiAnalysisResult,
    onSaveQuizJson: () -> Unit,
    onShareQuizJson: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Quiz Bot JSON Ready") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (analysis.title.isNotBlank()) {
                    Text("Title: ${analysis.title}", fontWeight = FontWeight.Bold, fontSize = 13.sp)
                }
                if (analysis.folderPath.isNotBlank()) {
                    Text("Folder: ${analysis.folderPath}", fontSize = 12.sp)
                }
                Text("Questions Ready: ${analysis.totalQuestions}", fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text("Negative Marking: 0 • Telegram Poll Safe Lengths ✓", fontSize = 11.sp, color = MaterialTheme.colorScheme.secondary)
                if (analysis.summary.isNotBlank()) {
                    Text(analysis.summary, fontSize = 12.sp)
                }
                Text("JSON Preview:", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Surface(tonalElevation = 2.dp, modifier = Modifier.fillMaxWidth()) {
                    Text(
                        text = analysis.quizJson.take(1500),
                        fontSize = 11.sp,
                        modifier = Modifier.padding(8.dp)
                    )
                }
            }
        },
        confirmButton = {
            Button(onClick = onSaveQuizJson) { Text("Save JSON") }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedButton(onClick = onShareQuizJson) { Text("Share TG") }
                TextButton(onClick = onDismiss) { Text("बंद") }
            }
        }
    )
}
