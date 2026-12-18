package com.denisbog.pdftranslate

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.denisbog.pdftranslate.data.SettingsStore
import com.denisbog.pdftranslate.data.DisplayMode
import com.denisbog.pdftranslate.data.ThemeMode
import com.denisbog.pdftranslate.data.TranslationStore
import com.denisbog.pdftranslate.pdf.PageInfo
import com.denisbog.pdftranslate.pdf.Paragraph
import com.denisbog.pdftranslate.pdf.PdfEngine
import com.denisbog.pdftranslate.pdf.SentenceRun
import com.denisbog.pdftranslate.pdf.contentKey
import com.denisbog.pdftranslate.pdf.locKey
import com.denisbog.pdftranslate.pdf.resolvePageRuns
import com.denisbog.pdftranslate.pdf.resolveRun
import com.denisbog.pdftranslate.translate.translateParagraph
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

data class ActiveCard(
    val page: Int,
    val paragraphIndex: Int,
    val key: String,
    val target: String,
    val source: String,
    val size: Float,
    val lineSpacing: Float,
    val fontName: String,
    /** Location keys (page + paragraph index) of all fragments of the selected run. */
    val parts: List<Long>,
)

sealed class Stage {
    object Translating : Stage()
    data class Failed(val error: String) : Stage()
}

/**
 * One open PDF. Everything that belongs to that document — its engine, translation cache,
 * rendered pages, selection and reading position — lives here, so several documents can stay
 * open at the same time and switching back restores where the reader left off.
 */
class DocumentState(
    val name: String,
    val file: File,
    val pages: List<PageInfo>,
    val engine: PdfEngine,
    val store: TranslationStore,
) {
    val paragraphs = mutableStateMapOf<Int, List<Paragraph>>()
    val bitmaps = mutableStateMapOf<Int, ImageBitmap>()
    val errors = mutableStateMapOf<Int, String>()
    val loading = mutableStateMapOf<Int, Boolean>()
    val inFlight = HashSet<Int>()
    val wantedWidths = HashMap<Int, Int>()
    val textInFlight = HashSet<Int>()
    /** Sentence run for every loaded paragraph, keyed by [locKey]. */
    val runOf = mutableStateMapOf<Long, SentenceRun>()

    val translations = mutableStateMapOf<String, String>()
    val stages = mutableStateMapOf<String, Stage>()
    var active by mutableStateOf<ActiveCard?>(null)
    var cardVisible by mutableStateOf(false)
    // Reading position / view state: plain vars (read once when the reader composes, saved
    // when it leaves composition, so updating them while scrolling never recomposes).
    var scrollIndex = 0
    var scrollOffset = 0
    var zoom = 1f
    var panX = 0f

    val id: String get() = file.absolutePath
}

class PdfViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = SettingsStore(app)
    private val pdfDispatcher = Dispatchers.IO.limitedParallelism(1)
    private val loadingPaths = HashSet<String>()

    /** All documents currently open in this session, in the order they were opened. */
    val documents = mutableStateListOf<DocumentState>()
    /** The document shown in the reader; null shows the home screen. */
    var document by mutableStateOf<DocumentState?>(null)
    var opening by mutableStateOf(false)
    var openError by mutableStateOf<String?>(null)

    // Sidebar / properties panel state.
    var sidebarOpen by mutableStateOf(false)
    var optionsMessage by mutableStateOf<String?>(null)

    // Translation options state.
    var target by mutableStateOf(settings.target)
    var model by mutableStateOf(settings.model)
    var apiKeySet by mutableStateOf(settings.apiKey.isNotEmpty())
    var apiKeyTail by mutableStateOf(settings.keyTail())
    var lastPdfName by mutableStateOf(settings.lastPdfName)
    var themeMode by mutableStateOf(settings.themeMode)
    var lastOrientation by mutableStateOf(settings.lastOrientation)

    /** Convenience views of the active document. */
    val active: ActiveCard? get() = document?.active
    val cardVisible: Boolean get() = document?.cardVisible ?: false

    init {
        settings.lastPdfPath?.let { path ->
            val file = File(path)
            if (file.exists()) loadDocument(file, settings.lastPdfName ?: file.name)
            else settings.lastPdfPath = null
        }
    }

    private fun tid(target: String, key: String) = "$target:$key"

    fun translationFor(targetLang: String, key: String): String? =
        document?.translations?.get(tid(targetLang, key))

    fun stageFor(targetLang: String, key: String): Stage? =
        document?.stages?.get(tid(targetLang, key))

    /** Import a content URI (from the document picker or a VIEW intent) and open it as a new tab. */
    fun openUri(uri: Uri, suggestedName: String? = null) {
        viewModelScope.launch {
            opening = true
            openError = null
            try {
                val app = getApplication<Application>()
                val name = suggestedName ?: displayName(uri) ?: "document.pdf"
                val dir = File(app.filesDir, "pdfs").apply { mkdirs() }
                val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "document.pdf" }
                var targetFile = File(dir, safe)
                // Never overwrite a PDF that is currently open as another document.
                if (documents.any { it.file.absolutePath == targetFile.absolutePath }) {
                    val dot = safe.lastIndexOf('.')
                    val base = if (dot > 0) safe.substring(0, dot) else safe
                    val ext = if (dot > 0) safe.substring(dot) else ""
                    var n = 2
                    do {
                        targetFile = File(dir, "$base-$n$ext")
                        n++
                    } while (documents.any { it.file.absolutePath == targetFile.absolutePath } || targetFile.exists())
                }
                val file = withContext(Dispatchers.IO) {
                    val input = app.contentResolver.openInputStream(uri)
                        ?: error("cannot open the selected file")
                    input.use { inp -> targetFile.outputStream().use { out -> inp.copyTo(out) } }
                    targetFile
                }
                loadDocument(file, name)
            } catch (error: Exception) {
                opening = false
                openError = error.message ?: "could not open the PDF"
            }
        }
    }

    fun openFile(file: File, name: String = file.name) {
        loadDocument(file, name)
    }

    private fun displayName(uri: Uri): String? {
        val context = getApplication<Application>()
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        }.getOrNull()
    }

    private fun loadDocument(file: File, name: String) {
        val path = file.absolutePath
        documents.firstOrNull { it.file.absolutePath == path }?.let { existing ->
            switchDocument(existing)
            opening = false
            openError = null
            return
        }
        if (path in loadingPaths) return
        loadingPaths.add(path)
        opening = true
        openError = null
        viewModelScope.launch {
            val result = withContext(pdfDispatcher) {
                runCatching {
                    val loaded = PdfEngine(getApplication(), file)
                    val app = getApplication<Application>()
                    val storeFile = File(
                        File(app.filesDir, "translations"),
                        contentKey("$path:${file.length()}:${file.lastModified()}") + ".json",
                    )
                    loaded to TranslationStore(storeFile)
                }
            }
            loadingPaths.remove(path)
            result.onSuccess { (loaded, translationStore) ->
                val doc = DocumentState(name, file, loaded.pages, loaded, translationStore)
                doc.scrollIndex = settings.pageFor(path)
                    .coerceIn(0, (loaded.pages.size - 1).coerceAtLeast(0))
                doc.scrollOffset = settings.offsetFor(path)
                doc.translations.putAll(translationStore.snapshot())
                documents.add(doc)
                document = doc
                settings.lastPdfPath = path
                settings.lastPdfName = name
                lastPdfName = name
                opening = false
            }.onFailure { error ->
                opening = false
                openError = error.message ?: "could not open the PDF"
            }
        }
    }

    /** Switch the reader to another open document. */
    fun switchDocument(target: DocumentState) {
        if (documents.none { it === target }) return
        if (document === target) return
        document = target
        settings.lastPdfPath = target.file.absolutePath
        settings.lastPdfName = target.name
        lastPdfName = target.name
    }

    /** Close an open document; if it was active, fall back to a neighbour or the home screen. */
    fun closeDocument(target: DocumentState) {
        val index = documents.indexOfFirst { it === target }
        if (index < 0) return
        val wasActive = document === target
        documents.removeAt(index)
        if (wasActive) {
            val next = documents.getOrNull(index.coerceAtMost(documents.lastIndex))
            document = next
            if (next != null) {
                settings.lastPdfPath = next.file.absolutePath
                settings.lastPdfName = next.name
                lastPdfName = next.name
            } else {
                settings.lastPdfPath = null
                settings.lastPdfName = null
                lastPdfName = null
            }
        }
        viewModelScope.launch(pdfDispatcher) { runCatching { target.engine.close() } }
    }

    /** Persist and remember where the reader currently is in [doc]. */
    fun rememberReadingPosition(doc: DocumentState, page: Int, offset: Int) {
        doc.scrollIndex = page
        doc.scrollOffset = offset
        settings.saveReadingPosition(doc.file.absolutePath, page, offset)
    }

    /**
     * Render and extract one page on the background PDF dispatcher (deduplicated). When the
     * requested width is higher than the current bitmap (pinch-to-zoom), the page is rendered
     * again at the higher resolution for the visible zoom level.
     */
    fun ensurePage(doc: DocumentState, pageIndex: Int, targetWidthPx: Int) {
        if (documents.none { it === doc }) return
        val page = doc.pages.getOrNull(pageIndex) ?: return
        doc.wantedWidths[pageIndex] = targetWidthPx
        val needText = doc.paragraphs[pageIndex] == null
        val current = doc.bitmaps[pageIndex]
        val needBitmap = current == null || targetWidthPx > current.width * 1.15f
        if (!needText && !needBitmap) return
        if (!doc.inFlight.add(pageIndex)) return
        doc.loading[pageIndex] = true
        viewModelScope.launch {
            val result = withContext(pdfDispatcher) {
                runCatching {
                    val paragraphs = if (needText) doc.engine.readParagraphs(pageIndex) else null
                    val bitmap: Bitmap? = if (needBitmap) {
                        val wanted = doc.wantedWidths[pageIndex] ?: targetWidthPx
                        val scale = (wanted.toFloat() / max(page.widthPt, 1f)).coerceIn(0.5f, 4.0f)
                        doc.engine.renderPage(pageIndex, scale)
                    } else null
                    paragraphs to bitmap
                }
            }
            doc.inFlight.remove(pageIndex)
            doc.loading.remove(pageIndex)
            result.onSuccess { (paragraphs, bitmap) ->
                if (documents.none { it === doc }) return@onSuccess
                if (paragraphs != null) {
                    doc.paragraphs[pageIndex] = paragraphs
                    refreshRuns(doc, pageIndex)
                }
                if (bitmap != null) {
                    val existing = doc.bitmaps[pageIndex]
                    if (existing == null || bitmap.width >= existing.width) {
                        doc.bitmaps[pageIndex] = bitmap.asImageBitmap()
                    }
                }
                doc.errors.remove(pageIndex)
                val wanted = doc.wantedWidths[pageIndex] ?: targetWidthPx
                val have = doc.bitmaps[pageIndex]?.width ?: 0
                if (wanted > have * 1.15f) ensurePage(doc, pageIndex, wanted)
            }.onFailure { error ->
                if (documents.none { it === doc }) return@onFailure
                doc.errors[pageIndex] = error.message ?: "could not render page ${pageIndex + 1}"
            }
        }
    }

    /** Extract a page's text layer without rendering it (used for runs across a page break). */
    fun ensureTextPage(doc: DocumentState, pageIndex: Int) {
        if (documents.none { it === doc }) return
        if (pageIndex !in doc.pages.indices) return
        if (doc.paragraphs[pageIndex] != null) return
        if (doc.inFlight.contains(pageIndex)) return
        if (!doc.textInFlight.add(pageIndex)) return
        viewModelScope.launch {
            val result = withContext(pdfDispatcher) {
                runCatching { doc.engine.readParagraphs(pageIndex) }
            }
            doc.textInFlight.remove(pageIndex)
            result.onSuccess { paragraphs ->
                if (documents.none { it === doc }) return@onSuccess
                doc.paragraphs[pageIndex] = paragraphs
                refreshRuns(doc, pageIndex)
            }
        }
    }

    /**
     * Recompute sentence runs for [page] and its neighbours so a paragraph cut by a column or
     * page break is highlighted and translated as one unit.
     */
    private fun refreshRuns(doc: DocumentState, page: Int) {
        if (documents.none { it === doc }) return
        val loaded: Map<Int, List<Paragraph>> = doc.paragraphs
        for (p in listOf(page - 1, page, page + 1)) {
            if (p !in doc.pages.indices) continue
            if (doc.paragraphs[p] == null) continue
            val runs = resolvePageRuns(loaded, p)
            for ((loc, run) in runs) doc.runOf[loc] = run
        }
        val card = doc.active
        if (card != null) {
            val updated = resolveRun(loaded, card.page, card.paragraphIndex)
            if (updated != null) {
                val newParts = updated.parts.map { locKey(it.page, it.paragraphIndex) }
                if (updated.key != card.key || newParts != card.parts) {
                    doc.active = card.copy(key = updated.key, source = updated.text, parts = newParts)
                }
            }
        }
    }

    private fun ensureNeighbourText(doc: DocumentState, pageIndex: Int) {
        ensureTextPage(doc, pageIndex - 1)
        ensureTextPage(doc, pageIndex + 1)
    }

    /** Drop a page's bitmap when its list item leaves composition, to keep memory bounded. */
    fun releaseBitmap(doc: DocumentState, pageIndex: Int) {
        doc.bitmaps.remove(pageIndex)
        doc.wantedWidths.remove(pageIndex)
    }

    private fun cardFor(doc: DocumentState, pageIndex: Int, paragraphIndex: Int, paragraph: Paragraph): ActiveCard {
        val run = resolveRun(doc.paragraphs, pageIndex, paragraphIndex)
        val key = run?.key ?: contentKey(paragraph.text)
        val source = run?.text ?: paragraph.text
        val parts = run?.parts?.map { locKey(it.page, it.paragraphIndex) }
            ?: listOf(locKey(pageIndex, paragraphIndex))
        return ActiveCard(
            pageIndex,
            paragraphIndex,
            key,
            target,
            source,
            paragraph.size,
            paragraph.lineSpacing,
            paragraph.fontName,
            parts,
        )
    }

    /** Tap on a paragraph: select it (and open its card if a translation is already known). */
    fun selectParagraph(pageIndex: Int, paragraphIndex: Int, paragraph: Paragraph) {
        val doc = document ?: return
        val card = cardFor(doc, pageIndex, paragraphIndex, paragraph)
        doc.active = card
        val id = tid(card.target, card.key)
        doc.cardVisible = doc.translations[id] != null || doc.stages[id] != null
        ensureNeighbourText(doc, pageIndex)
    }

    /** Long press on a paragraph: select it, open the card and translate it via Mistral. */
    fun translateParagraph(pageIndex: Int, paragraphIndex: Int, paragraph: Paragraph) {
        val doc = document ?: return
        val card = cardFor(doc, pageIndex, paragraphIndex, paragraph)
        doc.active = card
        doc.cardVisible = true
        val key = card.key
        val targetLang = card.target
        val id = tid(targetLang, key)
        ensureNeighbourText(doc, pageIndex)
        if (doc.translations[id] != null) return
        if (doc.stages[id] is Stage.Translating) return
        val keyText = settings.apiKey
        if (keyText.isEmpty()) {
            doc.active = null
            doc.cardVisible = false
            optionsMessage = "Set your Mistral API key to translate. Translation uses Mistral only."
            sidebarOpen = true
            return
        }
        doc.stages[id] = Stage.Translating
        val modelId = model
        val jobDoc = doc
        val jobStore = doc.store
        val sourceText = card.source
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { translateParagraph(keyText, modelId, sourceText, targetLang) }
            }
            result.onSuccess { translation ->
                if (translation.isNotBlank()) {
                    jobStore.put(targetLang, key, translation)
                    if (documents.none { it === jobDoc }) return@onSuccess
                    jobDoc.translations[id] = translation
                    if (jobDoc.stages[id] is Stage.Translating) jobDoc.stages.remove(id)
                } else if (documents.none { it === jobDoc }) {
                    return@onSuccess
                } else {
                    jobDoc.stages[id] = Stage.Failed("The model returned nothing")
                }
            }.onFailure { error ->
                if (documents.none { it === jobDoc }) return@onFailure
                jobDoc.stages[id] = Stage.Failed(error.message ?: "translation failed")
            }
        }
    }

    fun retryActive() {
        val doc = document ?: return
        val card = doc.active ?: return
        doc.stages.remove(tid(card.target, card.key))
        val paragraph = doc.paragraphs[card.page]?.getOrNull(card.paragraphIndex) ?: return
        translateParagraph(card.page, card.paragraphIndex, paragraph)
    }

    /** Close the translation card but keep the selected paragraph marked. */
    fun closeCard() {
        document?.cardVisible = false
    }

    /** Deselect the paragraph and close the card. */
    fun clearSelection() {
        val doc = document ?: return
        doc.active = null
        doc.cardVisible = false
    }

    fun chooseTarget(code: String) {
        if (code == target) return
        target = code
        settings.target = code
        optionsMessage = null
        for (doc in documents) {
            doc.active = null
            doc.cardVisible = false
        }
    }

    fun chooseModel(id: String) {
        model = id
        settings.model = id
    }

    fun chooseTheme(mode: ThemeMode) {
        themeMode = mode
        settings.themeMode = mode
    }


    /** Called when the phone's physical orientation changes in Auto mode. */
    fun rememberDeviceOrientation(mode: DisplayMode) {
        if (mode == DisplayMode.Auto) return
        if (lastOrientation != mode) {
            lastOrientation = mode
            settings.lastOrientation = mode
        }
    }

    fun saveApiKey(key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return
        settings.apiKey = trimmed
        apiKeySet = true
        apiKeyTail = settings.keyTail()
        optionsMessage = null
    }

    fun clearApiKey() {
        settings.apiKey = ""
        apiKeySet = false
        apiKeyTail = null
        optionsMessage = "API key removed"
    }

    fun openSidebar() {
        optionsMessage = null
        sidebarOpen = true
    }

    fun closeSidebar() {
        sidebarOpen = false
        optionsMessage = null
    }

    override fun onCleared() {
        super.onCleared()
        val open = documents.toList()
        documents.clear()
        document = null
        for (doc in open) runCatching { doc.engine.close() }
    }
}
