package ca.rufree.core

import java.time.DateTimeException
import java.time.Instant
import java.time.LocalDate
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.encodeToJsonElement

/** The only part of an assessment that can be saved to the member account. */
@Serializable
data class UtmAssessmentSnapshot(
    val source: String, val view: String, val generatedOn: String,
    val degree: Summary, val programs: List<Summary>,
    val requirements: List<Requirement>, val courses: List<Course>,
) {
    val verified get() = false
    override fun toString() = "UtmAssessmentSnapshot(redacted)"

    @Serializable
    data class Summary(
        val title: String, val key: String? = null, val startSession: String? = null,
        val result: String? = null, val confirmedResult: String? = null,
    ) {
        override fun toString() = "Summary(redacted)"
    }

    @Serializable
    data class Requirement(
        val programKey: String?, val number: Int?, val status: String, val text: String, val exception: Boolean,
        val completed: List<String>? = null, val inProgress: List<String>? = null,
        val other: List<String>? = null, val credits: Credits? = null,
    ) {
        override fun toString() = "Requirement(redacted)"
    }

    @Serializable
    data class Credits(val have: Double? = null, val need: Double? = null, val inProgress: Double? = null) {
        override fun toString() = "Credits(redacted)"
    }

    @Serializable
    data class Course(val code: String, val term: String, val status: String) {
        override fun toString() = "Course(redacted)"
    }

    /** Use null for the degree. A requirement with current courses can also have outstanding work. */
    fun requirementsFor(programKey: String? = null) =
        RequirementLists(requirements.filter { it.programKey == programKey }, source == "degree_explorer")

    class RequirementLists internal constructor(val all: List<Requirement>, fromExplorer: Boolean) {
        val done = all.filter { it.status == "Complete" }
        val inProgress = all.filter {
            it.status != "Complete" && (!it.inProgress.isNullOrEmpty() || (it.credits?.inProgress ?: 0.0) > 0)
        }
        val stillNeeded = all.filter { it.status == "Incomplete" || it.status == "Partial" }
        val review = all.filter {
            it.status == "N/A" || it.status == "Note" || (it.status == "Pending" && it !in inProgress) || it.exception
        }
        // Only the native projector maps stillRequiredCourses to 'other'. PDF "Other" has broader meaning.
        val stillRequiredCodes = if (fromExplorer) all.filter { it.status != "Complete" }
            .flatMap { it.other.orEmpty() }.distinct() else emptyList()
    }

    /** The overview can lack term evidence. Do not substitute the program's start session. */
    fun coursesByTerm(): Map<String, List<Course>> =
        courses.sortedWith(compareBy<Course> { it.term.take(4) }.thenBy { "WSF".indexOf(it.term.last()) }).groupBy { it.term }
}

/** The percentages are local display evidence only and are absent from the account schema. */
@Serializable
data class DegreeExplorerReading(
    val snapshot: UtmAssessmentSnapshot,
    val percentComplete: Double?,
    val programPercentComplete: Map<String, Double>,
) {
    val verified get() = false
    override fun toString() = "DegreeExplorerReading(redacted)"
}

private const val MAX_SNAPSHOT_BYTES = 224 * 1024
private const val GPA_LABEL = "Cumulative GPA requirement"
private val degreeCode = Regex("(?:ER)?(?:HBSC|HBA|BCOM|BBA)")
private val programCode = Regex("ER(?:SPE|MAJ|MIN|CER|CIP)[0-9]{4}")
private val termCode = Regex("(?:19|20)[0-9]{2}-[FWS]")
private val courseCode = Regex("[A-Z]{3}(?:[0-9]{3}[HY][15]|[A-D][0-9]{2}[HY]3)")
private val statuses = setOf("Complete", "Incomplete", "Pending", "Partial", "Note", "N/A")
private val courseStates = setOf("completed", "in_progress", "credit_no_credit")
private val permitted = Regex("""[A-Za-z0-9 .,'’“”"():;&/+–—_*\[\]-]+""")
private val letter = Regex("[A-Za-z]")
private val disallowed = listOf(
    Regex("""[0-9]{7}|\d{3}[ )-]+\d{3}[ -]+\d{4}"""),
    Regex("""\b[0-4]\.[0-9]{1,2}\b(?! (?:credits?|courses?)\b)""", RegexOption.IGNORE_CASE),
    Regex("""\b(?:[acs]?gpa|grade point average|student (?:name|number|no|id)|name|utorid|email|e-mail|phone|telephone|address|standing|marks?|grades?|mrk|grd|high school|comments?|academic history|exceptions?|filename|file name)\b""",
        RegexOption.IGNORE_CASE),
    Regex("""\b\d{1,5} .+ (?:street|avenue|road|drive|boulevard|lane)\b""", RegexOption.IGNORE_CASE),
    Regex("""\b[A-Z]{3}\d[UCMEO]\b|(?:^|[ :])(?:[0-9]{1,2}|100|[A-DF][+-]?)$|\b(?:[0-9]{1,2}|100) [A-DF][+-]?(?: |$)"""),
)

private fun String.safeLabel(requirement: Boolean): Boolean =
    (requirement && this == GPA_LABEL) ||
        (length <= (if (requirement) 1200 else 160) && letter.containsMatchIn(this) &&
            permitted.matches(this) && disallowed.none { it.containsMatchIn(this) })

private fun UtmAssessmentSnapshot.Summary.valid() =
    title.safeLabel(false) && (startSession == null || termCode.matches(startSession)) &&
        (result == null || result in statuses) &&
        (confirmedResult == null || confirmedResult in statuses || confirmedResult == "Yes" || confirmedResult == "No")

private fun UtmAssessmentSnapshot.Requirement.valid(): Boolean {
    if ((number != null && number !in 1..999) || status !in statuses || !text.safeLabel(true)) return false
    for (codes in listOfNotNull(completed, inProgress, other)) {
        if (codes.size > 100 || codes.toSet().size != codes.size || codes.any { !courseCode.matches(it) }) return false
    }
    val credits = credits ?: return true
    val values = listOfNotNull(credits.have, credits.need, credits.inProgress)
    return text != GPA_LABEL && values.isNotEmpty() && values.all { it in 0.0..60.0 && it % 0.25 == 0.0 } &&
        (credits.have == null || credits.inProgress == null || credits.inProgress <= credits.have)
}

// jsonb::text inserts a space after object colons and between array/object elements.
private fun JsonElement.spacing(): Int = when (this) {
    is JsonArray -> (size - 1).coerceAtLeast(0) + sumOf { it.spacing() }
    is JsonObject -> (size * 2 - 1).coerceAtLeast(0) + values.sumOf { it.spacing() }
    is JsonPrimitive -> 0
}

internal fun UtmAssessmentSnapshot.validAssessment(): Boolean {
    if (source !in setOf("degree_explorer", "pdf") || view !in setOf("current", "planner") ||
        programs.size > 12 || requirements.size !in 1..500 || courses.size > 300 ||
        !degree.valid() || (degree.key != null && !degreeCode.matches(degree.key))) return false
    val date = try { LocalDate.parse(generatedOn) } catch (_: DateTimeException) { return false }
    if (date.year !in 1900..2099 || generatedOn != date.toString()) return false
    val targets = mutableSetOf<String?>(null)
    for (program in programs) {
        val code = program.key ?: return false
        if (!program.valid() || !programCode.matches(code) || !targets.add(code)) return false
    }
    if (requirements.map { it.programKey }.toSet() != targets ||
        requirements.distinctBy { it.programKey to it.number }.size != requirements.size || requirements.any { !it.valid() } ||
        courses.distinctBy { it.code to it.term }.size != courses.size ||
        courses.any { !courseCode.matches(it.code) || !termCode.matches(it.term) || it.status !in courseStates }) return false
    val value = Json.encodeToJsonElement(this)
    return value.toString().toByteArray().size + value.spacing() <= MAX_SNAPSHOT_BYTES
}

// Keep 1 and 1.0 equivalent for credits, but reject quoted numbers, quoted booleans
// and null in an optional field whose contract requires absence.
internal fun JsonElement.matchesAssessmentEncoding(encoded: JsonElement): Boolean = when (this) {
    is JsonObject -> encoded is JsonObject && keys == encoded.keys && all { (key, v) -> v.matchesAssessmentEncoding(encoded.getValue(key)) }
    is JsonArray -> encoded is JsonArray && size == encoded.size && indices.all { get(it).matchesAssessmentEncoding(encoded[it]) }
    is JsonPrimitive -> this == encoded || (encoded is JsonPrimitive && !isString && !encoded.isString &&
        doubleOrNull != null && doubleOrNull == encoded.doubleOrNull)
}

internal inline fun <reified T> JsonElement.strictAssessment(): T? = try {
    Json.decodeFromJsonElement<T>(this).takeIf { matchesAssessmentEncoding(Json.encodeToJsonElement(it)) }
} catch (_: IllegalArgumentException) {
    null // Serializer diagnostics can contain private fragments.
}

private fun DegreeExplorerReading.valid() =
    snapshot.source == "degree_explorer" && snapshot.view == "current" && snapshot.courses.isEmpty() &&
        (percentComplete == null || percentComplete in 0.0..100.0) &&
        programPercentComplete.all { (key, percent) -> percent in 0.0..100.0 && snapshot.programs.any { it.key == key } } &&
        snapshot.validAssessment()

/** Input is only the assessment.js projection. A refresh signal never creates a snapshot. */
fun parseDegreeExplorer(value: JsonElement, receivedAt: Instant): DegreeExplorerReading? {
    if (value !is JsonObject || value.keys != setOf("degree", "programs", "requirements", "percentComplete", "programPercentComplete")) {
        return null
    }
    val date = try { receivedAt.atZone(TorontoTime.schoolZone).toLocalDate() } catch (_: DateTimeException) { return null }
    // No per-course term occurs in the currently approved fields. Do not fabricate one.
    val snapshot = jsonObj(
        "source" to "degree_explorer", "view" to "current", "generatedOn" to date.toString(),
        "degree" to value.getValue("degree"), "programs" to value.getValue("programs"),
        "requirements" to value.getValue("requirements"), "courses" to JsonArray(emptyList()),
    )
    val reading = jsonObj("snapshot" to snapshot, "percentComplete" to value.getValue("percentComplete"),
        "programPercentComplete" to value.getValue("programPercentComplete"))
    return reading.strictAssessment<DegreeExplorerReading>()?.takeIf { it.valid() }
}

fun encodeDegreeExplorer(reading: DegreeExplorerReading): String {
    require(reading.valid()) { "Invalid assessment" }
    return Json.encodeToJsonElement(reading).toString()
}

fun decodeDegreeExplorer(text: String): DegreeExplorerReading? {
    if (text.length > 256 * 1024) return null
    val raw = try { Json.parseToJsonElement(text) } catch (_: IllegalArgumentException) { return null }
    return raw.strictAssessment<DegreeExplorerReading>()?.takeIf { it.valid() }
}
