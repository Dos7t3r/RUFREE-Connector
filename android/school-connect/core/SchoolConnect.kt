package ca.rufree.core

import java.security.MessageDigest
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

/**
 * "Connect school" on the phone (docs/architecture/school-connect.md). The school sites are read by
 * the same script the browser extension uses; this file only holds what that script returns and the
 * rules for sending it on.
 */
object SchoolConnect {
    const val ACORN_HOST = "acorn.utoronto.ca"
    const val QUERCUS_HOST = "q.utoronto.ca"
    /** Version of foreground notices. The existing background course-only scope hasn't changed. */
    const val CONSENT_VERSION = 2
    /** Same limit as the library upload. */
    const val MAX_FILE_BYTES = 8 * 1024 * 1024
    const val SILENT_EVERY_MS = 6 * 60 * 60 * 1000L
    const val STALE_AFTER_MS = 30 * 24 * 60 * 60 * 1000L

    fun onHost(url: String?, host: String): Boolean = try {
        val uri = java.net.URI(url.orEmpty().substringBefore('?').substringBefore('#'))
        uri.scheme == "https" && uri.host == host && uri.port == -1 && uri.userInfo == null
    } catch (_: java.net.URISyntaxException) {
        false
    }

    /** The extension's module as a plain script. */
    fun injectable(module: String): String = module.replace(Regex("(?m)^export "), "")

    fun acornCalendar(json: JsonElement?): String? =
        json?.takeIf { it.bool("ok") == true }?.string("ics")?.takeIf { it.startsWith("BEGIN:VCALENDAR") }

    private fun positiveId(item: JsonElement) = (item["id"] as? JsonPrimitive)?.longOrNull
        ?.takeIf { it in 1..9_007_199_254_740_991L }

    fun quercusCourses(json: JsonElement?): List<SchoolCourse>? {
        if (json?.bool("ok") != true) return null
        return json.array("courses").mapNotNull { course ->
            val id = positiveId(course) ?: return@mapNotNull null
            val code = course.string("code")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val raw = course["assignments"]
            var complete = course.bool("complete") == true
            val work = (raw as? kotlinx.serialization.json.JsonArray)?.let { rows ->
                val parsed = rows.mapNotNull { item ->
                    SchoolAssignment(
                        id = positiveId(item) ?: return@mapNotNull null,
                        title = item.string("title")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null,
                        dueAt = item.string("dueAt") ?: return@mapNotNull null,
                    )
                }.take(100)
                if (parsed.size != rows.size) complete = false
                parsed
            }
            SchoolCourse(
                id = id,
                code = code,
                feedUrl = course.string("feedUrl")?.takeIf { it.startsWith("https://$QUERCUS_HOST/") },
                files = course.array("files").mapNotNull { file ->
                    SchoolFile(
                        id = file.string("id") ?: return@mapNotNull null,
                        name = file.string("name") ?: return@mapNotNull null,
                        type = file.string("type") ?: "application/octet-stream",
                    )
                },
                // Null means the list could not be read: nothing may be changed from it.
                assignments = work,
                complete = complete,
            )
        }
    }

    /** What the collector is doing, from the path it just asked for. */
    fun readingStage(path: String): ReadingStage? = when {
        "export-iCalEvents" in path -> ReadingStage.Timetable
        "enrollment_state" in path || "users/self" in path -> ReadingStage.CourseList
        path.endsWith("/announcements") -> ReadingStage.Announcements
        "/modules" in path || "syllabus_body" in path || "/files/" in path -> ReadingStage.Files
        "/assignments" in path -> ReadingStage.Assignments
        else -> null
    }

    fun courseCodes(ics: String): List<String> =
        Regex("[A-Z]{3}(?:\\d{3}[HY]\\d|[A-D]\\d{2}[HY]3)").findAll(ics).map { it.value }.distinct().sorted().toList()

    /** Changes when a class changes, not when the school merely exports the file again. */
    fun fingerprint(ics: String): String {
        val lines = ics.lineSequence().map { it.trimEnd() }
            .filterNot { it.startsWith("DTSTAMP") || it.startsWith("UID") || it.startsWith("CREATED") || it.startsWith("LAST-MODIFIED") }
            .sorted().joinToString("\n")
        return MessageDigest.getInstance("SHA-256").digest(lines.toByteArray()).joinToString("") { "%02x".format(it) }
    }

    /** The versions the server stored (not yet active) for terms that differ. */
    fun savedTerms(json: JsonElement): List<SavedTerm> = json.array("saved").mapNotNull { term ->
        val diff = term["diff"]
        // Only an explicit integer zero permits activation without a replacement prompt.
        // Reject the entire batch before activating even one of its terms.
        val rawCount = (diff["previousMeetings"] as? JsonPrimitive)?.takeUnless { it.isString }?.content
        val previousMeetings = rawCount?.toIntOrNull()?.takeIf { it >= 0 && it.toString() == rawCount }
            ?: throw ApiException("Invalid timetable upload response", 0, "invalid_response")
        SavedTerm(
            versionId = term.string("id") ?: return@mapNotNull null,
            termName = term.string("termName") ?: "",
            added = diff?.int("added") ?: 0,
            removed = diff?.int("removed") ?: 0,
            changed = diff?.int("changed") ?: 0,
            previousMeetings = previousMeetings,
            differences = diff?.array("items").orEmpty().mapNotNull { item ->
                ScheduleDifference(
                    item.string("course") ?: "", item.string("section") ?: "", item.string("kind") ?: return@mapNotNull null,
                    detail = item.string("after") ?: item.string("before") ?: "",
                )
            },
        )
    }

    /**
     * Pairs a dropped section with the new one of the same course and type (PRA0102 → PRA0101), so a
     * section swap never reads as a class that disappeared.
     */
    fun sectionChanges(differences: List<ScheduleDifference>): List<SectionChange> =
        differences.groupBy { it.course to it.section.take(3) }.flatMap { (key, group) ->
            val removed = group.filter { it.kind == "removed" }
            val added = group.filter { it.kind == "added" }
            val swapped = removed.zip(added).map { (old, new) -> SectionChange(key.first, old.section, new.section, new.detail) }
            swapped +
                removed.drop(swapped.size).map { SectionChange(key.first, it.section, null, it.detail) } +
                added.drop(swapped.size).map { SectionChange(key.first, null, it.section, it.detail) } +
                group.filter { it.kind == "changed" }.map { SectionChange(key.first, it.section, it.section, it.detail) }
        }

    /**
     * The terms switched to the school's version before the member chooses: all that ask. An import
     * replaces by default; the timetable it replaces stays in the versions list and can be used again.
     */
    fun switchedByDefault(terms: List<SavedTerm>): Set<String> =
        terms.filter { it.needsConfirmation }.mapTo(mutableSetOf()) { it.versionId }

    /** Terms that have the course are tried in this order: started most recently first, then upcoming. */
    fun termOrder(terms: List<AcademicTermItem>, today: String): List<String> =
        (terms.filter { it.startsOn <= today }.sortedByDescending { it.startsOn } +
            terms.filter { it.startsOn > today }.sortedBy { it.startsOn }).map { it.id }
}

/** Scope of the ordinary collector. A one-use local grade read is authorized separately. */
enum class SchoolSyncPurpose {
    Ordinary, TimetableOnly, UpdateExisting, Backup;

    val includesQuercus: Boolean get() = this == Ordinary

    fun asksToSwitch(terms: List<SavedTerm>): Boolean = this != Backup && terms.any { it.needsConfirmation }

    fun initialSwitches(terms: List<SavedTerm>): Set<String> =
        if (this == UpdateExisting || this == Backup) emptySet() else SchoolConnect.switchedByDefault(terms)

    // Activating a version has no atomic "only when empty" condition. A backup
    // must never call it, even if a stale UI supplied a selected version.
    fun shouldActivate(term: SavedTerm, selected: Set<String>): Boolean = when (this) {
        Ordinary, TimetableOnly -> !term.needsConfirmation || term.versionId in selected
        UpdateExisting -> term.needsConfirmation && term.versionId in selected
        Backup -> false
    }
}

enum class ReadingStage { Timetable, CourseList, Announcements, Files, Assignments, Downloading }

/** [from] null: a new section. [to] null: gone. Equal: same section, different time or room. */
data class SectionChange(val course: String, val from: String?, val to: String?, val detail: String)

data class SchoolFile(val id: String, val name: String, val type: String)

data class SchoolAssignment(val id: Long, val title: String, val dueAt: String)

data class SchoolCourse(
    val id: Long,
    val code: String,
    /** A secret: never log or show it. */
    val feedUrl: String?,
    val files: List<SchoolFile>,
    val assignments: List<SchoolAssignment>?,
    val complete: Boolean,
) {
    override fun toString() = "SchoolCourse($code)"
}

data class ScheduleDifference(val course: String, val section: String, val kind: String, val detail: String = "")

data class SavedTerm(
    val versionId: String,
    val termName: String,
    val added: Int,
    val removed: Int,
    val changed: Int,
    val previousMeetings: Int,
    val differences: List<ScheduleDifference>,
) {
    /** Anything that would replace an existing timetable needs the member's yes: it may hold their own edits. */
    val needsConfirmation: Boolean get() = previousMeetings > 0
}
