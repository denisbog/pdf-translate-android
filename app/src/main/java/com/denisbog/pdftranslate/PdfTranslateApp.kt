package com.denisbog.pdftranslate

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import com.denisbog.pdftranslate.ui.HomeScreen
import com.denisbog.pdftranslate.ui.PropertiesSidebar
import com.denisbog.pdftranslate.ui.ReaderScreen
import com.denisbog.pdftranslate.ui.components.SidebarModalDrawer
import com.denisbog.pdftranslate.ui.components.rememberDeviceCornerRadius
import com.denisbog.pdftranslate.ui.components.rememberSidebarDrawerState
import kotlinx.coroutines.flow.collect

@Composable
fun PdfTranslateApp(viewModel: PdfViewModel) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) viewModel.openUri(uri)
    }
    val openPdfPicker = { picker.launch(arrayOf("application/pdf", "application/octet-stream")) }

    val drawerState = rememberSidebarDrawerState()
    val keyboard = LocalSoftwareKeyboardController.current
    var fieldFocused by remember { mutableStateOf(false) }

    // Keep the ViewModel's sidebar flag (used by double-tap / missing-API-key requests) and
    // the drawer's own state (gestures, scrim tap, back) in sync.
    LaunchedEffect(viewModel) {
        snapshotFlow { drawerState.isOpen }.collect { open ->
            if (open && !viewModel.sidebarOpen) viewModel.openSidebar()
            else if (!open && viewModel.sidebarOpen) viewModel.closeSidebar()
        }
    }
    LaunchedEffect(viewModel.sidebarOpen) {
        if (viewModel.sidebarOpen && !drawerState.isOpen) drawerState.open()
        else if (!viewModel.sidebarOpen && drawerState.isOpen) drawerState.close()
    }

    BackHandler(enabled = !drawerState.isOpen && viewModel.cardVisible) { viewModel.closeCard() }
    BackHandler(enabled = !drawerState.isOpen && !viewModel.cardVisible && viewModel.active != null) {
        viewModel.clearSelection()
    }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val panelWidth = minOf(360.dp, maxWidth * 0.84f)
            val density = LocalDensity.current
            val panelWidthPx = with(density) { panelWidth.toPx() }
            val screenWidthPx = with(density) { maxWidth.toPx() }
            val deviceRadius = rememberDeviceCornerRadius()
            val cornerPx = with(density) { deviceRadius.toPx() }
            val fallbackCornerPx = with(density) { 28.dp.toPx() }
            LaunchedEffect(panelWidthPx, cornerPx) {
                drawerState.updatePanelWidth(panelWidthPx)
                drawerState.updateShift(panelWidthPx + cornerPx)
            }
            LaunchedEffect(screenWidthPx) { drawerState.updateMetrics(screenWidthPx, cornerPx) }
            LaunchedEffect(cornerPx, fallbackCornerPx) {
                drawerState.useDeviceCornerRadius(cornerPx, fallbackCornerPx)
            }

            SidebarModalDrawer(
                state = drawerState,
                panelWidth = panelWidth,
                editing = fieldFocused,
                onBackWhileEditing = { keyboard?.hide() },
                drawerContent = {
                    PropertiesSidebar(
                        viewModel = viewModel,
                        onOpenPdf = {
                            viewModel.closeSidebar()
                            openPdfPicker()
                        },
                        onClose = { viewModel.closeSidebar() },
                        onNavigate = { viewModel.closeSidebar() },
                        onFieldFocus = { fieldFocused = it },
                    )
                },
                content = {
                    Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background)) {
                        val doc = viewModel.document
                        if (doc == null) {
                            HomeScreen(viewModel = viewModel, onOpenPdf = openPdfPicker)
                        } else {
                            key(doc.id) {
                                ReaderScreen(
                                    doc = doc,
                                    viewModel = viewModel,
                                    sidebarOpen = drawerState.isOpen,
                                    onOpenSidebar = { viewModel.openSidebar() },
                                )
                            }
                        }
                    }
                },
            )
        }
    }
}
