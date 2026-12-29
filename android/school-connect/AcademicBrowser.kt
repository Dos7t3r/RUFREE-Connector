package ca.rufree.android

import android.content.Context
import android.view.ViewGroup
import android.webkit.WebView
import ca.rufree.core.*

/** A single profile for the foreground run. The UI attaches view inside its secure window;
 * a redirect to sign-in pauses reads. Never evaluate on the identity provider. */
internal interface AcademicSource : AutoCloseable {
    val view: WebView?
    fun observe(diagnostics: AcademicDiagnostics) {}
    suspend fun files(): List<SchoolCourse> = courses().map { it.copy(feedUrl = null, assignments = null) }
    suspend fun project(read: SchoolRead, selection: SchoolSelection): SchoolProjection
    suspend fun timetable(): String
    suspend fun courses(): List<SchoolCourse>
    suspend fun syllabus(course: SchoolCourse, file: SchoolFile): ByteArray
}

internal class AcademicBrowser(
    context: Context,
    private val current: () -> Boolean,
    private val login: (SchoolSite?) -> Unit,
    private val address: (String?) -> Unit,
) : AcademicSource {
    private val profile = acornProfileName()
    private var closed = false
    private var navigations = 0
    override val view = openAcorn(context, profile, { navigations++ }) {
        address(try { java.net.URI(it.orEmpty()).host } catch (_: java.net.URISyntaxException) { null })
    }

    private val reader = SchoolWindow(view, { !closed && current() }, { navigations }, login)
    override fun observe(diagnostics: AcademicDiagnostics) { reader.diagnostics = diagnostics }
    override suspend fun project(read: SchoolRead, selection: SchoolSelection) = reader.project(read, selection)
    override suspend fun timetable() = reader.timetable()
    override suspend fun courses() = reader.courses(onlyFiles = false)
    override suspend fun files() = reader.courses(onlyFiles = true)
    override suspend fun syllabus(course: SchoolCourse, file: SchoolFile) = reader.syllabus(course, file)

    override fun close() {
        if (closed) return
        closed = true
        (view.parent as? ViewGroup)?.removeView(view)
        closeAcorn(view, profile)
        address(null)
        login(null)
    }

}
