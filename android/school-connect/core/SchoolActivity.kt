package ca.rufree.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put

/** One line of the Activity page: a reading of a school site, or an upload to RUFREE. */
data class ActivityEntry(val at: Long, val read: Boolean, val name: String, val requests: List<Pair<String, Int>>, val amount: Int)

/**
 * The record behind the Activity page: which school paths were really requested and what was sent to
 * RUFREE. It holds paths, counts and sizes only: never page content, file names, feed links or
 * download tokens, and it stays on the phone (docs: the same list the browser extension keeps).
 */
object SchoolActivity {
    const val KEEP = 150

    /** Course and file numbers become `:id`; a full URL (a file download) is reduced to its path, with no query. */
    fun generic(path: String): String {
        val relative = if (path.startsWith("https://") || path.startsWith("http://")) {
            val onlyPath = try { java.net.URI(path).rawPath.orEmpty() } catch (_: java.net.URISyntaxException) { "" }
            "$onlyPath (file download)"
        } else path
        return relative.replace(Regex("/\\d+(?=/|\\?|$| )"), "/:id")
    }

    fun readEntry(at: Long, host: String, trail: List<String>): JsonObject {
        val counts = linkedMapOf<String, Int>()
        for (path in trail) counts.merge(generic(path), 1, Int::plus)
        return buildJsonObject {
            put("at", at)
            put("kind", "read")
            put("name", host)
            put("requests", buildJsonArray { counts.forEach { (path, count) -> add(buildJsonObject { put("path", path); put("count", count) }) } })
        }
    }

    /** [kind]: timetable, feed, assignments or file; [amount] is characters, 0/1 for share, a count or bytes. */
    fun uploadEntry(at: Long, kind: String, amount: Int): JsonObject = buildJsonObject {
        put("at", at)
        put("kind", "upload")
        put("name", kind)
        put("amount", amount)
    }

    fun append(existing: String?, entry: JsonObject): String {
        val list = (existing?.let { runCatching { Json.parseToJsonElement(it).jsonArray }.getOrNull() } ?: JsonArray(emptyList())).toMutableList()
        list.add(entry)
        return JsonArray(list.takeLast(KEEP)).toString()
    }

    /** Newest first. */
    fun parse(raw: String?): List<ActivityEntry> {
        val array = raw?.let { runCatching { Json.parseToJsonElement(it).jsonArray }.getOrNull() } ?: return emptyList()
        return array.mapNotNull { item ->
            runCatching {
                val obj = item.jsonObject
                ActivityEntry(
                    at = obj.getValue("at").jsonPrimitive.long,
                    read = obj.getValue("kind").jsonPrimitive.content == "read",
                    name = obj.getValue("name").jsonPrimitive.content,
                    requests = obj["requests"]?.jsonArray?.map { it.jsonObject.getValue("path").jsonPrimitive.content to it.jsonObject.getValue("count").jsonPrimitive.int }.orEmpty(),
                    amount = obj["amount"]?.jsonPrimitive?.int ?: 0,
                )
            }.getOrNull()
        }.reversed()
    }
}
