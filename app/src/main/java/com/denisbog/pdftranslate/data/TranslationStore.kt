package com.denisbog.pdftranslate.data

import org.json.JSONObject
import java.io.File

/**
 * Per-document translation cache, keyed by target language and the paragraph's content key,
 * so reopening a PDF (or switching language back) never asks Mistral twice.
 */
class TranslationStore(private val file: File) {
    private val entries = JSONObject()
    private val lock = Any()

    init {
        runCatching {
            if (file.exists()) {
                val root = JSONObject(file.readText())
                val saved = root.optJSONObject("entries")
                if (saved != null) {
                    for (key in saved.keys()) entries.put(key, saved.optString(key))
                }
            }
        }
    }

    private fun id(target: String, key: String) = "$target:$key"

    fun get(target: String, key: String): String? = synchronized(lock) {
        entries.optString(id(target, key)).takeIf { it.isNotEmpty() }
    }

    fun snapshot(): Map<String, String> = synchronized(lock) {
        val out = HashMap<String, String>()
        val names = entries.keys()
        while (names.hasNext()) {
            val name = names.next()
            out[name] = entries.optString(name)
        }
        out
    }

    fun put(target: String, key: String, translation: String) {
        synchronized(lock) {
            entries.put(id(target, key), translation)
            save()
        }
    }

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            val root = JSONObject().put("entries", entries)
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(root.toString())
            if (file.exists()) file.delete()
            tmp.renameTo(file)
        }
    }
}
