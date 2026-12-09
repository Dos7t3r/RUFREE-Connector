package ca.rufree.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SchoolConnectTest {
    @Test fun theAppShipsTheExtensionsCollectorUnchanged() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "extension/collect.js").exists() }
        assertEquals(File(root, "extension/collect.js").readText(), File(root, "android/app/src/main/assets/school/collect.js").readText())
        assertFalse(SchoolConnect.injectable(File(root, "extension/collect.js").readText()).contains("\nexport "))
    }

    @Test fun onlyTheExactSchoolHostIsRead() {
        assertTrue(SchoolConnect.onHost("https://q.utoronto.ca/courses?x=a b", SchoolConnect.QUERCUS_HOST))
        listOf("http://q.utoronto.ca/", "https://q.utoronto.ca.evil.test/", "https://evil.test/q.utoronto.ca", "https://q.utoronto.ca@evil.test/", null)
            .forEach { assertFalse(it ?: "null", SchoolConnect.onHost(it, SchoolConnect.QUERCUS_HOST)) }
    }

    @Test fun anUnreadableAssignmentListStaysUnknown() {
        val courses = SchoolConnect.quercusCourses(parseJsonOrNull("""{"ok":true,"courses":[
            {"id":1,"code":"MAT137Y1","feedUrl":"https://evil.test/x.atom","files":[{"id":"9","name":"Syllabus.pdf"}],"assignments":null,"complete":false},
            {"id":2,"code":"CSC148H1","feedUrl":"https://q.utoronto.ca/feeds/announcements/enrollment_a.atom","files":[],"assignments":[{"id":7,"title":"A1","dueAt":"2027-01-10T04:59:00Z"}],"complete":true}
        ]}"""))!!
        assertNull(courses[0].assignments)
        assertNull(courses[0].feedUrl)
        assertEquals(1, courses[1].assignments!!.size)
        assertFalse(courses[1].toString().contains("atom"))
        assertNull(SchoolConnect.quercusCourses(parseJsonOrNull("""{"ok":false,"status":401}""")))
    }

    @Test fun reExportingDoesNotCountAsAChange() {
        val first = "BEGIN:VCALENDAR\nBEGIN:VEVENT\nDTSTAMP:1\nUID:a\nSUMMARY:MAT137Y1 LEC0101\nEND:VEVENT\nEND:VCALENDAR"
        assertEquals(SchoolConnect.fingerprint(first), SchoolConnect.fingerprint(first.replace("DTSTAMP:1", "DTSTAMP:2").replace("UID:a", "UID:b")))
        assertNotEquals(SchoolConnect.fingerprint(first), SchoolConnect.fingerprint(first.replace("LEC0101", "LEC0201")))
        assertEquals(listOf("MAT137Y1"), SchoolConnect.courseCodes(first))
    }

    @Test fun replacingAnExistingTimetableNeedsConfirmation() {
        val terms = SchoolConnect.savedTerms(parseJsonOrNull("""{"saved":[
            {"id":"v1","termName":"Fall","diff":{"added":5,"previousMeetings":0,"items":[]}},
            {"id":"v2","termName":"Winter","diff":{"added":1,"previousMeetings":150,"items":[{"course":"B","section":"TUT0101","kind":"added","after":"Fri"}]}}
        ]}""")!!)
        assertEquals(listOf(false, true), terms.map { it.needsConfirmation })
    }

    @Test fun aSectionSwapReadsAsOneChange() {
        val changes = SchoolConnect.sectionChanges(listOf(
            ScheduleDifference("PHY245H5", "PRA0102", "removed"), ScheduleDifference("PHY245H5", "PRA0101", "added"),
            ScheduleDifference("PHY245H5", "TUT0102", "removed"), ScheduleDifference("PHY245H5", "TUT0101", "added"),
            ScheduleDifference("MAT232H5", "LEC0101", "removed"),
        ))
        assertEquals(
            listOf("PRA0102>PRA0101", "TUT0102>TUT0101", "LEC0101>null"),
            changes.map { "${it.from}>${it.to}" },
        )
    }

    @Test fun everyPathTheCollectorAsksForHasAStage() {
        val root = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "extension/collect.js").exists() }
        val asked = Regex("(?:api|fetch)\\([`\"](/[^`\"]+)[`\"]").findAll(File(root, "extension/collect.js").readText()).map { it.groupValues[1] }.toList()
        assertTrue(asked.size >= 8)
        asked.forEach { assertTrue(it, SchoolConnect.readingStage(it) != null) }
    }

    @Test fun termsAreTriedCurrentFirst() {
        val terms = listOf(AcademicTermItem("w", "W", "2027-01-05", "2027-04-30"), AcademicTermItem("f", "F", "2026-09-02", "2026-12-23"))
        assertEquals(listOf("f", "w"), SchoolConnect.termOrder(terms, "2026-12-07"))
    }
}
