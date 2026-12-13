package app.shiori.backlog

import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put

/** The backlog's index file: its entries, newest first, as JSON. */
object BacklogIndex {
    fun encode(entries: List<BacklogEntry>): String = JsonArray(
        entries.map { e ->
            buildJsonObject {
                put("id", e.id)
                put("text", e.text)
                put("createdAt", e.createdAt)
                put("updatedAt", e.updatedAt)
                put("audio", e.hasAudio)
                put("span", e.hasSpan)
                e.clipFromMs?.let { put("clipFrom", it) }
                e.clipToMs?.let { put("clipTo", it) }
                e.autoFromMs?.let { put("autoFrom", it) }
                e.autoToMs?.let { put("autoTo", it) }
            }
        },
    ).toString()

    /** The entries in [json]; unreadable text gives an empty list and entries missing a field are dropped. */
    fun decode(json: String): List<BacklogEntry> = try {
        Json.parseToJsonElement(json).jsonArray.mapNotNull { el ->
            val o = el as? JsonObject ?: return@mapNotNull null
            val id = o.long("id") ?: return@mapNotNull null
            val text = (o["text"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
            val created = o.long("createdAt") ?: id
            BacklogEntry(
                id, text, created, o.long("updatedAt") ?: created,
                (o["audio"] as? JsonPrimitive)?.booleanOrNull ?: false,
                (o["span"] as? JsonPrimitive)?.booleanOrNull ?: false,
                o.long("clipFrom"), o.long("clipTo"), o.long("autoFrom"), o.long("autoTo"),
            )
        }
    } catch (e: SerializationException) {
        emptyList()
    } catch (e: IllegalArgumentException) {
        emptyList()
    }

    private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull
}
