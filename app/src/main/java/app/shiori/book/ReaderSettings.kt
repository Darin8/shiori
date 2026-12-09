package app.shiori.book

import android.util.Log
import app.shiori.LOG_TAG
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/** The reader page's saved settings (a JSON object the page writes), parsed leniently: anything unreadable counts as none. */
internal fun parseReaderSettings(raw: String?): JsonObject = try {
    raw?.let { Json.parseToJsonElement(it) as? JsonObject }
} catch (e: Exception) {
    Log.w(LOG_TAG, "reader settings are unreadable, using defaults", e)
    null
} ?: JsonObject(emptyMap())

/** The page's theme setting ("light", "dark" or "system"/absent), or null when there is none. */
internal fun JsonObject.theme(): String? = (this["theme"] as? JsonPrimitive)?.content
