package com.pdfdoc.pdftotext.ui.screens

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pdfdoc.pdftotext.data.PageThumb
import com.pdfdoc.pdftotext.engine.PageRangeParser

@Composable
fun PageSelectScreen(
    docName: String,
    thumbs: List<PageThumb>,
    totalPages: Int,
    onScanSelected: (List<Int>) -> Unit,
    onScanFull: () -> Unit,
    onCancel: () -> Unit
) {
    var selectedPages by remember { mutableStateOf(thumbs.map { it.pageNumber }.toSet()) }
    var rangeText by remember { mutableStateOf("") }
    var rangeError by remember { mutableStateOf<String?>(null) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Text(docName, fontSize = 18.sp, fontWeight = FontWeight.Bold)
        Text("कुल पेज: $totalPages • पेज टैप करके चुनें या नीचे रेंज लिखें", fontSize = 12.sp)

        OutlinedTextField(
            value = rangeText,
            onValueChange = {
                rangeText = it
                rangeError = null
            },
            label = { Text("Custom Range (उदाहरण: 1, 3, 5-8)") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )
        if (rangeError != null) {
            Text(rangeError!!, color = MaterialTheme.colorScheme.error, fontSize = 12.sp)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
            Button(
                onClick = onScanFull,
                modifier = Modifier.weight(1f)
            ) { Text("Full PDF Scan", fontSize = 13.sp) }
            OutlinedButton(
                onClick = {
                    val result = if (rangeText.isNotBlank()) {
                        PageRangeParser.parse(rangeText, totalPages)
                    } else if (selectedPages.isNotEmpty()) {
                        Result.success(selectedPages.sorted())
                    } else {
                        Result.failure(IllegalArgumentException("कम से कम 1 पेज चुनें।"))
                    }
                    if (result.isSuccess) {
                        onScanSelected(result.getOrThrow())
                    } else {
                        rangeError = result.exceptionOrNull()?.message
                    }
                },
                modifier = Modifier.weight(1f)
            ) { Text("Scan Custom", fontSize = 13.sp) }
        }

        LazyVerticalGrid(
            columns = GridCells.Fixed(3),
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(thumbs) { item ->
                val isSelected = selectedPages.contains(item.pageNumber)
                val bmp = remember(item.thumbPath) { BitmapFactory.decodeFile(item.thumbPath) }
                Box(
                    modifier = Modifier
                        .aspectRatio(0.72f)
                        .border(
                            width = if (isSelected) 3.dp else 1.dp,
                            color = if (isSelected) MaterialTheme.colorScheme.primary else Color.LightGray
                        )
                        .clickable {
                            selectedPages = if (isSelected) selectedPages - item.pageNumber
                            else selectedPages + item.pageNumber
                        }
                ) {
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = "Page ${item.pageNumber}",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize()
                        )
                    }
                    Surface(
                        color = if (isSelected) MaterialTheme.colorScheme.primary else Color.Black.copy(alpha = 0.6f),
                        modifier = Modifier.align(Alignment.BottomCenter)
                    ) {
                        Text(
                            text = if (isSelected) "✓ ${item.pageNumber}" else "${item.pageNumber}",
                            color = Color.White,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp)
                        )
                    }
                }
            }
        }

        TextButton(onClick = onCancel, modifier = Modifier.align(Alignment.CenterHorizontally)) {
            Text("वापस (Cancel)")
        }
    }
}
