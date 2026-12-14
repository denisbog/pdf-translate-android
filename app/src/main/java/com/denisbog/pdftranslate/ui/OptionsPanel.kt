package com.denisbog.pdftranslate.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.FolderOpen
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.denisbog.pdftranslate.PdfViewModel
import com.denisbog.pdftranslate.translate.LANGUAGES
import com.denisbog.pdftranslate.translate.MISTRAL_MODELS

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OptionsPanel(
    viewModel: PdfViewModel,
    onOpenPdf: () -> Unit,
) {
    var keyInput by remember { mutableStateOf("") }
    val focusManager = LocalFocusManager.current

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelMaxHeight = maxHeight * 0.86f
        // Scrim: any tap outside the panel closes it.
        Box(
            Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.42f))
                .pointerInput(Unit) { detectTapGestures { viewModel.closeOptions() } }
        )
        Box(
            Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .imePadding()
        ) {
            Surface(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = panelMaxHeight),
                shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp),
                color = MaterialTheme.colorScheme.surface,
                shadowElevation = 16.dp,
            ) {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                        .padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 28.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Translation options", style = MaterialTheme.typography.titleMedium)
                        Spacer(Modifier.weight(1f))
                        IconButton(onClick = { viewModel.closeOptions() }) {
                            Icon(Icons.Outlined.Close, contentDescription = "Close options")
                        }
                    }
                    viewModel.optionsMessage?.let { message ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }
                    Spacer(Modifier.height(10.dp))

                    // ---- Mistral API key -------------------------------------------------
                    Text(
                        "Mistral API key",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(4.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (viewModel.apiKeySet) "Saved (…${viewModel.apiKeyTail ?: ""})" else "Not set",
                            style = MaterialTheme.typography.bodyMedium,
                            color = if (viewModel.apiKeySet) MaterialTheme.colorScheme.onSurface else Palette.Error,
                            modifier = Modifier.weight(1f),
                        )
                        if (viewModel.apiKeySet) {
                            TextButton(onClick = { viewModel.clearApiKey() }) { Text("Clear") }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    OutlinedTextField(
                        value = keyInput,
                        onValueChange = { keyInput = it },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, imeAction = ImeAction.Done),
                        placeholder = { Text("sk-…") },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Button(
                            onClick = {
                                val key = keyInput.trim()
                                if (key.isNotEmpty()) {
                                    viewModel.saveApiKey(key)
                                    keyInput = ""
                                    focusManager.clearFocus()
                                    viewModel.closeOptions()
                                }
                            },
                            enabled = keyInput.isNotBlank(),
                        ) { Text("Save API key") }
                        Spacer(Modifier.width(12.dp))
                        Text(
                            "Translation runs through the Mistral API only.",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Spacer(Modifier.height(20.dp))
                    // ---- Target language ------------------------------------------------
                    Text(
                        "Target language",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        for (language in LANGUAGES) {
                            FilterChip(
                                selected = viewModel.target == language.code,
                                onClick = { viewModel.chooseTarget(language.code) },
                                label = { Text(language.label) },
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                    // ---- Model (Mistral only) ------------------------------------------
                    Text(
                        "Mistral model",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (model in MISTRAL_MODELS) {
                            FilterChip(
                                selected = viewModel.model == model.id,
                                onClick = { viewModel.chooseModel(model.id) },
                                label = { Text(model.label) },
                            )
                        }
                    }

                    Spacer(Modifier.height(20.dp))
                    // ---- Document -------------------------------------------------------
                    Text(
                        "Document",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Spacer(Modifier.height(6.dp))
                    Button(onClick = onOpenPdf) {
                        Icon(Icons.Outlined.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Open another PDF")
                    }
                    viewModel.lastPdfName?.let { name ->
                        Spacer(Modifier.height(6.dp))
                        Text(
                            name,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
