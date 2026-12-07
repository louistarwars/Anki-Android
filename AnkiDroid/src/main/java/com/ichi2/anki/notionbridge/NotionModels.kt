// SPDX-License-Identifier: GPL-3.0-or-later

package com.ichi2.anki.notionbridge

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** Builds and reads Notion property values and blocks, within the limits of the API */
object NotionModels {
    /** Notion accepts 2000 characters per text segment: some margin is kept */
    const val SEGMENT_LENGTH = 1900

    /** Notion accepts 100 segments per rich text array */
    const val MAX_SEGMENTS = 100

    const val TRUNCATED_MARKER = "/* tronqué */"

    /**
     * Splits [text] in segments of at most [maxLength] UTF-16 units, without splitting a surrogate pair
     * (an emoji is never cut in two).
     */
    fun splitText(
        text: String,
        maxLength: Int = SEGMENT_LENGTH,
    ): List<String> {
        if (text.isEmpty()) return emptyList()
        val segments = mutableListOf<String>()
        var start = 0
        while (start < text.length) {
            var end = minOf(start + maxLength, text.length)
            if (end < text.length && Character.isHighSurrogate(text[end - 1]) && Character.isLowSurrogate(text[end])) end--
            segments += text.substring(start, end)
            start = end
        }
        return segments
    }

    /**
     * A rich text array for [text]. Beyond [MAX_SEGMENTS] segments, the text is cut and ends with
     * [truncationMarker].
     */
    fun richText(
        text: String,
        truncationMarker: String = "…",
    ): JsonArray {
        var segments = splitText(text)
        if (segments.size > MAX_SEGMENTS) {
            segments = segments.take(MAX_SEGMENTS - 1) + truncationMarker
        }
        return buildJsonArray {
            for (segment in segments) {
                add(
                    buildJsonObject {
                        put("type", "text")
                        put("text", buildJsonObject { put("content", segment) })
                    },
                )
            }
        }
    }

    // properties

    fun title(text: String) = buildJsonObject { put("title", richText(text)) }

    fun text(text: String) = buildJsonObject { put("rich_text", richText(text)) }

    fun number(value: Number) = buildJsonObject { put("number", value) }

    fun checkbox(value: Boolean) = buildJsonObject { put("checkbox", value) }

    fun select(name: String) = buildJsonObject { put("select", buildJsonObject { put("name", name) }) }

    /** A date with the time, in the time zone of the device */
    fun dateTime(instant: Instant) =
        buildJsonObject {
            put(
                "date",
                buildJsonObject { put("start", OffsetDateTime.ofInstant(instant, ZoneId.systemDefault()).format(DATE_FORMAT)) },
            )
        }

    private val DATE_FORMAT: DateTimeFormatter = DateTimeFormatter.ISO_OFFSET_DATE_TIME

    // blocks

    private fun textBlock(
        type: String,
        text: String,
    ) = buildJsonObject {
        put("object", "block")
        put("type", type)
        put(type, buildJsonObject { put("rich_text", richText(text)) })
    }

    fun heading2(text: String) = textBlock("heading_2", text)

    fun heading3(text: String) = textBlock("heading_3", text)

    fun bullet(text: String) = textBlock("bulleted_list_item", text)

    /** A code block: beyond [MAX_SEGMENTS] segments, the code is cut and ends with [TRUNCATED_MARKER] */
    fun code(
        text: String,
        language: String,
    ) = buildJsonObject {
        put("object", "block")
        put("type", "code")
        put(
            "code",
            buildJsonObject {
                put("rich_text", richText(text, truncationMarker = TRUNCATED_MARKER))
                put("language", language)
            },
        )
    }

    // reading

    /** The text of a title or rich text property value (or of a rich text array), all segments joined */
    fun plainText(value: JsonObject?): String {
        val segments = (value?.get("title") ?: value?.get("rich_text")) as? JsonArray ?: return ""
        return plainText(segments)
    }

    fun plainText(segments: JsonArray): String =
        segments.joinToString("") { segment ->
            val obj = segment as? JsonObject ?: return@joinToString ""
            obj.string("plain_text") ?: obj["text"].asObject()?.string("content").orEmpty()
        }

    /** The page IDs of a relation property value, and whether Notion has more of them */
    fun relation(value: JsonObject?): Pair<List<String>, Boolean> {
        val ids = (value?.get("relation") as? JsonArray).orEmpty().mapNotNull { it.asObject()?.string("id") }
        val hasMore = (value?.get("has_more") as? JsonPrimitive)?.content == "true"
        return ids to hasMore
    }

    fun checkbox(value: JsonObject?): Boolean = (value?.get("checkbox") as? JsonPrimitive)?.content == "true"

    fun number(value: JsonObject?): Double? =
        (value?.get("number") as? JsonPrimitive)?.takeUnless { it is JsonNull }?.content?.toDoubleOrNull()

    fun selectName(value: JsonObject?): String? = value?.get("select").asObject()?.string("name")

    fun dateStart(value: JsonObject?): Instant? =
        value
            ?.get("date")
            .asObject()
            ?.string("start")
            ?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }
}

/** A page of a Notion data source */
class NotionPage(
    val json: JsonObject,
) {
    val id: String get() = json.id()
    val createdTime: String get() = json.string("created_time").orEmpty()
    private val properties: JsonObject get() = json["properties"].asObject() ?: JsonObject(emptyMap())

    fun property(name: String): JsonObject? = properties[name].asObject()

    fun text(name: String): String = NotionModels.plainText(property(name))

    fun checkbox(name: String): Boolean = NotionModels.checkbox(property(name))

    fun number(name: String): Double? = NotionModels.number(property(name))

    fun date(name: String): Instant? = NotionModels.dateStart(property(name))

    fun relation(name: String): Pair<List<String>, Boolean> = NotionModels.relation(property(name))

    fun select(name: String): String? = NotionModels.selectName(property(name))
}
