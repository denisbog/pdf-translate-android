package com.denisbog.pdftranslate.data

import android.content.Context

/** How the app picks its light/dark colour scheme. */
enum class ThemeMode(val label: String) {
    System("System"),
    Light("Light"),
    Dark("Dark"),
}

/** How the app picks portrait/landscape; the choice is remembered between launches. */
enum class DisplayMode(val label: String) {
    Auto("Auto"),
    Portrait("Portrait"),
    Landscape("Landscape"),
}

/** Everything remembered between launches, in the app's private SharedPreferences. */
class SettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("pdf_translate", Context.MODE_PRIVATE)

    var apiKey: String
        get() = prefs.getString(KEY_API, "")?.trim().orEmpty()
        set(value) = prefs.edit().putString(KEY_API, value.trim()).apply()

    var target: String
        get() = prefs.getString(KEY_TARGET, "en") ?: "en"
        set(value) = prefs.edit().putString(KEY_TARGET, value).apply()

    var model: String
        get() = prefs.getString(KEY_MODEL, "vibe:mistral-small") ?: "vibe:mistral-small"
        set(value) = prefs.edit().putString(KEY_MODEL, value).apply()

    var lastPdfPath: String?
        get() = prefs.getString(KEY_LAST_PDF, null)
        set(value) = prefs.edit().apply {
            if (value == null) remove(KEY_LAST_PDF) else putString(KEY_LAST_PDF, value)
        }.apply()

    var lastPdfName: String?
        get() = prefs.getString(KEY_LAST_NAME, null)
        set(value) = prefs.edit().putString(KEY_LAST_NAME, value).apply()

    var themeMode: ThemeMode
        get() = prefs.getString(KEY_THEME, null)
            ?.let { name -> ThemeMode.entries.firstOrNull { it.name == name } }
            ?: ThemeMode.System
        set(value) = prefs.edit().putString(KEY_THEME, value.name).apply()


    /** Last device orientation observed while in Auto mode (Portrait/Landscape). */
    var lastOrientation: DisplayMode?
        get() = prefs.getString(KEY_LAST_ORIENTATION, null)
            ?.let { name -> DisplayMode.entries.firstOrNull { it.name == name && it != DisplayMode.Auto } }
        set(value) = prefs.edit().apply {
            if (value == null || value == DisplayMode.Auto) remove(KEY_LAST_ORIENTATION)
            else putString(KEY_LAST_ORIENTATION, value.name)
        }.apply()
    /** Last reading page/offset for a document path, persisted across app restarts. */
    fun pageFor(path: String): Int = prefs.getInt(pageKey(path), 0).coerceAtLeast(0)

    fun offsetFor(path: String): Int = prefs.getInt(offsetKey(path), 0).coerceAtLeast(0)

    fun saveReadingPosition(path: String, page: Int, offset: Int) {
        prefs.edit()
            .putInt(pageKey(path), page.coerceAtLeast(0))
            .putInt(offsetKey(path), offset.coerceAtLeast(0))
            .apply()
    }

    private fun pageKey(path: String) = "page:$path"
    private fun offsetKey(path: String) = "offset:$path"

    fun keyTail(): String? {
        val key = apiKey
        if (key.isEmpty()) return null
        return key.takeLast(2)
    }

    private companion object {
        const val KEY_API = "mistral_api_key"
        const val KEY_TARGET = "target"
        const val KEY_MODEL = "model"
        const val KEY_LAST_PDF = "last_pdf_path"
        const val KEY_LAST_NAME = "last_pdf_name"
        const val KEY_THEME = "theme_mode"
        const val KEY_LAST_ORIENTATION = "last_orientation"
    }
}
