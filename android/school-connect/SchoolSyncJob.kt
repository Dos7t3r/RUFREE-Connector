package ca.rufree.android

import android.content.Context
import android.util.Log
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.Toast
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import ca.rufree.core.ReadingStage
import ca.rufree.core.SavedTerm
import ca.rufree.core.ScheduleDifference
import ca.rufree.core.SchoolAssignment
import ca.rufree.core.SchoolConnect
import ca.rufree.core.SchoolCourse
import ca.rufree.core.SchoolFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

enum class SchoolStep { Consent, Acorn, Quercus, Review, Confirm, Uploading, Done }

/**
 * One manual school sync. It outlives the screen, so uploading carries on when the member leaves.
 * With [demo] it plays the same steps on made-up data: no school page, no request, nothing stored.
 */
class SchoolSyncJob private constructor(private val context: Context, private val model: AppModel, val demo: Boolean) {
    private val user = model.profile.id
    private val store = SchoolSyncStore(context)
    private var work: Job? = null
    private val files = mutableMapOf<String, ByteArray>()

    var step by mutableStateOf(if (!demo && store.consented(user)) SchoolStep.Acorn else SchoolStep.Consent)
    var note by mutableStateOf("")
    var busy by mutableStateOf(false)
        private set
    var address by mutableStateOf("")
        private set
    var pagesFinished by mutableIntStateOf(0)
        private set
    /** Non-null while a school page is being read. */
    var reading by mutableStateOf<ReadingStage?>(null)
        private set
    /** Which course (while reading) or file (while downloading). */
    var readingCount by mutableIntStateOf(0)
        private set
    var downloads by mutableIntStateOf(0)
        private set
    var ics by mutableStateOf<String?>(null)
        private set
    var courses by mutableStateOf<List<SchoolCourse>>(emptyList())
        private set
    var share by mutableStateOf(demo || store.share(user))
    var staged by mutableStateOf<List<SavedTerm>>(emptyList())
        private set
    /** Terms the member chose to switch to the school's version; the rest stay. */
    var switching by mutableStateOf<Set<String>>(emptySet())
    var timetableSent by mutableStateOf(false)
        private set
    var outcomes by mutableStateOf<List<CourseOutcome>>(emptyList())
        private set
    var onScreen = false

    /** The school page; gone once everything has been read from it. */
    var web: WebView? = null
        private set

    fun page(host: String): WebView = web ?: schoolWebView(context) { _, url ->
        address = url.substringBefore('?').substringAfter("://").substringBefore('/')
        pagesFinished += 1
    }.also {
        web = it
        it.loadUrl("https://$host/")
    }

    private fun closePage() {
        web?.let { (it.parent as? ViewGroup)?.removeView(it); it.destroy() }
        web = null
    }

    fun consent() {
        if (!demo) store.consent(user)
        step = SchoolStep.Acorn
    }

    /** [auto] runs after a page loads: not being signed in yet is then not worth a message. */
    fun read(auto: Boolean) {
        if (busy) return
        val acorn = step == SchoolStep.Acorn
        if (demo) return demoRead(acorn)
        val view = web ?: return
        val host = if (acorn) SchoolConnect.ACORN_HOST else SchoolConnect.QUERCUS_HOST
        if (!SchoolConnect.onHost(view.url, host)) {
            if (!auto) note = model.t("Finish signing in first.", "还没登录完，请先在页面里登录。")
            return
        }
        busy = true
        note = ""
        // Shown at once, so a tap or a finished sign-in never looks ignored.
        reading = if (acorn) ReadingStage.Timetable else ReadingStage.CourseList
        readingCount = 0
        work = model.scope.launch {
            try {
                val result = view.collect(host, if (acorn) "collectAcorn()" else "collectQuercus()") { path ->
                    val stage = SchoolConnect.readingStage(path) ?: return@collect
                    if (stage == ReadingStage.Announcements) readingCount += 1
                    reading = stage
                }
                val calendar = if (acorn) SchoolConnect.acornCalendar(result) else null
                val found = if (acorn) null else SchoolConnect.quercusCourses(result)
                when {
                    calendar != null -> {
                        ics = calendar
                        step = SchoolStep.Quercus
                        view.loadUrl("https://${SchoolConnect.QUERCUS_HOST}/")
                    }
                    found != null -> {
                        download(view, found)
                        courses = found
                        step = SchoolStep.Review
                        closePage()
                    }
                    !auto -> note = model.t("Nothing could be read. Finish signing in, then try again.", "没读到内容。请确认已经登录，再试一次。")
                }
            } finally {
                reading = null
                busy = false
            }
        }
    }

    /** Course files are fetched now, while the page is open, so uploading needs only the network. */
    private suspend fun download(view: WebView, found: List<SchoolCourse>) {
        val wanted = found.flatMap { course -> course.files.map { course to it } }.filter { "file:${it.second.id}" !in store.handled(user) }
        downloads = wanted.size
        readingCount = 0
        for ((course, file) in wanted) {
            reading = ReadingStage.Downloading
            readingCount += 1
            val started = System.currentTimeMillis()
            view.readSchoolFile(course.id, file)?.let { files[file.id] = it }
            Log.i("SchoolSync", "download ${course.code} ${System.currentTimeMillis() - started} ms")
        }
    }

    fun skipQuercus() {
        courses = emptyList()
        step = SchoolStep.Review
        closePage()
    }

    private fun run(block: suspend () -> Unit) {
        if (busy) return
        busy = true
        note = ""
        work = model.scope.launch {
            try {
                block()
            } catch (failure: Exception) {
                if (failure is CancellationException) throw failure
                note = failure.message ?: model.t("Something went wrong. Try again.", "出了点问题，请再试一次。")
                step = SchoolStep.Review
            } finally {
                busy = false
            }
        }
    }

    fun upload() = run {
        step = SchoolStep.Uploading
        timetableSent = false
        outcomes = emptyList()
        staged = if (demo) { delay(1_200); demoTerms } else ics?.let {
            store.recordUpload("timetable", it.length)
            model.client.stageSchoolTimetable(it)
        }.orEmpty()
        // Keeping is the default: the current timetable may hold the member's own edits.
        switching = emptySet()
        if (staged.any { it.needsConfirmation }) step = SchoolStep.Confirm else finish()
    }

    fun applyChoices() = run {
        step = SchoolStep.Uploading
        finish()
    }

    private suspend fun finish() {
        step = SchoolStep.Uploading
        if (!demo) staged.filter { !it.needsConfirmation || it.versionId in switching }.forEach { model.client.activateSchedule(it.versionId) }
        timetableSent = true
        outcomes = emptyList()
        for (course in courses) {
            val started = System.currentTimeMillis()
            outcomes = outcomes + if (demo) {
                delay(900)
                CourseOutcome(course.code, true, true, course.assignments?.size ?: 0, course.files.size, course.code == "STA256H5")
            } else {
                uploadCourse(model, { _, file -> files[file.id] }, store, user, course, share)
            }
            Log.i("SchoolSync", "upload ${course.code} ${System.currentTimeMillis() - started} ms")
        }
        if (!demo) {
            store.confirm(user, share)
            // Remembered even when kept, so the same difference does not nag again.
            ics?.let { store.saveTimetable(user, SchoolConnect.fingerprint(it)) }
            if (outcomes.none { it.failed }) store.succeeded(user)
        }
        files.clear()
        step = SchoolStep.Done
        if (!onScreen) Toast.makeText(context, model.t("School sync finished", "学校同步完成了"), Toast.LENGTH_LONG).show()
    }

    private fun demoRead(acorn: Boolean) {
        busy = true
        work = model.scope.launch {
            try {
                if (acorn) {
                    reading = ReadingStage.Timetable
                    delay(1_500)
                    ics = "BEGIN:VCALENDAR\nSUMMARY:MAT232H5 PHY245H5 STA256H5 PHL204H5\nEND:VCALENDAR"
                    step = SchoolStep.Quercus
                } else {
                    reading = ReadingStage.CourseList
                    delay(800)
                    demoCourses.forEachIndexed { index, _ ->
                        readingCount = index + 1
                        for (stage in listOf(ReadingStage.Announcements, ReadingStage.Files, ReadingStage.Assignments)) {
                            reading = stage
                            delay(350)
                        }
                    }
                    courses = demoCourses
                    step = SchoolStep.Review
                }
            } finally {
                reading = null
                busy = false
            }
        }
    }

    /** Debug previews start anywhere in the flow. */
    private fun jump(to: SchoolStep) {
        if (to >= SchoolStep.Quercus) ics = "BEGIN:VCALENDAR\nSUMMARY:MAT232H5 PHY245H5 STA256H5 PHL204H5\nEND:VCALENDAR"
        if (to >= SchoolStep.Review) courses = demoCourses
        step = to
        if (to == SchoolStep.Confirm) staged = demoTerms
        if (to == SchoolStep.Uploading) run { finish() }
        if (to == SchoolStep.Done) {
            timetableSent = true
            outcomes = demoCourses.map { CourseOutcome(it.code, true, true, it.assignments?.size ?: 0, it.files.size, false) }
        }
    }

    private fun cancel() {
        work?.cancel()
        closePage()
        files.clear()
    }

    companion object {
        /** The real sync in progress, if any. */
        var current by mutableStateOf<SchoolSyncJob?>(null)
            private set

        fun open(context: Context, model: AppModel): SchoolSyncJob =
            current?.takeIf { it.user == model.profile.id }
                ?: SchoolSyncJob(context.applicationContext, model, demo = false).also { current = it }

        fun demo(context: Context, model: AppModel, at: SchoolStep) =
            SchoolSyncJob(context.applicationContext, model, demo = true).also { it.jump(at) }

        /** Leaving the screen: an upload carries on, anything earlier is thrown away. */
        fun close(job: SchoolSyncJob) {
            job.onScreen = false
            if (!job.demo && job.step == SchoolStep.Uploading) return
            job.cancel()
            if (current === job) current = null
        }

        fun drop() {
            current?.cancel()
            current = null
        }

        private val demoCourses = listOf("MAT232H5", "PHY245H5", "STA256H5", "PHL204H5").mapIndexed { index, code ->
            SchoolCourse(
                id = index.toLong(), code = code, feedUrl = "https://q.utoronto.ca/demo",
                files = listOf(SchoolFile("$index", "$code Course Outline.pdf", "application/pdf")),
                assignments = List(index * 7) { SchoolAssignment(it.toLong(), "A$it", "2027-01-01T00:00:00Z") },
                complete = true,
            )
        }
        private val demoTerms = listOf(
            SavedTerm("demo", "2026 Fall", 2, 2, 0, 212, listOf(
                ScheduleDifference("PHY245H5", "PRA0102", "removed"), ScheduleDifference("PHY245H5", "PRA0101", "added", "Fri · 11:00 AM - 2:00 PM · DV 1109"),
                ScheduleDifference("PHY245H5", "TUT0102", "removed"), ScheduleDifference("PHY245H5", "TUT0101", "added", "Fri · 11:00 AM - 1:00 PM · MN 3220"),
            )),
        )
    }
}
