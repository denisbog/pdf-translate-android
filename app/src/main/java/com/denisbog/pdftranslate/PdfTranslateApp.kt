package com.denisbog.pdftranslate

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.denisbog.pdftranslate.ui.HomeScreen
import com.denisbog.pdftranslate.ui.OptionsPanel
import com.denisbog.pdftranslate.ui.ReaderScreen

@Composable
fun PdfTranslateApp(viewModel: PdfViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.openUri(uri)
    }
    val openPdfPicker = { picker.launch(arrayOf("application/pdf", "application/octet-stream")) }

    BackHandler(enabled = viewModel.optionsOpen) { viewModel.closeOptions() }
    BackHandler(enabled = !viewModel.optionsOpen && viewModel.cardVisible) { viewModel.closeCard() }
    BackHandler(enabled = !viewModel.optionsOpen && !viewModel.cardVisible && viewModel.active != null) {
        viewModel.clearSelection()
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
            val doc = viewModel.document
            if (doc == null) {
                HomeScreen(viewModel = viewModel, onOpenPdf = openPdfPicker)
            } else {
                ReaderScreen(doc = doc, viewModel = viewModel)
            }
            if (viewModel.optionsOpen) {
                OptionsPanel(
                    viewModel = viewModel,
                    onOpenPdf = {
                        viewModel.closeOptions()
                        openPdfPicker()
                    },
                )
            }
        }
    }
}
