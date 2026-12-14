package com.example.companion2

import android.util.Base64
import android.util.Log
import java.util.concurrent.TimeUnit
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

class GeminiHttpException(val statusCode: Int, message: String) : Exception(message)

// One-off questions to a Gemini text model (not the live voice conversation): Orbit's daily
// homework, and picking out which photo shows your computer screen. Call from a background thread.
object GeminiText {
    private val client = OkHttpClient.Builder()
        .readTimeout(90, TimeUnit.SECONDS)  // searching and writing can take a while
        .build()
    @Volatile private var model: String? = null

    // Every model this key can call generateContent on. Looked up once.
    @Volatile private var names: List<String>? = null
    @Volatile private var cachedKey: String? = null
    @Volatile var lastStatusCode: Int = 0
    @Volatile var lastError: String? = null
    @Volatile var onQuotaExceeded: (() -> Unit)? = null

    fun resetCache() {
        model = null
        names = null
        cachedKey = null
        lastError = null
    }

    private fun checkKeyChanged(key: String) {
        if (cachedKey != key) {
            resetCache()
            cachedKey = key
        }
    }

    private fun normalizeModel(name: String): String =
        if (name.startsWith("models/")) name else "models/$name"

    fun modelNames(key: String): List<String> {
        checkKeyChanged(key)
        names?.let { return it }
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200")
            .header("x-goog-api-key", key)
            .build()
        val found = client.newCall(request).execute().use { response ->
            lastStatusCode = response.code
            if (response.code == 429) {
                onQuotaExceeded?.invoke()
            }
            if (!response.isSuccessful) {
                val errorBody = response.body?.string().orEmpty()
                val googleMsg = runCatching {
                    JSONObject(errorBody).optJSONObject("error")?.optString("message")
                }.getOrNull()?.ifBlank { null }
                val msg = googleMsg ?: errorBody.ifBlank { response.message }
                throw GeminiHttpException(response.code, "HTTP ${response.code}: $msg")
            }
            val models = JSONObject(response.body?.string().orEmpty()).optJSONArray("models") ?: JSONArray()
            (0 until models.length()).map { models.getJSONObject(it) }
                .filter { m ->
                    val methods = m.optJSONArray("supportedGenerationMethods") ?: JSONArray()
                    (0 until methods.length()).any { methods.getString(it) == "generateContent" }
                }
                .map { it.getString("name") }
        }
        names = found
        return found
    }

    // A current text model this key can use: active fast model (gemini-4-neon by default,
    // fallback gemini-3.8-flash on HTTP 404).
    fun model(key: String): String {
        checkKeyChanged(key)
        model?.let { return it }
        val chosen = "gemini-4-neon"
        model = chosen
        return chosen
    }

    // A text question; throws an explicit exception containing HTTP code and Google's error message on failure.
    fun askOrThrow(key: String, prompt: String, withSearch: Boolean = false): String =
        generateOrThrow(key, JSONArray().put(JSONObject().put("text", prompt)), withSearch)

    // A text question; returns the answer, or null if Google refused the request
    fun ask(key: String, prompt: String, withSearch: Boolean = false): String? {
        return try {
            askOrThrow(key, prompt, withSearch)
        } catch (e: Exception) {
            lastError = e.message
            Log.w("Orbit", "Gemini request refused: ${e.message}", e)
            null
        }
    }

    // A question about some photos (JPEGs, shown to the model numbered in order)
    fun askAboutPhotos(key: String, prompt: String, photos: List<ByteArray>): String? {
        val parts = JSONArray()
        photos.forEachIndexed { i, photo ->
            parts.put(JSONObject().put("text", "Photo ${i + 1}:"))
            parts.put(
                JSONObject().put(
                    "inline_data", JSONObject()
                        .put("mime_type", "image/jpeg")
                        .put("data", Base64.encodeToString(photo, Base64.NO_WRAP))
                )
            )
        }
        parts.put(JSONObject().put("text", prompt))
        return try {
            generateOrThrow(key, parts, withSearch = false)
        } catch (e: Exception) {
            lastError = e.message
            Log.w("Orbit", "Gemini photo request refused: ${e.message}", e)
            null
        }
    }

    private fun generateOrThrow(key: String, parts: JSONArray, withSearch: Boolean): String {
        val currentModel = model(key)
        val tried = mutableSetOf<String>()

        fun tryModel(targetModel: String): String? {
            val norm = normalizeModel(targetModel)
            if (!tried.add(norm)) return null
            val result = executeGenerate(key, targetModel, parts, withSearch)
            model = targetModel
            return result
        }

        var lastHttpException: GeminiHttpException? = null

        // 1. Appel initial avec le modèle actuel
        try {
            tryModel(currentModel)?.let { return it }
        } catch (e: GeminiHttpException) {
            if (e.statusCode != 404) throw e
            lastHttpException = e
            Log.w("Orbit", "Model $currentModel returned 404, trying fallback chain")
        }

        // 2. Chaîne de repli parmi les candidats statiques
        val defaultCandidates = listOf("gemini-4-neon", "gemini-4-hydrogen", "gemini-3.8-flash")
        for (candidate in defaultCandidates) {
            try {
                tryModel(candidate)?.let { return it }
            } catch (e: GeminiHttpException) {
                if (e.statusCode != 404) throw e
                lastHttpException = e
                Log.w("Orbit", "Fallback model $candidate returned 404")
            }
        }

        // 3. Découverte dynamique via modelNames(key)
        val discoveredNames = runCatching { modelNames(key) }.getOrDefault(emptyList())
        val (preferred, others) = discoveredNames.partition { name ->
            val lower = name.lowercase()
            lower.contains("gemini") &&
                !lower.contains("embedding") &&
                !lower.contains("image") &&
                !lower.contains("tts") &&
                !lower.contains("live")
        }
        val orderedDiscovered = preferred + others

        for (discModel in orderedDiscovered) {
            try {
                tryModel(discModel)?.let { return it }
            } catch (e: GeminiHttpException) {
                if (e.statusCode != 404) throw e
                lastHttpException = e
                Log.w("Orbit", "Discovered model $discModel returned 404")
            }
        }

        throw lastHttpException ?: GeminiHttpException(404, "HTTP 404: No available Gemini model found")
    }

    private fun executeGenerate(key: String, modelName: String, parts: JSONArray, withSearch: Boolean): String {
        val body = JSONObject().put(
            "contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts))
        )
        if (withSearch) body.put("tools", JSONArray().put(JSONObject().put("googleSearch", JSONObject())))
        val request = Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/${normalizeModel(modelName)}:generateContent")
            .header("x-goog-api-key", key)
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        client.newCall(request).execute().use { response ->
            lastStatusCode = response.code
            if (response.code == 429) {
                onQuotaExceeded?.invoke()
            }
            if (!response.isSuccessful) {
                val errorBody = response.body?.string().orEmpty()
                val googleMsg = runCatching {
                    JSONObject(errorBody).optJSONObject("error")?.optString("message")
                }.getOrNull()?.ifBlank { null }
                val msg = googleMsg ?: errorBody.ifBlank { response.message }
                throw GeminiHttpException(response.code, "HTTP ${response.code}: $msg")
            }
            val responseStr = response.body?.string().orEmpty()
            val candidates = JSONObject(responseStr).optJSONArray("candidates")
            val content = candidates?.optJSONObject(0)?.optJSONObject("content")
            val partsArray = content?.optJSONArray("parts")
                ?: throw IllegalStateException("aucune réponse dans le contenu Gemini")
            val answer = (0 until partsArray.length()).joinToString("") { partsArray.getJSONObject(it).optString("text") }
            if (answer.isEmpty()) {
                throw IllegalStateException("aucune réponse texte de Gemini")
            }
            return answer
        }
    }
}
