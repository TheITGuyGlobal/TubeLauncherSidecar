package com.biskyt.tubelaunchersidecar.core

import java.io.ByteArrayInputStream
import java.net.URLDecoder
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException
import javax.xml.parsers.DocumentBuilderFactory
import kotlin.io.encoding.Base64
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import org.w3c.dom.Element

/*
 * Readers for YouTube's replies. Its private API changes without notice, so each reader looks for the parts it needs
 * wherever they are, and leaves out what it cannot read.
 */

/** Every value of [key] in this reply, at any depth, in order. */
internal fun JsonElement.all(key: String): List<JsonElement> = buildList { collect(key, this) }

private fun JsonElement.collect(key: String, into: MutableList<JsonElement>) {
    when (this) {
        is JsonObject -> forEach { (k, v) ->
            if (k == key) into += v
            v.collect(key, into)
        }
        is JsonArray -> forEach { it.collect(key, into) }
        is JsonPrimitive -> Unit
    }
}

internal fun JsonElement?.at(vararg path: String): JsonElement? = path.fold(this) { e, key -> (e as? JsonObject)?.get(key) }
internal fun JsonElement?.string(vararg path: String): String? = (at(*path) as? JsonPrimitive)?.contentOrNull

/** A YouTube text: one `simpleText`, or `runs` to join. */
internal fun JsonElement?.text(): String? = string("simpleText")
    ?: (at("runs") as? JsonArray)?.joinToString("") { it.string("text").orEmpty() }?.takeIf { it.isNotBlank() }

private val channelId = Regex("UC[A-Za-z0-9_-]{22}")

/** "1:02:03" in milliseconds, or 0 for anything else ("LIVE"). */
internal fun lengthMs(text: String?): Long {
    val parts = text?.trim()?.split(":")?.map { it.toLongOrNull() ?: return 0 } ?: return 0
    if (parts.size !in 2..3) return 0
    return parts.fold(0L) { sum, n -> sum * 60 + n } * 1000
}

object Parsers {
    /** The videos of YouTube's history page (its TV form), newest first, with no live streams or Shorts. */
    fun history(reply: JsonElement): List<HistoryItem> = reply.all("tileRenderer").mapNotNull(::tile).distinctBy { it.id }

    private fun tile(tile: JsonElement): HistoryItem? {
        val id = tile.string("onSelectCommand", "watchEndpoint", "videoId").takeIf { it.isVideoId() } ?: return null
        val metadata = tile.at("metadata", "tileMetadataRenderer")
        val title = metadata.at("title").text() ?: return null
        val length = tile.all("thumbnailOverlayTimeStatusRenderer").firstOrNull()
        if (length.string("style") in setOf("LIVE", "SHORTS", "UPCOMING")) return null
        val percent = tile.all("percentDurationWatched").firstOrNull() as? JsonPrimitive
        return HistoryItem(
            id = id,
            title = title,
            channelId = tile.all("browseId").firstNotNullOfOrNull { b -> (b as? JsonPrimitive)?.contentOrNull?.takeIf(channelId::matches) },
            channelName = metadata.at("lines")?.all("lineItemRenderer")?.firstOrNull().at("text").text(),
            durationMs = lengthMs(length.at("text").text()),
            percent = percent?.intOrNull ?: 0
        )
    }

    /**
     * The account's channels, from the tabs of the subscriptions page. A tab gives its channel's id only inside
     * `params`: a short base64 message.
     */
    fun subscriptions(reply: JsonElement): List<Subscription> = reply.all("tabRenderer").mapNotNull { tab ->
        val endpoint = tab.at("endpoint", "browseEndpoint")
        val id = endpoint.string("browseId")?.takeIf(channelId::matches) ?: endpoint.string("params")?.let(::channelInParams)
        val name = tab.string("title") ?: tab.at("title").text()
        if (id == null || name.isNullOrBlank()) null else Subscription(id, name)
    }.distinctBy { it.id }

    private fun channelInParams(params: String): String? = try {
        val bytes = Base64.UrlSafe.withPadding(Base64.PaddingOption.PRESENT_OPTIONAL)
            .decode(URLDecoder.decode(params, "UTF-8").replace('+', '-').replace('/', '_'))
        channelId.find(String(bytes, Charsets.ISO_8859_1))?.value
    } catch (_: IllegalArgumentException) {
        null
    }

    /** The YouTube accounts of the sign-in: the user's own, and any brand accounts. */
    fun accounts(reply: JsonElement): List<YouTubeAccount> = reply.all("accountItem").mapNotNull { item ->
        val name = item.at("accountName").text() ?: return@mapNotNull null
        if (item.string("isDisabled") == "true") return@mapNotNull null
        YouTubeAccount(
            name,
            item.all("pageId").firstNotNullOfOrNull { (it as? JsonPrimitive)?.contentOrNull },
            item.string("isSelected") == "true"
        )
    }

    /** A channel's public feed (Atom), with no Shorts. */
    fun feed(xml: String): List<FeedEntry> {
        val entries = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(ByteArrayInputStream(xml.toByteArray())).getElementsByTagName("entry")
        return (0 until entries.length).mapNotNull { i -> (entries.item(i) as? Element)?.let(::entry) }
    }

    private fun entry(e: Element): FeedEntry? {
        fun first(tag: String) = e.getElementsByTagName(tag).item(0)
        val id = first("yt:videoId")?.textContent.takeIf { it.isVideoId() } ?: return null
        val link = (first("link") as? Element)?.getAttribute("href").orEmpty()
        if ("/shorts/" in link) return null
        val published = try {
            OffsetDateTime.parse(first("published")?.textContent.orEmpty()).toInstant().toEpochMilli()
        } catch (_: DateTimeParseException) {
            return null
        }
        return FeedEntry(id, first("title")?.textContent.orEmpty(), published)
    }
}
