package com.pdfdoc.pdftotext.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pdfdoc.pdftotext.data.AiConfig
import com.pdfdoc.pdftotext.engine.AiService
import kotlinx.coroutines.launch

@Composable
fun AiSettingsDialog(
    current: AiConfig?,
    onSave: (AiConfig) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit
) {
    var provider by remember { mutableStateOf(current?.provider ?: "gemini") }
    var baseUrl by remember { mutableStateOf(current?.baseUrl ?: AiConfig.defaultBaseUrl("gemini")) }
    var apiKey by remember { mutableStateOf(current?.apiKey ?: "") }
    var model by remember { mutableStateOf(current?.model ?: "") }
    var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var loadingModels by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI API Settings (Optional)") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Text(
                    "बिना AI के भी पूरा ऐप ऑफ़लाइन चलता है। अपनी API key यहाँ डालें:",
                    fontSize = 12.sp
                )
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("gemini" to "Gemini", "openrouter" to "OpenRouter", "openai" to "Custom").forEach { (id, label) ->
                        FilterChip(
                            selected = provider == id,
                            onClick = {
                                provider = id
                                baseUrl = AiConfig.defaultBaseUrl(id)
                                fetchedModels = emptyList()
                                statusText = ""
                            },
                            label = { Text(label, fontSize = 12.sp) }
                        )
                    }
                }
                OutlinedTextField(
                    value = baseUrl,
                    onValueChange = { baseUrl = it },
                    label = { Text("Base URL") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = apiKey,
                    onValueChange = { apiKey = it },
                    label = { Text("API Key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Button(
                    onClick = {
                        loadingModels = true
                        statusText = "Working free models लोड हो रहे हैं..."
                        val temp = AiConfig(provider, apiKey, model, baseUrl)
                        scope.launch {
                            val res = AiService.fetchModels(temp)
                            loadingModels = false
                            if (res.isSuccess) {
                                val list = res.getOrThrow()
                                fetchedModels = list.take(10)
                                if (model.isBlank() && list.isNotEmpty()) {
                                    model = list.first()
                                }
                                statusText = "${list.size} models मिले"
                            } else {
                                statusText = res.exceptionOrNull()?.message ?: "Models लोड नहीं हुए"
                            }
                        }
                    },
                    enabled = apiKey.isNotBlank() && !loadingModels,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(if (loadingModels) "Loading..." else "Auto-Fetch Free Models")
                }
                if (statusText.isNotBlank()) {
                    Text(statusText, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                }
                if (fetchedModels.isNotEmpty()) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        fetchedModels.take(6).forEach { m ->
                            AssistChip(
                                onClick = { model = m },
                                label = { Text(m, fontSize = 11.sp) }
                            )
                        }
                    }
                }
                OutlinedTextField(
                    value = model,
                    onValueChange = { model = it },
                    label = { Text("Model ID (blank = auto)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(AiConfig(provider, apiKey, model, baseUrl)) }) {
                Text("Save")
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (current != null) {
                    TextButton(onClick = onClear) { Text("Clear") }
                }
                TextButton(onClick = onDismiss) { Text("Cancel") }
            }
        }
    )
}
