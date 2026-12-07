// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import mockwebserver3.Dispatcher
import mockwebserver3.MockResponse
import mockwebserver3.RecordedRequest
import java.util.UUID

/**
 * A minimal Notion API, for MockWebServer: data sources, pages and blocks in memory, with the
 * behaviours the bridge relies on (pagination, filters on a select, sort by creation time).
 */
class FakeNotion(
    private val token: String = TOKEN,
) : Dispatcher() {
    class Page(
        val id: String,
        val dataSourceId: String,
        val createdTime: String,
        val properties: MutableMap<String, JsonObject>,
        val children: MutableList<JsonObject> = mutableListOf(),
    )

    data class Request(
        val method: String,
        val path: String,
        val body: JsonObject?,
    )

    val pages = linkedMapOf<String, Page>()
    val requests = mutableListOf<Request>()
    val dataSources = mutableSetOf(NOTETYPES, DECKS, INBOX)

    /** Database → its data sources, for the resolution of a data source after a 404 */
    val databases = mutableMapOf<String, List<String>>()

    /** Pages whose updates fail with a 404, as if they were deleted meanwhile */
    val failingPatches = mutableSetOf<String>()

    /** The next requests answered with a 429 */
    var rateLimitedRequests = 0

    /** Small, to test the pagination */
    var pageSize = 2
    private var clock = 0

    fun pagesOf(dataSourceId: String) = pages.values.filter { it.dataSourceId == dataSourceId }

    fun patchesOf(pageId: String) = requests.filter { it.method == "PATCH" && it.path == "pages/$pageId" }

    /** Adds a page as Claude would, in the given data source */
    fun addPage(
        dataSourceId: String,
        properties: Map<String, JsonObject>,
        children: List<JsonObject> = emptyList(),
    ): Page {
        val page = Page(newId(), dataSourceId, nextTime(), properties.toMutableMap(), children.map { withId(it) }.toMutableList())
        pages[page.id] = page
        return page
    }

    fun relation(vararg pageIds: String) =
        buildJsonObject {
            put("relation", buildJsonArray { pageIds.forEach { add(buildJsonObject { put("id", it) }) } })
            put("has_more", false)
        }

    override fun dispatch(request: RecordedRequest): MockResponse {
        val path = request.url.encodedPath.removePrefix("/v1/")
        val bodyText = request.body?.utf8().orEmpty()
        val body = if (bodyText.isBlank()) null else Json.parseToJsonElement(bodyText).jsonObject
        requests += Request(request.method, path, body)
        if (request.headers["Authorization"] != "Bearer $token") return error(401, "unauthorized")
        if (request.headers["Notion-Version"] != NotionClient.NOTION_VERSION) return error(400, "missing_version")
        if (rateLimitedRequests > 0) {
            rateLimitedRequests--
            return MockResponse
                .Builder()
                .code(
                    429,
                ).setHeader("Retry-After", "1")
                .body("""{"object":"error","code":"rate_limited"}""")
                .build()
        }
        val parts = path.split('/')
        return when {
            request.method == "GET" && path == "users/me" -> ok(buildJsonObject { put("object", "user") })
            request.method == "GET" && parts[0] == "data_sources" && parts.size == 2 ->
                if (parts[1] in dataSources) ok(schema(parts[1])) else error(404, "object_not_found")
            request.method == "POST" && parts[0] == "data_sources" && parts.getOrNull(2) == "query" -> query(parts[1], body)
            request.method == "GET" && parts[0] == "databases" -> {
                val sources = databases[parts[1]] ?: return error(404, "object_not_found")
                ok(buildJsonObject { put("data_sources", buildJsonArray { sources.forEach { add(buildJsonObject { put("id", it) }) } }) })
            }
            request.method == "POST" && path == "pages" -> createPage(body!!)
            request.method == "PATCH" && parts[0] == "pages" -> {
                if (parts[1] in failingPatches) return error(404, "object_not_found")
                val page = pages[parts[1]] ?: return error(404, "object_not_found")
                body!!["properties"]!!.jsonObject.forEach { (name, value) -> page.properties[name] = value.jsonObject }
                ok(pageJson(page))
            }
            request.method == "GET" && parts[0] == "pages" -> pages[parts[1]]?.let { ok(pageJson(it)) } ?: error(404, "object_not_found")
            parts[0] == "blocks" && parts.getOrNull(2) == "children" -> {
                val page = pages[parts[1]] ?: return error(404, "object_not_found")
                if (request.method == "GET") {
                    val start = request.url.queryParameter("start_cursor")?.toInt() ?: 0
                    list(page.children, start)
                } else {
                    val children = body!!["children"] as JsonArray
                    if (children.size > 100) return error(400, "validation_error")
                    children.forEach { page.children += withId(it.jsonObject) }
                    ok(buildJsonObject { put("object", "list") })
                }
            }
            request.method == "DELETE" && parts[0] == "blocks" -> {
                val removed = pages.values.any { page -> page.children.removeAll { it.id() == parts[1] } }
                if (removed) ok(buildJsonObject { put("object", "block") }) else error(404, "object_not_found")
            }
            else -> error(400, "unsupported")
        }
    }

    private fun schema(dataSourceId: String) =
        buildJsonObject {
            put("object", "data_source")
            put("id", dataSourceId)
            if (dataSourceId == INBOX) {
                put(
                    "properties",
                    buildJsonObject {
                        put(
                            "Statut",
                            buildJsonObject {
                                put("type", "select")
                                put(
                                    "select",
                                    buildJsonObject {
                                        put(
                                            "options",
                                            buildJsonArray {
                                                listOf("Brouillon", "À importer", "Importé", "Erreur").forEach {
                                                    add(buildJsonObject { put("name", it) })
                                                }
                                            },
                                        )
                                    },
                                )
                            },
                        )
                    },
                )
            }
        }

    private fun query(
        dataSourceId: String,
        body: JsonObject?,
    ): MockResponse {
        if (dataSourceId !in dataSources) return error(404, "object_not_found")
        var results = pagesOf(dataSourceId)
        body?.get("filter")?.jsonObject?.let { filter ->
            val property = (filter["property"] as JsonPrimitive).content
            val wanted = (filter["select"]!!.jsonObject["equals"] as JsonPrimitive).content
            results = results.filter { NotionModels.selectName(it.properties[property]) == wanted }
        }
        if (body?.get("sorts") != null) results = results.sortedBy { it.createdTime }
        val start = body?.get("start_cursor")?.let { (it as JsonPrimitive).content.toInt() } ?: 0
        return list(results.map { pageJson(it) }, start)
    }

    private fun list(
        items: List<JsonObject>,
        start: Int,
    ): MockResponse {
        val end = minOf(start + pageSize, items.size)
        return ok(
            buildJsonObject {
                put("object", "list")
                put("results", JsonArray(items.subList(start, end)))
                put("has_more", end < items.size)
                if (end < items.size) put("next_cursor", end.toString()) else put("next_cursor", null as String?)
            },
        )
    }

    private fun createPage(body: JsonObject): MockResponse {
        val parent = body["parent"]!!.jsonObject
        val dataSourceId = (parent["data_source_id"] as JsonPrimitive).content
        if (dataSourceId !in dataSources) return error(404, "object_not_found")
        val children = (body["children"] as? JsonArray).orEmpty().map { it.jsonObject }
        if (children.size > 100) return error(400, "validation_error")
        val properties = body["properties"]!!.jsonObject.mapValues { it.value.jsonObject }
        return ok(pageJson(addPage(dataSourceId, properties, children)))
    }

    /** A page as Notion returns it: text values get their `plain_text` */
    fun pageJson(page: Page) =
        buildJsonObject {
            put("object", "page")
            put("id", page.id)
            put("created_time", page.createdTime)
            put("properties", JsonObject(page.properties.mapValues { withPlainText(it.value) }))
        }

    private fun withPlainText(value: JsonObject): JsonObject {
        val key = listOf("title", "rich_text").firstOrNull { it in value } ?: return value
        val segments =
            (value[key] as JsonArray).map { segment ->
                val obj = segment.jsonObject
                val content = (obj["text"]!!.jsonObject["content"] as JsonPrimitive).content
                JsonObject(obj + ("plain_text" to JsonPrimitive(content)))
            }
        return JsonObject(value + (key to JsonArray(segments)))
    }

    private fun withId(block: JsonObject): JsonObject = if ("id" in block) block else JsonObject(block + ("id" to JsonPrimitive(newId())))

    private fun newId() = UUID.randomUUID().toString()

    private fun nextTime() = "2026-12-07T10:%02d:%02d.000Z".format(clock / 60, (clock++) % 60)

    private fun ok(json: JsonElement) =
        MockResponse
            .Builder()
            .code(200)
            .body(json.toString())
            .build()

    private fun error(
        status: Int,
        code: String,
    ) = MockResponse
        .Builder()
        .code(status)
        .body("""{"object":"error","status":$status,"code":"$code","message":"$code"}""")
        .build()

    companion object {
        const val TOKEN = "secret_test_token"
        const val NOTETYPES = NotionBridgeSettings.NOTETYPES_DATA_SOURCE
        const val DECKS = NotionBridgeSettings.DECKS_DATA_SOURCE
        const val INBOX = NotionBridgeSettings.INBOX_DATA_SOURCE
    }
}
