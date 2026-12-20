package com.mediax.browser.privacy

import com.mediax.browser.domain.SearchEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Fetches live autocomplete suggestions from the user's selected search engine
 * with strict timeouts and graceful offline fallback.
 */
object SearchSuggestionsClient {

    private val client = OkHttpClient.Builder()
        .connectTimeout(2500, TimeUnit.MILLISECONDS)
        .readTimeout(2500, TimeUnit.MILLISECONDS)
        .callTimeout(3000, TimeUnit.MILLISECONDS)
        .build()

    suspend fun fetchSuggestions(query: String, engine: SearchEngine): List<String> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.length < 2) return@withContext emptyList()
        val url = engine.buildSuggestionUrl(trimmed) ?: return@withContext emptyList()

        try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json, text/plain, */*")
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext emptyList()
                val body = response.body?.string().orEmpty()
                parseSuggestions(body, engine)
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun parseSuggestions(raw: String, engine: SearchEngine): List<String> {
        if (raw.isBlank()) return emptyList()
        return try {
            val trimmed = raw.trim()
            val results = mutableListOf<String>()
            if (trimmed.startsWith("[")) {
                // OpenSearch array format used by Google, Bing, DuckDuckGo, Yahoo fxjson: ["query", ["s1", "s2", ...]]
                val root = JSONArray(trimmed)
                if (root.length() >= 2 && root.opt(1) is JSONArray) {
                    val items = root.getJSONArray(1)
                    for (i in 0 until minOf(items.length(), 6)) {
                        val value = items.optString(i).trim()
                        if (value.isNotEmpty()) results.add(value)
                    }
                }
            } else if (trimmed.startsWith("{") && engine == SearchEngine.BRAVE) {
                val root = JSONObject(trimmed)
                val items = root.optJSONArray("results")
                if (items != null) {
                    for (i in 0 until minOf(items.length(), 6)) {
                        val obj = items.optJSONObject(i)
                        val value = obj?.optString("q").orEmpty().ifBlank { items.optString(i) }.trim()
                        if (value.isNotEmpty()) results.add(value)
                    }
                }
            }
            results.distinct()
        } catch (_: Exception) {
            emptyList()
        }
    }
}
