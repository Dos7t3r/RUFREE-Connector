package ca.rufree.core

/** A user-provided, unverified result. CR/NCR has no numeric mark. */
data class AcornHistoryRow(
    val code: String,
    val title: String,
    val term: String,
    val mark: String,
    val letter: String,
) {
    override fun toString() = "AcornHistoryRow(redacted)"
}

private const val YEAR = "(?:19|20)[0-9]{2}"
private const val SEASON = "Fall|Winter|Summer"
private const val CODE = "[A-Z]{3}(?:[0-9]{3}[HY][15]|[A-D][0-9]{2}[HY]3)"
private const val LETTER = "(?:[A-D][+-]?|F)"
private const val EXCLUDED = "EXT|IPR|NGA|LWD|WDR|INC|SDF|GWR|XMP|DNW|AEG|ADD|SAC|FZ|AUD|PENDING|" +
    "IN PROGRESS|INCOMPLETE|WITHHELD|WITHDRAWN|WITHDRAWAL|DEFERRED|NO GRADE|EXTRA COURSE|TRANSFER CREDITS?"
private val specialStatus = Regex("""\b(?:$EXCLUDED)\b""", RegexOption.IGNORE_CASE)
private const val MAX_ROW_LENGTH = 220
private const val MAX_HISTORY_ROWS = 500
private const val MAX_HISTORY_CHARS = 256_000
private val space = Regex("""[\s\p{Zs}]+""")
private val pageBreak = Regex("""[\f\u2028\u2029]""")
private val session = Regex(
    """(?:($YEAR) ($SEASON)|($SEASON) ($YEAR))(?: (?:Session|Term))?(?: *[-:–—] *(.*))?""",
    RegexOption.IGNORE_CASE,
)
private val partialSession = Regex("""$YEAR|$SEASON""", RegexOption.IGNORE_CASE)
private val inlineSession = Regex(""" (?=$YEAR (?:$SEASON)\b|(?:$SEASON) $YEAR\b)""", RegexOption.IGNORE_CASE)
private val anotherSession = Regex("""\b(?:$YEAR|$SEASON|Spring)\b""", RegexOption.IGNORE_CASE)
private val section = Regex(
    """^(?:[0-9]{4}|$SEASON|Spring|Term|Session|Credits Earned|Registration History|(?:Complete |Recent )?Academic History|Transfer Credits?)\b""",
    RegexOption.IGNORE_CASE,
)
private val courseStart = Regex("""^$CODE(?:[ \t]|$)""")
private val inlineBoundary = Regex(""" (?=$CODE(?: |$)|Credits Earned\b)""")
// The title is visible before reveal. Never fold identity fields or misplaced results into it.
private val metadata = Regex(
    """\b(?:Student|Name|UTORid|Email|Date of Birth|DOB|Phone|Address|[ACS]?GPA|Sessional|Cumulative|Crs Code|Academic History|""" +
        """N?CR|$EXCLUDED|[A-Z]{3}[A-Z0-9][0-9]{2}[A-Z0-9]*)\b|[0-9]{5}|[0-9]\.[0-9]|\b[0-9]{1,3} $LETTER(?: |$)""",
    RegexOption.IGNORE_CASE,
)
// ACORN's Recent and Complete Academic History tables use Wgt, Mrk, Grd, CrsAvg.
// Require a mark and matching grade together. A solitary letter may be the course average.
private val labels = Regex("""\b(?:Weight|Mark|Grade|Course Average)\s*:""", RegexOption.IGNORE_CASE)
private val mobile = Regex(
    """(\S+) (.{1,120}?) Weight *: *(\S+) Mark *: *(.*?) Grade *: *(.*?) Course Average *: *(.*)""",
    RegexOption.IGNORE_CASE,
)
private val weightCell = Regex("""0\.50?|1(?:\.00?)?""")
private val markCell = Regex("100|[0-9]{1,2}")
private val gradeCell = Regex(LETTER)
private val resultRow = Regex(
    """($CODE) ([\p{L}\p{M}0-9 .,'’&():;/+!?"-]{1,120}) (0\.50?|1(?:\.00?)?) """ +
        """(?:(100|[0-9]{1,2}) ($LETTER)|(N?CR))(?: (?:$LETTER|\*))?""",
)
private val trailingCells = Regex("""(?:(?:$LETTER|\*|N?CR|$EXCLUDED)(?: |$)){1,3}""")

private fun parseSession(line: String): String? {
    val (year, season, reverseSeason, reverseYear, detail) = session.matchEntire(line)?.destructured ?: return null
    // Registration history ranges such as "2022 Fall-2025 Winter" are not session headings.
    if (anotherSession.containsMatchIn(detail) || specialStatus.containsMatchIn(detail)) return null
    return year.ifEmpty { reverseYear } + "-" + season.ifEmpty { reverseSeason }.first().uppercaseChar()
}

// Selected files and pasted rows may preserve empty columns. Only explicit
// mark and grade cells count. The last column is always a course average.
private fun matchResult(line: String): MatchResult? {
    if (line.length > MAX_ROW_LENGTH) return null
    val fields = when {
        '\t' in line -> line.split('\t')
        labels.containsMatchIn(line) -> mobile.matchEntire(line)?.groupValues?.drop(1) ?: return null
        else -> return resultRow.matchEntire(line)
    }
    if (fields.size !in 5..6) return null
    val (code, title, weight, mark, grade) = fields
    val average = fields.getOrNull(5).orEmpty()
    if (!weightCell.matches(weight) || (average.isNotEmpty() && average != "*" && !gradeCell.matches(average))) return null
    if (mark.isNotEmpty() && grade.isNotEmpty()) {
        if (!markCell.matches(mark) || !gradeCell.matches(grade)) return null
    } else if (mark + grade !in setOf("CR", "NCR")) return null
    return resultRow.matchEntire("$code $title $weight $mark $grade".replace("  ", " ").trimEnd())
}

private fun parseResult(line: String, term: String): AcornHistoryRow? {
    val (code, title, weight, mark, letter, credit) = matchResult(line)?.destructured ?: return null
    if (title.none { it.isLetter() } || metadata.containsMatchIn(title)) return null
    if (weight.startsWith('0') != (code[6] == 'H')) return null
    if (credit.isNotEmpty()) return AcornHistoryRow(code, title, term, "", credit)
    val score = mark.toInt()
    if (UofTScale.gradeFor(score.toDouble())?.letter != letter) return null
    return AcornHistoryRow(code, title, term, score.toString(), letter)
}

private fun historyLines(text: String): Sequence<String> = sequence {
    var prefix = ""
    for (raw in pageBreak.replace(text, "\n").lineSequence()) {
        val normalized = raw.trim { it.isWhitespace() || it == '\uFEFF' }.replace(space, " ").replace('−', '-')
        if (normalized.isEmpty()) continue
        if ('\t' in raw && !section.containsMatchIn(normalized) && !labels.containsMatchIn(normalized)) {
            val cells = raw.trimStart().split('\t')
            if ((courseStart.containsMatchIn(normalized) && cells.size >= 5) || cells.any { it.isBlank() }) {
                prefix = ""
                yield(cells.joinToString("\t") { it.trim().replace(space, " ").replace('−', '-') })
                continue
            }
        }
        for (part in inlineBoundary.splitToSequence(normalized)) {
            val line = if (prefix.isEmpty()) part else "$prefix $part".takeIf(session::matches) ?: part
            prefix = if (partialSession.matches(line)) line else ""
            // PDF readers can put a result and the next session heading on a single line.
            if (courseStart.containsMatchIn(line) || line.startsWith("Credits Earned")) {
                yieldAll(inlineSession.splitToSequence(line, limit = 2))
            } else {
                yield(line)
            }
        }
    }
}

/**
 * Reads only completed undergraduate rows from selected ACORN text or a local PDF.
 * A term (YYYY-F/W/S) must be explicit. Never infer it from a course code or the clock.
 */
fun parseAcornHistory(text: String): List<AcornHistoryRow> {
    if (text.length > MAX_HISTORY_CHARS) return emptyList()
    val results = linkedMapOf<Pair<String, String>, AcornHistoryRow?>()
    var term: String? = null
    var pending = ""

    fun finishRow() {
        val currentTerm = term ?: return
        if (pending.isEmpty()) return
        val key = currentTerm to pending.take(8)
        val row = parseResult(pending, currentTerm)
        // Keep conflicts excluded even if the first result appears again on a repeated page.
        results[key] = if (key in results && results[key] != row) null else row
        pending = ""
    }

    for (line in historyLines(text)) {
        when {
            section.containsMatchIn(line) -> {
                finishRow()
                term = parseSession(line)
            }
            term == null -> continue
            courseStart.containsMatchIn(line) -> {
                finishRow()
                pending = line
            }
            pending.isEmpty() -> continue
            matchResult(pending) != null && !trailingCells.matches(line) && !specialStatus.containsMatchIn(line) -> finishRow()
            pending.length + 1 + line.length > MAX_ROW_LENGTH -> pending = ""
            else -> pending += " " + line
        }
        if (results.size > MAX_HISTORY_ROWS) return emptyList()
    }
    finishRow()
    if (results.size > MAX_HISTORY_ROWS) return emptyList()
    return results.values.filterNotNull()
}
