package ca.rufree.android

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.core.content.edit
import ca.rufree.core.ActivityEntry
import ca.rufree.core.ApiException
import ca.rufree.core.SchoolActivity
import ca.rufree.core.SchoolConnect
import ca.rufree.core.SchoolCourse
import ca.rufree.core.SchoolFile
import ca.rufree.core.SchoolImportOutcome
import ca.rufree.core.SchoolImportOutcome.*
import ca.rufree.core.TorontoTime
import ca.rufree.core.parseJsonOrNull
import ca.rufree.core.string
import ca.rufree.core.bool
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.Dispatchers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonPrimitive

/** What this phone remembers about school sync, kept per RUFREE account. */
class SchoolSyncStore(context: Context) {
    private val prefs = context.getSharedPreferences("school-sync", Context.MODE_PRIVATE)

    private fun key(user: String, name: String) = "$user.$name"
    // Acknowledging the notice grants no access and never enables background collection.
    fun sawNotice(user: String) = prefs.getInt(key(user, "notice"), 0) == SchoolConnect.CONSENT_VERSION
    fun acknowledgeNotice(user: String) = prefs.edit { putInt(key(user, "notice"), SchoolConnect.CONSENT_VERSION) }
    fun consented(user: String) = prefs.getInt(key(user, "consent"), 0) == SchoolConnect.CONSENT_VERSION
    fun consent(user: String) = prefs.edit().putInt(key(user, "consent"), SchoolConnect.CONSENT_VERSION).apply()
    /** True once the member has confirmed one upload; silent runs do nothing before that. */
    fun confirmed(user: String) = prefs.getBoolean(key(user, "confirmed"), false)
    // Sampled when the job opens, before the first notice is acknowledged.
    // Older grade-only visits may have left just the notice. This signal can
    // only narrow defaults. It never grants access or skips a renewed notice.
    fun returning(user: String, server: String) = prefs.contains(key(user, "notice")) ||
        prefs.contains(key(user, "consent")) || confirmed(user) || timetable(user) != null ||
        prefs.getBoolean(key(user, "visited.$server"), false)
    fun visited(user: String, server: String) = prefs.edit { putBoolean(key(user, "visited.$server"), true) }
    fun share(user: String) = prefs.getBoolean(key(user, "share"), true)
    fun lastSuccess(user: String) = prefs.getLong(key(user, "success"), 0)
    fun lastRun(user: String) = prefs.getLong(key(user, "run"), 0)
    fun timetable(user: String) = prefs.getString(key(user, "timetable"), null)
    fun timetableChanged(user: String) = prefs.getBoolean(key(user, "changed"), false)
    fun handled(user: String): Set<String> = prefs.getStringSet(key(user, "handled"), emptySet()).orEmpty()

    // Legacy "file:" also includes oversize skips. Only a server receipt proves acceptance.
    fun uploaded(user: String, id: String) = "accepted:$id" in handled(user)
    fun ran(user: String) = prefs.edit().putLong(key(user, "run"), System.currentTimeMillis()).apply()
    fun succeeded(user: String) = prefs.edit().putLong(key(user, "success"), System.currentTimeMillis()).apply()
    fun confirm(user: String, share: Boolean) = prefs.edit().putBoolean(key(user, "confirmed"), true).putBoolean(key(user, "share"), share).apply()
    fun saveTimetable(user: String, fingerprint: String) = prefs.edit().putString(key(user, "timetable"), fingerprint).putBoolean(key(user, "changed"), false).apply()
    fun markTimetableChanged(user: String) = prefs.edit().putBoolean(key(user, "changed"), true).apply()
    fun handle(user: String, item: String) = prefs.edit().putStringSet(key(user, "handled"), handled(user) + item).apply()
    fun clear() {
        prefs.edit().clear().apply()
        activityPrefs.edit().clear().apply()
    }

    // What was really asked of the school and sent to RUFREE (see SchoolActivity): paths and counts only.
    private val activityPrefs = context.getSharedPreferences("school-activity", Context.MODE_PRIVATE)
    @Synchronized private fun add(entry: kotlinx.serialization.json.JsonObject) {
        activityPrefs.edit().putString("log", SchoolActivity.append(activityPrefs.getString("log", null), entry)).apply()
    }
    fun recordRead(host: String, trail: List<String>) { if (trail.isNotEmpty()) add(SchoolActivity.readEntry(System.currentTimeMillis(), host, trail)) }
    fun recordUpload(kind: String, amount: Int) = add(SchoolActivity.uploadEntry(System.currentTimeMillis(), kind, amount))
    fun activity(): List<ActivityEntry> = SchoolActivity.parse(activityPrefs.getString("log", null))
    fun clearActivity() = activityPrefs.edit().clear().apply()
}

/** Forgets the school sign-in and everything remembered about syncing. */
fun forgetSchool(context: Context, reportCancellation: Boolean = false) {
    AcademicSyncRun.disconnect()
    SchoolSyncJob.cancelSilent()
    val sync = SchoolSyncJob.current
    if (reportCancellation && sync?.canCancelHandoff == true) sync.cancelHandoff()
    else SchoolSyncJob.drop()
    SchoolSyncStore(context).clear()
    runCatching {
        CookieManager.getInstance().removeAllCookies(null)
        CookieManager.getInstance().flush()
    }
    runCatching { WebStorage.getInstance().deleteAllData() }
}

/**
 * A web view that only ever runs the collector, and only on the exact school host. No native object
 * is exposed to pages: results are left on `window` and polled.
 */
@Suppress("DEPRECATION")
@SuppressLint("SetJavaScriptEnabled")
fun schoolWebView(context: Context, onPage: (WebView, String) -> Unit): WebView = WebView(context).apply {
    settings.javaScriptEnabled = true
    settings.domStorageEnabled = true
    settings.allowFileAccess = false
    settings.allowContentAccess = false
    settings.saveFormData = false
    settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
    webViewClient = object : WebViewClient() {
        // Block non-HTTPS schemes (http, file, intent, javascript, content) to prevent downgrade/intent injection.
        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url?.scheme?.lowercase(java.util.Locale.ROOT)
            return scheme != "https"
        }

        override fun onPageFinished(view: WebView, url: String) {
            CookieManager.getInstance().flush()
            onPage(view, url)
        }
    }
}

/** A page that never answers must not hold the sync forever. */
private suspend fun WebView.evaluate(script: String): String = withTimeoutOrNull(10_000) {
    suspendCancellableCoroutine { done -> evaluateJavascript(script) { if (done.isActive) done.resume(it ?: "null") } }
} ?: "null"

/**
 * Runs one function of the collector on [host]; null when the page is elsewhere or it took too long.
 * [onRequest] hears each path the collector asks for, so the screen can say what is being read.
 */
suspend fun WebView.collect(host: String, call: String, onRequest: (String) -> Unit = {}): JsonElement? = withContext(Dispatchers.Main) {
    if (!SchoolConnect.onHost(url, host)) return@withContext null
    val rawBytes = context.assets.open("school/collect.js").use { it.readBytes() }
    if (!AppIntegrity.verifyAssetSha256(rawBytes, AppIntegrity.COLLECT_JS_SHA256, AppIntegrity.isDebuggable(context))) {
        return@withContext null
    }
    val module = rawBytes.toString(Charsets.UTF_8)
    val slot = "__rufree${System.nanoTime()}"
    evaluate(
        "(()=>{window.$slot=null;window.${slot}p=[];" +
            // Shadows fetch inside this scope only; the shared collector stays as it is.
            "const fetch=(u,o)=>{window.${slot}p.push(String(u));return window.fetch(u,o)};" +
            "${SchoolConnect.injectable(module)};" +
            "Promise.resolve($call).then(r=>{window.$slot=JSON.stringify(r)},()=>{window.$slot='{\"ok\":false}'})})()",
    )
    var seen = 0
    // Every path asked of the school is kept for the Activity page (paths only, see SchoolActivity).
    val trail = mutableListOf<String>()
    try {
        repeat(360) {
            delay(250)
            if (!SchoolConnect.onHost(url, host)) return@withContext null
            val asked = parseJsonOrNull(evaluate("window.${slot}p.slice($seen)")) as? JsonArray
            asked?.forEach { path -> (path as? JsonPrimitive)?.content?.let { trail.add(it); onRequest(it) } }
            seen += asked?.size ?: 0
            val raw = evaluate("window.$slot")
            val text = (parseJsonOrNull(raw) as? JsonPrimitive)?.takeIf { it.isString }?.content
            if (text != null) {
                evaluate("delete window.$slot;delete window.${slot}p")
                return@withContext parseJsonOrNull(text)
            }
        }
        null
    } finally {
        SchoolSyncStore(context).recordRead(host, trail)
    }
}

suspend fun WebView.readSchoolFile(courseId: Long, file: SchoolFile): ByteArray? {
    if (!file.id.all { it.isDigit() }) return null
    val result = collect(SchoolConnect.QUERCUS_HOST, "readQuercusFile($courseId,\"${file.id}\",${SchoolConnect.MAX_FILE_BYTES})")
    if (result?.bool("ok") != true) return if (result?.string("error") == "too_large") ByteArray(0) else null
    val base64 = result.string("base64") ?: return null
    return android.util.Base64.decode(base64, android.util.Base64.DEFAULT)
}

data class CourseOutcome(
    val code: String,
    val inTimetable: Boolean,
    val feed: Boolean,
    val assignments: Int,
    val files: Int,
    val failed: Boolean,
    val feedOutcome: SchoolImportOutcome = Skipped,
    val assignmentOutcome: SchoolImportOutcome = Skipped,
    val fileOutcome: SchoolImportOutcome = Skipped,
)

/**
 * Sends what was read for one course, as the signed-in member. A feed that is already saved is left
 * alone so the member's own sharing choice is never overwritten.
 */
suspend fun uploadCourse(
    model: AppModel,
    read: suspend (SchoolCourse, SchoolFile) -> ByteArray?,
    store: SchoolSyncStore,
    user: String,
    course: SchoolCourse,
    share: Boolean,
    handoff: Boolean = false,
    requireFileReceipt: Boolean = false,
): CourseOutcome {
    val server = model.client.baseUrl
    val session = model.taskOwner
    val worker = currentCoroutineContext()
    fun stillMe() {
        worker.ensureActive()
        if (model.taskOwner != session || model.profile.id != user || model.client.baseUrl != server) throw CancellationException("Account changed")
    }
    suspend fun attempt(block: suspend () -> SchoolImportOutcome): SchoolImportOutcome {
        return try {
            stillMe()
            block()
        } catch (failure: CancellationException) {
            throw failure
        } catch (failure: Exception) {
            // A lost acknowledgement is not permission to send the same file or feed again.
            if (requireFileReceipt) throw failure
            Failed
        }
    }

    stillMe()
    val (terms, versions) = model.client.schedules()
    stillMe()
    val active = versions.filter { it.status == "active" }.mapNotNull { it.termId }.toSet()
    val order = SchoolConnect.termOrder(terms.filter { it.id in active }, java.time.LocalDate.now(TorontoTime.schoolZone).toString())
    val saved = model.client.courseFeeds().feeds
    stillMe()
    var termId = saved.firstOrNull { it.courseCode == course.code && it.termId in order }?.termId
    var feedOutcome = if (termId != null) Unchanged else Skipped
    var inTimetable = true
    var assignments = 0

    val url = course.feedUrl
    // Once saved, a feed the member later removes is not put back.
    val feedKey = "feed:${course.id}"
    if (termId == null && url != null && feedKey !in store.handled(user)) {
        feedOutcome = attempt {
            for (id in order) {
                stillMe()
                try {
                    val receipt = model.client.saveCourseFeed(id, course.code, url, share, showName = false)
                    if (handoff && receipt.savedFeedId.isNullOrBlank()) return@attempt Failed
                    stillMe()
                    store.recordUpload("feed", if (share) 1 else 0)
                    termId = id
                    break
                } catch (failure: ApiException) {
                    // A term without this course answers 400 with no code: try the next one.
                    if (failure.code != "wrong_term" && !(failure.status == 400 && failure.code == null)) throw failure
                }
            }
            if (termId == null) Skipped else Saved
        }
    }
    val feed = termId != null
    if (feed) store.handle(user, feedKey)
    val assignmentRows = course.assignments
    val assignmentOutcome = if (assignmentRows == null) Failed else attempt {
        inTimetable = model.client.saveQuercusAssignments(course)
        stillMe()
        if (!inTimetable) Skipped else {
            assignments = assignmentRows.size
            store.recordUpload("assignments", assignments)
            if (course.complete) Saved else Partial
        }
    }

    var files = 0
    val fileReceipts = mutableListOf<SchoolImportOutcome>()
    for (file in course.files) {
        val key = "file:${file.id}"
        if (if (requireFileReceipt) store.uploaded(user, file.id) else key in store.handled(user)) continue
        val targets = termId?.let(::listOf) ?: order
        if (!inTimetable || targets.isEmpty()) break
        fileReceipts += attempt {
            val bytes = read(course, file) ?: throw ApiException("Could not read the file", 0)
            stillMe()
            // Empty: over the library's size limit, so do not fetch it again.
            if (bytes.isEmpty()) {
                store.handle(user, key)
                return@attempt Skipped
            }
            for ((index, target) in targets.withIndex()) {
                stillMe()
                try {
                    val receipt = model.client.uploadSchoolSyllabus(course.code, target, file.name, bytes, file.type)
                    stillMe()
                    if (receipt == Saved) store.recordUpload("file", bytes.size)
                    store.handle(user, key)
                    store.handle(user, "accepted:${file.id}")
                    files += 1
                    return@attempt receipt
                } catch (failure: ApiException) {
                    if (failure.status != 400 || index == targets.lastIndex) throw failure
                }
            }
            Skipped
        }
    }
    val fileOutcome = SchoolImportOutcome.combine(fileReceipts)
    val failed = feedOutcome == Failed || fileOutcome in setOf(Failed, Partial) || assignmentOutcome == Failed && (handoff || course.assignments != null)
    return CourseOutcome(course.code, inTimetable, feed, assignments, files, failed, feedOutcome, assignmentOutcome, fileOutcome)
}

/** Opens a school page in a hidden view and reads it; null when the school asks to sign in. */
private suspend fun WebView.visit(host: String, call: String): JsonElement? {
    loadUrl("https://$host/")
    // Sign-in redirects finish several pages; give the school up to 30 seconds to land on its own host.
    repeat(60) {
        delay(500)
        if (SchoolConnect.onHost(url, host) && progress == 100) {
            delay(1_500)
            if (SchoolConnect.onHost(url, host)) return collect(host, call)
        }
    }
    return null
}

/**
 * The automatic update on opening the app. Nothing happens before the member has confirmed one
 * upload, and the timetable is never changed from here: a difference only raises a flag.
 */
suspend fun silentSchoolSync(context: Context, model: AppModel) = SchoolSyncJob.runSilent(model) {
    val user = model.profile.id
    val session = model.taskOwner
    val server = model.client.baseUrl
    val store = SchoolSyncStore(context)
    if (user.isEmpty() || !store.confirmed(user)) return@runSilent
    if (System.currentTimeMillis() - store.lastRun(user) < SchoolConnect.SILENT_EVERY_MS) return@runSilent
    val worker = currentCoroutineContext()
    fun stillMe() {
        worker.ensureActive()
        if (model.taskOwner != session || model.profile.id != user || model.client.baseUrl != server) throw CancellationException("Account changed")
    }
    var web: WebView? = null
    try {
        store.ran(user)
        web = schoolWebView(context) { _, _ -> }
        val ics = SchoolConnect.acornCalendar(web.visit(SchoolConnect.ACORN_HOST, "collectAcorn()"))
        stillMe()
        if (ics != null && SchoolConnect.fingerprint(ics) != store.timetable(user)) store.markTimetableChanged(user)
        val courses = SchoolConnect.quercusCourses(web.visit(SchoolConnect.QUERCUS_HOST, "collectQuercus()")) ?: return@runSilent
        var complete = true
        for (course in courses) {
            stillMe()
            complete = !uploadCourse(model, { c, f -> web.readSchoolFile(c.id, f) }, store, user, course, store.share(user)).failed && complete
        }
        stillMe()
        if (complete) store.succeeded(user)
    } catch (failure: Exception) {
        // Silent by design; the next open tries again.
        if (failure is CancellationException) throw failure
    } finally {
        web?.destroy()
    }
}
