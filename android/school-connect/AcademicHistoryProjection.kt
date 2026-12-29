package ca.rufree.android

import ca.rufree.core.CourseHistoryRow
import ca.rufree.core.UofTScale
import ca.rufree.core.strictCourseHistoryRows
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.intOrNull

/** An unverified foreground result. The caller retains the endpoint (complete or recent). */
internal class AcademicHistoryProjection(
    val grades: List<AcornGrade>,
    val rows: List<CourseHistoryRow>,
    val skipped: Int,
) {
    val verified get() = false
}

private val gradeCourse = Regex("[A-Z]{3}(?:[0-9]{3}[HY][15]|[A-D][0-9]{2}[HY]3)")
private val gradeTerm = Regex("(?:19|20)[0-9]{2}-[FWS]")
private val gradeTitle = Regex("""[\p{L}\p{M}0-9 .,'’&():;/+!?"-]{1,120}""")
private val nonTitle = Regex(
    """\b(?:Student|Name|UTORid|Email|E-mail|Date of Birth|DOB|Phone|Address|[ACS]?GPA|Sessional|Cumulative|""" +
        """Academic History|Crs Code|Credits Earned|Mark|Grade|Status|IPR|In Progress|N?CR|[A-Z]{3}[A-Z0-9]\d{2}[A-Z0-9]*)\b|""" +
        """\d{5}|\b\d{1,3} [A-DF][+-]?(?: |$)|\b\d{3}[ )-]+\d{3}[ -]+\d{4}\b""",
    RegexOption.IGNORE_CASE,
)

internal fun AcornGrade.validProjection(): Boolean {
    if (!gradeCourse.matches(code) || !gradeTerm.matches(term) || !gradeTitle.matches(title) ||
        title.none { it.isLetter() } || nonTitle.containsMatchIn(title)) return false
    if (mark.isEmpty()) return letter == "CR" || letter == "NCR"
    val score = mark.toIntOrNull() ?: return false
    return score in 0..100 && mark == score.toString() && UofTScale.gradeFor(score.toDouble())?.letter == letter
}

/** Verify the exact set of fields permitted by this read, independently of the page. */
internal fun parseAcademicHistoryProjection(
    value: JsonElement,
    grades: Boolean,
    history: Boolean,
): AcademicHistoryProjection? {
    if ((!grades && !history) || value !is JsonObject) return null
    val expected = buildSet {
        add("skipped")
        if (history) add("rows")
        if (grades) add("grades")
    }
    if (value.keys != expected) return null
    val skipped = (value["skipped"] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull ?: return null
    if (skipped !in 0..500) return null
    val rows = if (!history) emptyList() else strictCourseHistoryRows(value.getValue("rows")) ?: return null
    val results = if (!grades) emptyList() else {
        val items = value["grades"] as? JsonArray ?: return null
        if (items.size > 500) return null
        try {
            val decoded = Json.decodeFromJsonElement<List<AcornGrade>>(items)
            if (Json.encodeToJsonElement(decoded) != items || decoded.any { !it.validProjection() }) return null
            decoded
        } catch (_: IllegalArgumentException) {
            // Serializer diagnostics can include the school response. Never log them.
            return null
        }
    }
    if (skipped + maxOf(rows.size, results.size) > 500 || results.distinctBy { it.key }.size != results.size) return null
    if (history && grades) {
        val finalRows = rows.filterNot { it.status == "in_progress" }.associate { (it.term to it.code) to it.status }
        if (finalRows.size != results.size) return null
        for (grade in results) {
            val status = if (grade.letter == "F" || grade.letter == "NCR") "failed" else "passed"
            if (finalRows[grade.term to grade.code] != status) return null
        }
    }
    return AcademicHistoryProjection(results, rows, skipped)
}
