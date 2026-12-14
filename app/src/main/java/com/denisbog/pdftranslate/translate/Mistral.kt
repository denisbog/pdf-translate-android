package com.denisbog.pdftranslate.translate

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

data class Language(val code: String, val label: String)

val LANGUAGES = listOf(
    Language("en", "English"),
    Language("de", "Deutsch"),
    Language("fr", "Français"),
    Language("es", "Español"),
    Language("it", "Italiano"),
    Language("pt", "Português"),
    Language("nl", "Nederlands"),
    Language("pl", "Polski"),
    Language("ru", "Русский"),
    Language("uk", "Українська"),
    Language("tr", "Türkçe"),
)

/** Mistral is the only translation backend; these are the two La Plateforme models. */
data class MistralModel(val id: String, val label: String, val apiModel: String)

val MISTRAL_MODELS = listOf(
    MistralModel("vibe:mistral-large", "Mistral Large", "mistral-large-latest"),
    MistralModel("vibe:mistral-small", "Mistral Small", "mistral-small-latest"),
)

fun languageName(code: String): String = when (code.substringBefore('-').substringBefore('_')) {
    "de" -> "Deutsch"
    "en" -> "English"
    "fr" -> "Francais"
    "es" -> "Espanol"
    "it" -> "Italiano"
    "nl" -> "Nederlands"
    "pl" -> "Polski"
    "pt" -> "Portugues"
    "tr" -> "Turkce"
    "ru" -> "Russkiy"
    "uk" -> "Ukrainskiy"
    else -> code
}

fun mistralModel(id: String): MistralModel =
    MISTRAL_MODELS.firstOrNull { it.id == id } ?: MISTRAL_MODELS.first()

/** Split a paragraph into sentences, so a long paragraph cannot drift or get summarised. */
fun splitSentences(text: String): List<String> {
    val out = ArrayList<String>()
    val current = StringBuilder()
    for ((i, c) in text.withIndex()) {
        if (c == '\n') {
            val trimmed = current.toString().trim()
            if (trimmed.isNotEmpty()) out.add(trimmed)
            current.clear()
            continue
        }
        current.append(c)
        // A dot leader (contiguous dots or spaced ". . . .") is not a sentence stop.
        fun prevNonSpace(index: Int): Char? {
            var j = index - 1
            while (j >= 0 && text[j].isWhitespace()) j--
            return if (j >= 0) text[j] else null
        }
        fun nextNonSpace(index: Int): Char? {
            var j = index + 1
            while (j < text.length && text[j].isWhitespace()) j++
            return if (j < text.length) text[j] else null
        }
        val dotRun = c == '.' && (prevNonSpace(i) == '.' || nextNonSpace(i) == '.')
        val ends = (c == '.' && !dotRun) || c == '!' || c == '?' || c == '…'
        val nextIsSpace = i + 1 >= text.length || text[i + 1].isWhitespace()
        val number = c == '.' && i > 0 && text[i - 1].isDigit() && i + 1 < text.length && text[i + 1].isDigit()
        if (ends && nextIsSpace && !number) {
            val trimmed = current.toString().trim()
            if (trimmed.isNotEmpty()) out.add(trimmed)
            current.clear()
        }
    }
    val trimmed = current.toString().trim()
    if (trimmed.isNotEmpty()) out.add(trimmed)
    return out
}

/** Parse numbered lines (`1. ...`) from a model answer; null when the count does not match. */
fun parseNumbered(text: String, expected: Int): List<String>? {
    val out = ArrayList<String>()
    for (raw in text.lines()) {
        val line = raw.trim()
        if (line.isEmpty()) continue
        var index: Int? = null
        var rest = line
        val dot = line.indexOf('.')
        if (dot > 0) {
            val head = line.substring(0, dot).trim()
            val n = head.toIntOrNull()
            if (n != null) {
                index = n
                rest = line.substring(dot + 1).trim()
            }
        }
        if (index != null && index == out.size + 1) {
            out.add(rest)
        } else if (out.isNotEmpty()) {
            out[out.size - 1] = out[out.size - 1] + " " + rest
        } else {
            out.add(rest)
        }
    }
    if (out.size > expected) {
        while (out.size > expected) out.removeAt(out.size - 1)
    }
    return if (out.size == expected && out.all { it.trim().isNotEmpty() }) out else null
}

/** Translate one numbered batch through Mistral's chat completions endpoint. */
fun translateBatch(
    apiKey: String,
    model: MistralModel,
    sentences: List<String>,
    targetName: String,
): List<String> {
    if (sentences.isEmpty()) return emptyList()
    val numbered = sentences.mapIndexed { index, line -> "${index + 1}. $line" }.joinToString("\n")
    val system = "You are a professional translator. Translate each numbered line into $targetName. " +
        "Keep the numbering: output exactly ${sentences.size} lines, one translation per line, and nothing else. " +
        "Never copy the source text, never merge or split lines. If a line is already in " +
        "$targetName, copy it unchanged."

    val body = JSONObject().apply {
        put("model", model.apiModel)
        put("messages", JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", system))
            put(JSONObject().put("role", "user").put("content", numbered))
        })
        put("temperature", 0.2)
        // Mistral's large model reasons before answering; keep the reasoning effort low and
        // leave room for both the thinking trace and the translation.
        if (model.apiModel.startsWith("mistral-large")) put("reasoning_effort", "low")
        put("max_tokens", 2048 + 200 * sentences.size)
    }

    val connection = (URL("https://api.mistral.ai/v1/chat/completions").openConnection() as HttpURLConnection).apply {
        requestMethod = "POST"
        connectTimeout = 20_000
        readTimeout = 120_000
        doOutput = true
        setRequestProperty("Authorization", "Bearer ${apiKey.trim()}")
        setRequestProperty("Content-Type", "application/json")
        setRequestProperty("User-Agent", "pdf-translate-android/0.1")
    }
    try {
        connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
        val code = connection.responseCode
        val stream = if (code in 200..299) connection.inputStream else connection.errorStream
        val raw = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
        if (code !in 200..299) {
            val parsed = runCatching { JSONObject(raw) }.getOrNull()
            val message = parsed?.optString("message")?.takeIf { it.isNotBlank() }
                ?: parsed?.optString("detail")?.takeIf { it.isNotBlank() }
                ?: raw.take(200)
            throw IOException("Mistral API error $code" + if (message.isNotBlank()) ": $message" else "")
        }
        val message = JSONObject(raw)
            .optJSONArray("choices")
            ?.optJSONObject(0)
            ?.optJSONObject("message")
            ?: throw IOException("Mistral returned no choices")
        val content = messageContent(message)
            ?: throw IOException("Mistral returned no translation text")
        return parseNumbered(content, sentences.size)
            ?: throw IOException("Mistral did not return ${sentences.size} numbered lines: ${content.take(200)}")
    } finally {
        connection.disconnect()
    }
}

/**
 * The assistant content: newer Mistral models (mistral-large-latest) return an array of
 * `thinking` and `text` parts; older/short answers return a plain string. Only the `text`
 * parts are the translation — the reasoning trace is dropped.
 */
private fun messageContent(message: JSONObject): String? {
    val value = message.opt("content") ?: return null
    if (value is String) return value.takeIf { it.isNotBlank() }
    if (value is JSONArray) {
        val parts = ArrayList<String>()
        for (i in 0 until value.length()) {
            val item = value.optJSONObject(i) ?: continue
            val type = item.optString("type")
            if (type == "thinking" || type == "reasoning") continue
            val text = item.optString("text").ifEmpty { item.optString("content") }
            if (text.isNotBlank()) parts.add(text)
        }
        return parts.joinToString("\n").takeIf { it.isNotBlank() }
    }
    return value.toString().takeIf { it.isNotBlank() }
}

/** Translate one paragraph sentence by sentence in small numbered batches, like the desktop app. */
fun translateParagraph(apiKey: String, modelId: String, text: String, target: String): String {
    val sentences = splitSentences(text)
    if (sentences.isEmpty()) return ""
    val model = mistralModel(modelId)
    val targetName = languageName(target)
    val out = ArrayList<String>()
    for (batch in sentences.chunked(5)) {
        try {
            out.addAll(translateBatch(apiKey, model, batch, targetName))
        } catch (first: Exception) {
            // Fall back to one sentence at a time, which is more reliable for a picky answer.
            for (sentence in batch) {
                try {
                    out.addAll(translateBatch(apiKey, model, listOf(sentence), targetName))
                } catch (_: Exception) {
                    throw first
                }
            }
        }
    }
    return out.joinToString(" ").trim().split(Regex("\\s+")).filter { it.isNotEmpty() }.joinToString(" ")
}
