package com.denisbog.pdftranslate

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.denisbog.pdftranslate.data.SettingsStore
import com.denisbog.pdftranslate.data.TranslationStore
import com.denisbog.pdftranslate.pdf.PageInfo
import com.denisbog.pdftranslate.pdf.Paragraph
import com.denisbog.pdftranslate.pdf.PdfEngine
import com.denisbog.pdftranslate.pdf.contentKey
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
)

sealed class Stage {
    object Translating : Stage()
    data class Failed(val error: String) : Stage()
}

class DocumentState(
    val name: String,
    val file: File,
    val pages: List<PageInfo>,
) {
    val paragraphs = mutableStateMapOf<Int, List<Paragraph>>()
    val bitmaps = mutableStateMapOf<Int, ImageBitmap>()
    val errors = mutableStateMapOf<Int, String>()
    val loading = mutableStateMapOf<Int, Boolean>()
    val inFlight = HashSet<Int>()
}

class PdfViewModel(app: Application) : AndroidViewModel(app) {
    private val settings = SettingsStore(app)
    private val pdfDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var engine: PdfEngine? = null
    private var store: TranslationStore? = null

    var document by mutableStateOf<DocumentState?>(null)
    var opening by mutableStateOf(false)
    var openError by mutableStateOf<String?>(null)

    // Translation options state.
    var optionsOpen by mutableStateOf(false)
    var optionsMessage by mutableStateOf<String?>(null)
    var target by mutableStateOf(settings.target)
    var model by mutableStateOf(settings.model)
    var apiKeySet by mutableStateOf(settings.apiKey.isNotEmpty())
    var apiKeyTail by mutableStateOf(settings.keyTail())
    var lastPdfName by mutableStateOf(settings.lastPdfName)

    // Translation state, keyed by "<target>:<contentKey>".
    val translations = mutableStateMapOf<String, String>()
    val stages = mutableStateMapOf<String, Stage>()
    var active by mutableStateOf<ActiveCard?>(null)

    init {
        settings.lastPdfPath?.let { path ->
            val file = File(path)
            if (file.exists()) loadDocument(file, settings.lastPdfName ?: file.name)
            else settings.lastPdfPath = null
        }
    }

    private fun tid(target: String, key: String) = "$target:$key"

    fun translationFor(targetLang: String, key: String): String? = translations[tid(targetLang, key)]

    fun stageFor(targetLang: String, key: String): Stage? = stages[tid(targetLang, key)]

    /** Import a content URI (from the document picker or a VIEW intent) into app storage. */
    fun openUri(uri: Uri, suggestedName: String? = null) {
        viewModelScope.launch {
            opening = true
            openError = null
            try {
                val context = getApplication<Application>()
                val name = suggestedName ?: displayName(uri) ?: "document.pdf"
                val file = withContext(Dispatchers.IO) {
                    val dir = File(context.filesDir, "pdfs").apply { mkdirs() }
                    val safe = name.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank { "document.pdf" }
                    val targetFile = File(dir, safe)
                    val input = context.contentResolver.openInputStream(uri)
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
        opening = true
        openError = null
        closeEngine()
        document = null
        active = null
        stages.clear()
        translations.clear()
        viewModelScope.launch {
            val result = withContext(pdfDispatcher) {
                runCatching { PdfEngine(getApplication(), file) }
            }
            result.onSuccess { loaded ->
                engine = loaded
                val storeFile = File(File(getApplication<Application>().filesDir, "translations"),
                    contentKey(file.absolutePath + ":" + file.length() + ":" + file.lastModified()) + ".json")
                val translationStore = TranslationStore(storeFile)
                store = translationStore
                translations.clear()
                translations.putAll(translationStore.snapshot())
                document = DocumentState(name, file, loaded.pages)
                settings.lastPdfPath = file.absolutePath
                settings.lastPdfName = name
                lastPdfName = name
                opening = false
            }.onFailure { error ->
                opening = false
                openError = error.message ?: "could not open the PDF"
            }
        }
    }

    private fun closeEngine() {
        engine?.let { close -> viewModelScope.launch(pdfDispatcher) { runCatching { close.close() } } }
        engine = null
        store = null
    }

    /** Render and extract one page on the background PDF dispatcher (deduplicated). */
    fun ensurePage(pageIndex: Int, targetWidthPx: Int) {
        val doc = document ?: return
        val engine = engine ?: return
        val page = doc.pages.getOrNull(pageIndex) ?: return
        val needText = doc.paragraphs[pageIndex] == null
        val needBitmap = doc.bitmaps[pageIndex] == null
        if (!needText && !needBitmap) return
        if (!doc.inFlight.add(pageIndex)) return
        doc.loading[pageIndex] = true
        viewModelScope.launch {
            val result = withContext(pdfDispatcher) {
                runCatching {
                    val paragraphs = if (needText) engine.readParagraphs(pageIndex) else null
                    val bitmap: Bitmap? = if (needBitmap) {
                        val scale = (targetWidthPx.toFloat() / max(page.widthPt, 1f)).coerceIn(0.5f, 2.8f)
                        engine.renderPage(pageIndex, scale)
                    } else null
                    paragraphs to bitmap
                }
            }
            doc.inFlight.remove(pageIndex)
            doc.loading.remove(pageIndex)
            result.onSuccess { (paragraphs, bitmap) ->
                if (paragraphs != null) doc.paragraphs[pageIndex] = paragraphs
                if (bitmap != null && document === doc) doc.bitmaps[pageIndex] = bitmap.asImageBitmap()
            }.onFailure { error ->
                doc.errors[pageIndex] = error.message ?: "could not render page ${pageIndex + 1}"
            }
        }
    }

    /** Drop a page's bitmap when its list item leaves composition, to keep memory bounded. */
    fun releaseBitmap(pageIndex: Int) {
        val doc = document ?: return
        doc.bitmaps.remove(pageIndex)
    }

    /** The reader tapped a paragraph: translate it (or show its cached translation). */
    fun tapParagraph(pageIndex: Int, paragraphIndex: Int, paragraph: Paragraph) {
        val key = contentKey(paragraph.text)
        val targetLang = target
        val id = tid(targetLang, key)
        active = ActiveCard(pageIndex, paragraphIndex, key, targetLang, paragraph.text, paragraph.size, paragraph.lineSpacing)
        if (translations[id] != null) return
        if (stages[id] is Stage.Translating) return
        val keyText = settings.apiKey
        if (keyText.isEmpty()) {
            active = null
            optionsMessage = "Set your Mistral API key to translate. Translation uses Mistral only."
            optionsOpen = true
            return
        }
        stages[id] = Stage.Translating
        val modelId = model
        val jobDoc = document
        val jobStore = store
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching { translateParagraph(keyText, modelId, paragraph.text, targetLang) }
            }
            result.onSuccess { translation ->
                if (translation.isNotBlank()) {
                    jobStore?.put(targetLang, key, translation)
                    if (document === jobDoc) {
                        translations[id] = translation
                        if (stages[id] is Stage.Translating) stages.remove(id)
                    }
                } else if (document === jobDoc) {
                    stages[id] = Stage.Failed("The model returned nothing")
                }
            }.onFailure { error ->
                if (document === jobDoc) {
                    stages[id] = Stage.Failed(error.message ?: "translation failed")
                }
            }
        }
    }

    fun retryActive() {
        val card = active ?: return
        stages.remove(tid(card.target, card.key))
        val doc = document ?: return
        val paragraph = doc.paragraphs[card.page]?.getOrNull(card.paragraphIndex) ?: return
        tapParagraph(card.page, card.paragraphIndex, paragraph)
    }

    fun closeCard() {
        active = null
    }

    fun chooseTarget(code: String) {
        if (code == target) return
        target = code
        settings.target = code
        optionsMessage = null
        active = null
    }

    fun chooseModel(id: String) {
        model = id
        settings.model = id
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

    fun openOptions() {
        optionsMessage = null
        optionsOpen = true
    }

    fun closeOptions() {
        optionsOpen = false
        optionsMessage = null
    }

    override fun onCleared() {
        super.onCleared()
        val e = engine
        engine = null
        runCatching { e?.close() }
    }
}
