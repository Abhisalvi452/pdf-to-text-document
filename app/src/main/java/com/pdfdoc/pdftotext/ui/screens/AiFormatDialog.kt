package com.pdfdoc.pdftotext.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pdfdoc.pdftotext.data.AiConfig
import com.pdfdoc.pdftotext.data.PromptTemplate
import com.pdfdoc.pdftotext.engine.AiService

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiFormatDialog(
    pageNumber: Int,
    aiConfig: AiConfig,
    templates: List<PromptTemplate>,
    initialSelectedId: String,
    initialSendImageIfVision: Boolean,
    hasPageImage: Boolean,
    onSelectTemplate: (String) -> Unit,
    onSaveTemplate: (name: String, prompt: String, existingCustomId: String?) -> PromptTemplate,
    onDeleteTemplate: (id: String) -> Unit,
    onToggleSendImage: (Boolean) -> Unit,
    onRunFormat: (prompt: String, sendImageIfVision: Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val startTemplate = remember(templates, initialSelectedId) {
        templates.firstOrNull { it.id == initialSelectedId } ?: templates.firstOrNull()
    }
    var selectedId by remember { mutableStateOf(startTemplate?.id ?: "") }
    var promptText by remember { mutableStateOf(startTemplate?.prompt ?: "") }
    var templateName by remember { mutableStateOf(startTemplate?.name ?: "") }
    var sendImageIfVision by remember { mutableStateOf(initialSendImageIfVision) }
    var helperMessage by remember { mutableStateOf("") }

    val selectedTemplate = templates.firstOrNull { it.id == selectedId }
    val isCustomSelected = selectedTemplate != null && !selectedTemplate.isBuiltIn
    val modelLabel = aiConfig.model.trim().ifBlank {
        if (aiConfig.provider == "gemini") "gemini-2.0-flash" else "auto"
    }
    val detectedVision = AiService.isVisionModel(aiConfig.provider, modelLabel)

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("AI Format (पेज $pageNumber)") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Template चुनें:", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    templates.forEach { tpl ->
                        FilterChip(
                            selected = selectedId == tpl.id,
                            onClick = {
                                selectedId = tpl.id
                                promptText = tpl.prompt
                                templateName = tpl.name
                                helperMessage = ""
                                onSelectTemplate(tpl.id)
                            },
                            label = {
                                Text(
                                    text = if (tpl.isBuiltIn) tpl.name else "★ ${tpl.name}",
                                    fontSize = 11.sp
                                )
                            }
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isCustomSelected) "Custom Template" else if (selectedTemplate != null) "Built-in Template" else "One-off Fresh Prompt",
                        fontSize = 11.sp,
                        color = MaterialTheme.colorScheme.primary
                    )
                    TextButton(
                        onClick = {
                            selectedId = ""
                            templateName = ""
                            promptText = ""
                            helperMessage = "नया one-off prompt टाइप करें।"
                        },
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    ) {
                        Text("Fresh Prompt", fontSize = 11.sp)
                    }
                }

                OutlinedTextField(
                    value = promptText,
                    onValueChange = {
                        promptText = it
                        helperMessage = ""
                    },
                    label = { Text("Format Prompt (Editable)") },
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp, max = 220.dp),
                    minLines = 5,
                    maxLines = 10
                )

                HorizontalDivider()

                Text("Template Save / Manage:", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                OutlinedTextField(
                    value = templateName,
                    onValueChange = { templateName = it },
                    label = { Text("Template Name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val saved = onSaveTemplate(templateName.ifBlank { "My Template" }, promptText, null)
                            selectedId = saved.id
                            templateName = saved.name
                            helperMessage = "नया template '${saved.name}' सेव हो गया!"
                        },
                        enabled = promptText.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                    ) { Text("Save New", fontSize = 11.sp) }

                    OutlinedButton(
                        onClick = {
                            val currentCustom = selectedTemplate
                            if (currentCustom != null && !currentCustom.isBuiltIn) {
                                val saved = onSaveTemplate(templateName.ifBlank { currentCustom.name }, promptText, currentCustom.id)
                                selectedId = saved.id
                                templateName = saved.name
                                helperMessage = "Template '${saved.name}' अपडेट हो गया!"
                            }
                        },
                        enabled = isCustomSelected && promptText.isNotBlank(),
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                    ) { Text("Update", fontSize = 11.sp) }

                    OutlinedButton(
                        onClick = {
                            val currentCustom = selectedTemplate
                            if (currentCustom != null && !currentCustom.isBuiltIn) {
                                val removedName = currentCustom.name
                                onDeleteTemplate(currentCustom.id)
                                val fallback = templates.firstOrNull { it.id != currentCustom.id }
                                selectedId = fallback?.id ?: ""
                                templateName = fallback?.name ?: ""
                                promptText = fallback?.prompt ?: ""
                                helperMessage = "Template '$removedName' डिलीट हो गया।"
                            }
                        },
                        enabled = isCustomSelected,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 4.dp, vertical = 4.dp)
                    ) { Text("Delete", fontSize = 11.sp) }
                }

                if (helperMessage.isNotBlank()) {
                    Text(
                        text = helperMessage,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }

                HorizontalDivider()

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = sendImageIfVision,
                        onCheckedChange = { checked ->
                            sendImageIfVision = checked
                            onToggleSendImage(checked)
                        }
                    )
                    Text(
                        text = "Send page image if vision model is selected",
                        fontSize = 12.sp,
                        modifier = Modifier.weight(1f)
                    )
                }

                val modeHint = when {
                    !hasPageImage -> "इस पेज की image नहीं है — ML Kit structured OCR text भेजा जाएगा।"
                    !sendImageIfVision -> "Image बंद है — ML Kit structured OCR layout text (lines + '|' tables) भेजा जाएगा।"
                    detectedVision -> "Model '$modelLabel' Vision support करता है — page image + OCR text भेजा जाएगा।"
                    else -> "Model '$modelLabel' text-only लगता है — API error से बचने के लिए सिर्फ ML Kit structured OCR text (lines + '|' tables) भेजा जाएगा।"
                }
                Text(
                    text = modeHint,
                    fontSize = 11.sp,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onRunFormat(promptText, sendImageIfVision) },
                enabled = promptText.isNotBlank()
            ) {
                Text("Run Format")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        }
    )
}
