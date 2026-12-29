package ca.rufree.android

import android.webkit.WebView
import ca.rufree.core.*
import java.io.IOException
import java.time.Instant
import java.util.UUID
import kotlin.coroutines.resume
import kotlinx.coroutines.*
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*

internal enum class AcademicItem(val kind: String? = null) {
    Timetable, Programs("program-selection"), Estimate, History("course-history"),
    Results("results"), Assessment("assessment"), Feeds, Syllabi,
}

internal enum class AcademicIssue {
    SignIn, Busy, WebView, Format, Empty, RefreshDegreeExplorer, Unavailable, LocalStorage,
    Conflict, ConfirmAgain, Invalid, Capacity, Missing, Marker, NoCalendar, Partial,
}

/** A personal, unverified final result. It is never a grade-plan component or a course credit. */
@Serializable
data class AcornGrade(val code: String, val title: String, val term: String, val mark: String, val letter: String) {
    val key: String get() = "$term/$code"
    override fun toString() = "AcornGrade(redacted)"
}

internal data class SchoolSelection(
    val calendar: Boolean = true, val programs: Boolean = false, val assessment: Boolean = false,
    val history: Boolean = false, val results: Boolean = false, val timetableOnly: Boolean = false,
) {
    val items get() = buildList {
        if (calendar) add(AcademicItem.Timetable)
        if (programs) { add(AcademicItem.Programs); add(AcademicItem.Estimate) }
        if (history) add(AcademicItem.History)
        if (results) add(AcademicItem.Results)
        if (assessment) add(AcademicItem.Assessment)
        if (calendar && !timetableOnly) { add(AcademicItem.Feeds); add(AcademicItem.Syllabi) }
    }
}

internal enum class SchoolSite(val host: String, val landing: String) {
    Acorn(SchoolConnect.ACORN_HOST, "https://${SchoolConnect.ACORN_HOST}/"),
    Degree("degreeexplorer.utoronto.ca", "https://degreeexplorer.utoronto.ca/degreeExplorer/"),
    Quercus(SchoolConnect.QUERCUS_HOST, "https://${SchoolConnect.QUERCUS_HOST}/"),
}

internal enum class SchoolRead(val site: SchoolSite, val path: String, val asset: String) {
    Programs(SchoolSite.Acorn, "/sws/rest/subjectpost/subjectposts", "programs"),
    Estimate(SchoolSite.Acorn, "/sws/rest/dashboard/programProgress", "program-progress"),
    Complete(SchoolSite.Acorn, "/sws/rest/history/academic/complete", "academic-history"),
    Recent(SchoolSite.Acorn, "/sws/rest/history/academic/recent", "academic-history"),
    Assessment(SchoolSite.Degree, "/degreeExplorer/rest/dxStudent/getStudentRecord", "assessment"),
}

internal class AcademicReadFailure(val issue: AcademicIssue, val field: AcademicField? = null, val http: Int? = null) : IOException("School read unavailable")
internal class SchoolProjection(val value: JsonElement, val receivedAt: Instant)

internal fun schoolProjection(json: JsonObject?, now: Instant): SchoolProjection {
    fun invalid(field: AcademicField = diagnosticField(json?.string("field"))): Nothing =
        throw AcademicReadFailure(AcademicIssue.Format, field, json?.int("http"))
    when (json?.string("status")) {
        "refresh" -> throw AcademicReadFailure(AcademicIssue.RefreshDegreeExplorer)
        "unavailable" -> throw AcademicReadFailure(AcademicIssue.Unavailable)
        "login" -> throw AcademicReadFailure(AcademicIssue.SignIn)
        "empty" -> throw AcademicReadFailure(AcademicIssue.Empty)
        "capacity" -> throw AcademicReadFailure(AcademicIssue.Capacity)
        "ok" -> Unit
        else -> invalid()
    }
    val value = json?.get("value") as? JsonObject ?: invalid(AcademicField.value)
    val at = (json["at"] as? JsonPrimitive)?.takeUnless { it.isString }?.longOrNull ?: invalid(AcademicField.at)
    if (at !in (now.toEpochMilli() - 60_000)..now.toEpochMilli()) invalid(AcademicField.at)
    return SchoolProjection(value, Instant.ofEpochMilli(at))
}

/** The production flow and the standalone probe use identical reads, never a native JS bridge. */
internal class SchoolWindow(
    private val view: WebView,
    private val current: () -> Boolean,
    private val navigation: () -> Int,
    private val login: (SchoolSite?) -> Unit,
) {
    var diagnostics = AcademicDiagnostics()
    private var site = SchoolSite.Acorn
    private val navigations get() = navigation()
    private fun check() {
        if (!current()) throw CancellationException("School window closed")
    }

    private fun onSite() = view.isShown && view.hasWindowFocus() && SchoolConnect.onHost(view.url, site.host)

    private suspend fun ready(target: SchoolSite, renew: Boolean = false) {
        check()
        val previous = navigations
        val moving = renew || (site != target && !SchoolConnect.onHost(view.url, target.host)) ||
            view.url.isNullOrBlank() || view.url == "about:blank" || (navigations > 0 && SchoolSite.entries.any { it != target && SchoolConnect.onHost(view.url, it.host) })
        site = target
        if (moving) {
            login(null)
            view.loadUrl(target.landing)
        }
        // Restoring focus doesn't cause navigation. A visible password form is for the member only.
        repeat(1200) {
            delay(250)
            check()
            if (!onSite() || navigations <= (if (moving) previous else 0) || view.progress != 100) {
                login(null)
                return@repeat
            }
            // Do not inject into the identity provider. Its own sign-in UI stays visible through SSO.
            val challenge = eval("self===top && location.origin==='https://%s' && document.visibilityState==='visible' ? "
                .format(target.host) + "Array.from(document.querySelectorAll('input[type=password],input[autocomplete=one-time-code]'))" +
                ".some(element => element.getClientRects().length > 0 && getComputedStyle(element).visibility !== 'hidden') : null")
            if (!onSite()) return@repeat
            login(if (challenge == "true") target else null)
            if (challenge == "false") return
        }
        throw AcademicReadFailure(if (view.progress == 100 && !onSite()) AcademicIssue.SignIn else AcademicIssue.Unavailable)
    }

    private suspend fun eval(script: String): String? = withTimeoutOrNull(4_000) {
        suspendCancellableCoroutine { result ->
            view.evaluateJavascript(script) { s -> if (result.isActive) result.resume(s) }
        }
    }

    suspend fun project(read: SchoolRead, selection: SchoolSelection): SchoolProjection {
        val history = read == SchoolRead.Complete || read == SchoolRead.Recent
        require(when (read) {
            SchoolRead.Programs, SchoolRead.Estimate -> selection.programs
            SchoolRead.Assessment -> selection.assessment
            else -> selection.history || selection.results
        })
        fun script(name: String) = view.context.assets.open("school/$name.js").bufferedReader().use { it.readText() }
        val fetch = script("academic-read")
        val transform = script(read.asset)
        val projector = if (!history) "(\n$transform\n)" else {
            val letters = JsonArray((0..100).map { JsonPrimitive(requireNotNull(UofTScale.gradeFor(it.toDouble())).letter) })
            "((raw,check) => (\n$transform\n)(raw,${selection.results},${selection.history},$letters,check))"
        }
        val route = AcademicRoute.valueOf(read.name)
        var refreshed = false
        var reassessed = false
        ready(read.site)
        while (true) {
            val start = navigations
            val slot = "__academic_" + UUID.randomUUID().toString().replace("-", "")
            val call = "\n('$slot','https://${read.site.host}','${read.path}',$projector,${read == SchoolRead.Complete})"
            var requiresLogin = false
            var reloadAssessment = false
            try {
                val started = eval(fetch + call)
                check()
                if (started == "false") requiresLogin = true
                else if (started != "true") throw AcademicReadFailure(AcademicIssue.Unavailable)
                else for (attempt in 0 until 90) {
                    delay(250)
                    check()
                    if (!onSite() || navigations != start) break
                    val text = eval("(()=>{if(location.origin!=='https://${site.host}'||self!==top)return null;" +
                        "return window.$slot})()") ?: throw AcademicReadFailure(AcademicIssue.Unavailable)
                    check()
                    if (!onSite() || start != navigations) break
                    if (text == "null") {
                        if (attempt == 89) throw AcademicReadFailure(AcademicIssue.Unavailable)
                        continue
                    }
                    if (text.length > 1_100_000) throw AcademicReadFailure(AcademicIssue.Capacity)
                    val wire = (parseJsonOrNull(text) as? JsonPrimitive)?.takeIf { it.isString }?.content
                    val json = wire?.let { parseJsonOrNull(it) } as? JsonObject
                    // The page can change these strings. Only enum names can leave this boundary.
                    for (name in json.array("checked").take(AcademicField.entries.size)) {
                        val token = (name as? JsonPrimitive)?.takeIf { it.isString }?.content ?: continue
                        val field = AcademicField.entries.firstOrNull { it.name == token } ?: continue
                        diagnostics.record(route, CheckState.Passed, field = field)
                    }
                    val result = try {
                        schoolProjection(json, Instant.now())
                    } catch (error: AcademicReadFailure) {
                        requiresLogin = error.issue == AcademicIssue.SignIn && !refreshed
                        reloadAssessment = read == SchoolRead.Assessment &&
                            error.issue == AcademicIssue.RefreshDegreeExplorer && !reassessed
                        diagnostics.record(route, if (requiresLogin || reloadAssessment) CheckState.Retrying else CheckState.Failed,
                            error.issue, json?.int("http"), error.field ?: diagnosticField(json?.string("field")))
                        if (!requiresLogin && !reloadAssessment) throw error
                        break
                    }
                    diagnostics.record(route, CheckState.Passed, http = json?.int("http"), field = AcademicField.projection)
                    return result
                }
            } finally {
                if (current() && SchoolConnect.onHost(view.url, read.site.host)) {
                    view.evaluateJavascript("if(location.origin==='https://${read.site.host}')window.${slot}Cancel?.()", null)
                }
            }
            if (reloadAssessment) {
                reassessed = true
                ready(read.site, renew = true)
                delay(1500)
                continue
            }
            if (requiresLogin && refreshed) throw AcademicReadFailure(AcademicIssue.SignIn)
            if (requiresLogin) refreshed = true
            ready(read.site, renew = requiresLogin && onSite() && navigations == start)
        }
    }


    private suspend fun collect(target: SchoolSite, call: String, mode: String): JsonElement {
        val bytes = view.context.assets.open("school/collect.js").use { it.readBytes() }
        if (AppIntegrity.sha256Hex(bytes) != AppIntegrity.COLLECT_JS_SHA256) throw AcademicReadFailure(AcademicIssue.WebView)
        val collector = SchoolConnect.injectable(bytes.toString(Charsets.UTF_8))
        val wrapper = view.context.assets.open("school/academic-collect.js").bufferedReader().use { it.readText() }
        val code = wrapper.replace("/* collector */", collector).replace("/* call */", call)
        var refreshed = false
        ready(target)
        while (true) {
            val start = navigations
            val slot = "__academic_" + UUID.randomUUID().toString().replace("-", "")
            var expired = false
            try {
                if (eval(code + "\n('$slot','https://" + target.host + "','$mode')") != "true") {
                    throw AcademicReadFailure(AcademicIssue.Unavailable)
                }
                for (poll in 1..360) {
                    delay(250)
                    check()
                    if (!onSite() || navigations != start) break
                    val raw = eval("self===top && location.origin==='https://" + target.host + "' ? window." + slot + " : null")
                    check()
                    if (!onSite() || navigations != start) break
                    if (raw == "null" && poll < 360) continue
                    val text = raw?.let { parseJsonOrNull(it) } as? JsonPrimitive
                    val value = text?.content?.let { parseJsonOrNull(it) } as? JsonObject
                        ?: throw AcademicReadFailure(AcademicIssue.Unavailable)
                    for (check in value.array("checks").take(160)) {
                        val route = AcademicRoute.entries.firstOrNull { it.name == check.string("route") } ?: continue
                        val http = check.int("http")
                        val issue = when {
                            check.bool("login") == true || http == 401 -> AcademicIssue.SignIn
                            http == null || http !in 200..299 -> AcademicIssue.Unavailable
                            else -> null
                        }
                        if (issue != null && route !in setOf(AcademicRoute.Timetable, AcademicRoute.Courses)) {
                            diagnostics.partial = true
                        }
                        diagnostics.record(route, if (issue == null) CheckState.Passed else CheckState.Failed, issue, http)
                    }
                    val issue = collectorIssue(value)
                    if (issue == AcademicIssue.SignIn && !refreshed) {
                        expired = true
                        break
                    }
                    if (issue != null) throw AcademicReadFailure(
                        if (value.string("error") == "too_large") AcademicIssue.Capacity else issue,
                        if (target == SchoolSite.Acorn) AcademicField.ics else AcademicField.response, value.int("status"))
                    return value
                }
            } finally {
                if (current() && SchoolConnect.onHost(view.url, target.host)) {
                    view.evaluateJavascript("if(location.origin==='https://" + target.host + "')window." + slot + "Cancel?.()", null)
                }
            }
            if (expired) refreshed = true
            ready(target, renew = expired && onSite() && navigations == start)
        }
    }

    suspend fun timetable(): String {
        val ics = SchoolConnect.acornCalendar(collect(SchoolSite.Acorn, "collectAcorn()", "calendar"))
            ?: throw AcademicReadFailure(AcademicIssue.Format, AcademicField.ics)
        try {
            val events = IncomingCalendarFile.parse("school.ics", ics).eventCount
            diagnostics.record(AcademicRoute.Timetable, CheckState.Passed, field = AcademicField.VCALENDAR, count = events)
            checkSchoolCalendar(ics)
        } catch (error: ApiException) {
            throw AcademicReadFailure(if (error.code == "calendar_too_large") AcademicIssue.Capacity else AcademicIssue.Format,
                when {
                    error.code == "invalid_calendar" -> AcademicField.VCALENDAR
                    error.code?.startsWith("invalid_calendar_") == true -> diagnosticField(error.code?.removePrefix("invalid_calendar_"))
                    else -> AcademicField.ics
                })
        }
        for (field in listOf(AcademicField.SUMMARY, AcademicField.DTSTART, AcademicField.VEVENT)) {
            diagnostics.record(AcademicRoute.Timetable, CheckState.Passed, field = field)
        }
        for (key in listOf("DTEND", "DURATION")) {
            val count = ics.lineSequence().count { it.substringBefore(':').substringBefore(';').equals(key, true) }
            if (count > 0) diagnostics.record(AcademicRoute.Timetable, CheckState.Passed, field = diagnosticField(key), count = count)
        }
        return ics
    }

    suspend fun courses(onlyFiles: Boolean): List<SchoolCourse> {
        val result = collect(SchoolSite.Quercus, "collectQuercus()", if (onlyFiles) "files" else "feeds")
        val courses = academicCourses(result, diagnostics, onlyFiles)
        return courses.map {
            if (onlyFiles) it.copy(feedUrl = null, assignments = null) else it.copy(files = emptyList())
        }
    }

    suspend fun syllabus(course: SchoolCourse, file: SchoolFile): ByteArray {
        if (course.id <= 0 || !file.id.matches(Regex("[0-9]+"))) throw AcademicReadFailure(AcademicIssue.Format, AcademicField.id)
        val call = "readQuercusFile(" + course.id + ",'" + file.id + "'," + SchoolConnect.MAX_FILE_BYTES + ")"
        val result = collect(SchoolSite.Quercus, call, "download")
        val data = result.string("base64") ?: throw AcademicReadFailure(AcademicIssue.Empty, AcademicField.files)
        return try {
            android.util.Base64.decode(data, android.util.Base64.DEFAULT)
        } catch (_: IllegalArgumentException) { throw AcademicReadFailure(AcademicIssue.Format, AcademicField.files) }
    }
}

internal fun SchoolProjection.programs(): AcornPrograms {
    if ((value["ACT"] as? JsonArray)?.isEmpty() == true) throw AcademicReadFailure(AcademicIssue.Empty, AcademicField.ACT)
    return parseAcornPrograms(value) ?: throw AcademicReadFailure(AcademicIssue.Format, AcademicField.ACT)
}

internal fun SchoolProjection.estimate() = parseAcornProgramProgress(value)
    ?: throw AcademicReadFailure(AcademicIssue.Format, AcademicField.postAssessments)

internal fun SchoolProjection.assessment() = parseDegreeExplorer(value, receivedAt)
    ?: throw AcademicReadFailure(AcademicIssue.Format, AcademicField.detailAssessments)

internal fun SchoolProjection.history(selection: SchoolSelection) =
    parseAcademicHistoryProjection(value, selection.results, selection.history)
        ?: throw AcademicReadFailure(AcademicIssue.Format, if (selection.history) AcademicField.rows else AcademicField.grades)
