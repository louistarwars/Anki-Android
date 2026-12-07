// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import androidx.annotation.VisibleForTesting
import com.ichi2.anki.web.HttpFetcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import timber.log.Timber
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * An error response of the Notion API, after the retries.
 * @param code the Notion error code, for example `object_not_found` or `unauthorized`
 */
class NotionApiException(
    val status: Int,
    val code: String?,
    message: String?,
) : Exception("Notion $status ${code.orEmpty()}: ${message.orEmpty()}") {
    val isUnauthorized: Boolean get() = status == 401
    val isNotFound: Boolean get() = status == 404
}

/**
 * The Notion REST API, as used by the bridge.
 *
 * - at most [MAX_REQUESTS_PER_SECOND] requests per second
 * - a 429 (honouring `Retry-After`) or a 5xx is tried again with an exponential delay, [MAX_ATTEMPTS] attempts
 * - other errors throw [NotionApiException]; network errors throw [IOException]
 *
 * The token is only sent in the `Authorization` header: it is never logged.
 */
class NotionClient(
    private val token: String,
    private val baseUrl: HttpUrl = DEFAULT_BASE_URL,
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val nanoTime: () -> Long = System::nanoTime,
) {
    private val rateLimit = Mutex()
    private var lastRequestAt: Long? = null

    /** Number of HTTP requests sent, for the logs */
    var requestCount = 0
        private set

    suspend fun getMe(): JsonObject = send("GET", "users/me")

    suspend fun retrieveDataSource(dataSourceId: String): JsonObject = send("GET", "data_sources/$dataSourceId")

    suspend fun retrieveDatabase(databaseId: String): JsonObject = send("GET", "databases/$databaseId")

    suspend fun retrievePage(pageId: String): JsonObject = send("GET", "pages/$pageId")

    /** All the pages of a data source matching [filter], in the order of [sorts] */
    suspend fun queryAll(
        dataSourceId: String,
        filter: JsonObject? = null,
        sorts: JsonArray? = null,
    ): List<JsonObject> {
        val pages = mutableListOf<JsonObject>()
        var cursor: String? = null
        do {
            val body =
                buildJsonObject {
                    put("page_size", PAGE_SIZE)
                    filter?.let { put("filter", it) }
                    sorts?.let { put("sorts", it) }
                    cursor?.let { put("start_cursor", it) }
                }
            val response = send("POST", "data_sources/$dataSourceId/query", body)
            pages += response.results()
            cursor = response.nextCursor()
        } while (cursor != null)
        return pages
    }

    /** Creates a page in a data source, with its first [MAX_BLOCKS_PER_REQUEST] blocks */
    suspend fun createPage(
        dataSourceId: String,
        properties: JsonObject,
        children: List<JsonObject> = emptyList(),
    ): JsonObject {
        val body =
            buildJsonObject {
                put(
                    "parent",
                    buildJsonObject {
                        put("type", "data_source_id")
                        put("data_source_id", dataSourceId)
                    },
                )
                put("properties", properties)
                if (children.isNotEmpty()) put("children", JsonArray(children.take(MAX_BLOCKS_PER_REQUEST)))
            }
        val page = send("POST", "pages", body)
        if (children.size > MAX_BLOCKS_PER_REQUEST) {
            appendChildren(page.id(), children.drop(MAX_BLOCKS_PER_REQUEST))
        }
        return page
    }

    suspend fun updatePage(
        pageId: String,
        properties: JsonObject,
    ): JsonObject = send("PATCH", "pages/$pageId", buildJsonObject { put("properties", properties) })

    /** All the child blocks of [blockId] */
    suspend fun listChildren(blockId: String): List<JsonObject> {
        val blocks = mutableListOf<JsonObject>()
        var cursor: String? = null
        do {
            val query = mutableMapOf("page_size" to PAGE_SIZE.toString())
            cursor?.let { query["start_cursor"] = it }
            val response = send("GET", "blocks/$blockId/children", query = query)
            blocks += response.results()
            cursor = response.nextCursor()
        } while (cursor != null)
        return blocks
    }

    /** Appends [children] to [blockId], [MAX_BLOCKS_PER_REQUEST] blocks per request */
    suspend fun appendChildren(
        blockId: String,
        children: List<JsonObject>,
    ) {
        for (chunk in children.chunked(MAX_BLOCKS_PER_REQUEST)) {
            send("PATCH", "blocks/$blockId/children", buildJsonObject { put("children", JsonArray(chunk)) })
        }
    }

    suspend fun deleteBlock(blockId: String) {
        send("DELETE", "blocks/$blockId")
    }

    @VisibleForTesting
    internal suspend fun send(
        method: String,
        path: String,
        body: JsonObject? = null,
        query: Map<String, String> = emptyMap(),
    ): JsonObject {
        val url =
            baseUrl
                .newBuilder()
                .addPathSegments(path)
                .apply { query.forEach { (key, value) -> addQueryParameter(key, value) } }
                .build()
        var attempt = 1
        while (true) {
            waitForRateLimit()
            val request =
                Request
                    .Builder()
                    .url(url)
                    .header("Authorization", "Bearer $token")
                    .header("Notion-Version", NOTION_VERSION)
                    .method(
                        method,
                        body?.toString()?.toRequestBody(JSON_MEDIA_TYPE) ?: if (method == "PATCH" || method == "POST") EMPTY_BODY else null,
                    ).build()
            requestCount++
            val (status, text, retryAfter) =
                withContext(Dispatchers.IO) {
                    httpClient.newCall(request).execute().use { response ->
                        Triple(response.code, response.body.string(), response.header("Retry-After"))
                    }
                }
            if (status in 200..299) {
                return if (text.isBlank()) JsonObject(emptyMap()) else Json.parseToJsonElement(text).jsonObject
            }
            val retryable = status == 429 || status in 500..599
            if (!retryable || attempt >= MAX_ATTEMPTS) {
                val error = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull()
                throw NotionApiException(status, error?.string("code"), error?.string("message"))
            }
            val waitMs = retryAfter?.toLongOrNull()?.times(1000) ?: (RETRY_BASE_DELAY_MS shl (attempt - 1))
            Timber.tag(LOG_TAG).w("%s %s: %d, retry %d in %d ms", method, path.substringBefore('/'), status, attempt, waitMs)
            sleep(waitMs)
            attempt++
        }
    }

    /** Spaces the requests so that no more than [MAX_REQUESTS_PER_SECOND] are sent per second */
    private suspend fun waitForRateLimit() {
        rateLimit.withLock {
            val minIntervalNs = TimeUnit.SECONDS.toNanos(1) / MAX_REQUESTS_PER_SECOND
            lastRequestAt?.let { last ->
                val waitNs = last + minIntervalNs - nanoTime()
                if (waitNs > 0) sleep(TimeUnit.NANOSECONDS.toMillis(waitNs) + 1)
            }
            lastRequestAt = nanoTime()
        }
    }

    companion object {
        /** See NOTION_BRIDGE.md: the version of data sources whose queries return every property */
        const val NOTION_VERSION = "2025-09-03"
        val DEFAULT_BASE_URL = "https://api.notion.com/v1/".toHttpUrl()
        const val MAX_REQUESTS_PER_SECOND = 3
        const val MAX_ATTEMPTS = 3
        const val RETRY_BASE_DELAY_MS = 1000L
        const val TIMEOUT_SECONDS = 30L
        const val PAGE_SIZE = 100
        const val MAX_BLOCKS_PER_REQUEST = 100
        const val LOG_TAG = "NotionBridge"
        private val JSON_MEDIA_TYPE = "application/json".toMediaType()
        private val EMPTY_BODY = "{}".toRequestBody(JSON_MEDIA_TYPE)

        fun defaultHttpClient(): OkHttpClient =
            HttpFetcher
                .getOkHttpBuilder(false)
                .connectTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .readTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .writeTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .callTimeout(TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .build()
    }
}

/** The `results` of a list response */
fun JsonObject.results(): List<JsonObject> = (this["results"] as? JsonArray).orEmpty().map { it.jsonObject }

/** The cursor of the next page of a list response, `null` on the last page */
fun JsonObject.nextCursor(): String? = if ((this["has_more"] as? JsonPrimitive)?.content == "true") string("next_cursor") else null

/** The `id` of a Notion object */
fun JsonObject.id(): String = getValue("id").jsonPrimitive.content

fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.content

fun JsonElement?.asObject(): JsonObject? = this as? JsonObject
