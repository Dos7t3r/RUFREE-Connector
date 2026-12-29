package ca.rufree.core

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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

    @Test fun onlyExplicitNonnegativeMeetingCountsCanBeStaged() {
        fun saved(diff: String) = SchoolConnect.savedTerms(parseJsonOrNull("""{"saved":[
            {"id":"new","diff":{"previousMeetings":0}},
            {"id":"other"$diff}
        ]}""")!!)
        val invalid = listOf("", ""","diff":{}""", ""","diff":null""", ""","diff":[]""") +
            listOf("null", "false", "true", "[]", "{}", "\"0\"", "\"34\"", "-1", "-0", "0.0", "1.5", "1e0", "2147483648")
                .map { ""","diff":{"previousMeetings":$it}""" }
        for (diff in invalid) {
            val error = assertThrows(diff, ApiException::class.java) { saved(diff) }
            assertEquals("invalid_response", error.code)
        }
        val terms = saved(""","diff":{"previousMeetings":2147483647}""")
        assertEquals(listOf(0, Int.MAX_VALUE), terms.map { it.previousMeetings })
    }

    @Test fun theSchoolsVersionIsChosenUnlessTheMemberKeepsTheirs() {
        val terms = SchoolConnect.savedTerms(parseJsonOrNull("""{"saved":[
            {"id":"v1","termName":"Fall","diff":{"added":5,"previousMeetings":0,"items":[]}},
            {"id":"v2","termName":"Winter","diff":{"added":1,"previousMeetings":150,"items":[]}},
            {"id":"v3","termName":"Summer","diff":{"removed":2,"previousMeetings":40,"items":[]}}
        ]}""")!!)
        assertEquals(setOf("v2", "v3"), SchoolConnect.switchedByDefault(terms))
        assertEquals(emptySet<String>(), SchoolConnect.switchedByDefault(terms.take(1)))
        assertEquals(emptySet<String>(), SchoolConnect.switchedByDefault(emptyList()))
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

    @Test fun onlyOrdinarySyncCanRequestQuercusAndKeepItsAutoSyncConsent() {
        assertEquals(listOf(SchoolSyncPurpose.Ordinary), SchoolSyncPurpose.entries.filter { it.includesQuercus })
        assertEquals(4, SchoolSyncPurpose.entries.size) // Grades have no ordinary collector mode.
    }

    @Test fun activationRespectsTheSelectedRunEvenWithStaleSelections() {
        val terms = SchoolConnect.savedTerms(parseJsonOrNull("""{"saved":[
            {"id":"new","termName":"Winter","diff":{"previousMeetings":0,"added":4}},
            {"id":"changed","termName":"Fall","diff":{"previousMeetings":26,"removed":1}}
        ]}""")!!)
        val everything = setOf("new", "changed")
        fun activated(purpose: SchoolSyncPurpose, selected: Set<String>) =
            terms.filter { purpose.shouldActivate(it, selected) }.map { it.versionId }
        for (purpose in listOf(SchoolSyncPurpose.Ordinary, SchoolSyncPurpose.TimetableOnly)) {
            assertTrue(purpose.asksToSwitch(terms))
            assertFalse(purpose.asksToSwitch(terms.take(1)))
            assertEquals(listOf("new", "changed"), activated(purpose, purpose.initialSwitches(terms)))
            assertEquals(listOf("new"), activated(purpose, emptySet()))
        }
        val update = SchoolSyncPurpose.UpdateExisting
        assertTrue(update.asksToSwitch(terms))
        assertFalse(update.asksToSwitch(terms.take(1)))
        assertTrue(activated(update, update.initialSwitches(terms)).isEmpty())
        assertEquals(listOf("changed"), activated(update, everything))
        val backup = SchoolSyncPurpose.Backup
        assertFalse(backup.asksToSwitch(terms))
        assertTrue(backup.initialSwitches(terms).isEmpty())
        assertTrue(activated(backup, everything).isEmpty())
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

class SchoolActivityTest {
    @Test fun idsBecomePlaceholdersAndDownloadUrlsLoseTheirTokens() {
        assertEquals("/api/v1/courses/:id/files/:id", SchoolActivity.generic("/api/v1/courses/31/files/5"))
        assertEquals("/api/v1/courses?enrollment_state=active&per_page=50", SchoolActivity.generic("/api/v1/courses?enrollment_state=active&per_page=50"))
        val download = SchoolActivity.generic("https://q.utoronto.ca/files/5/download?download_frd=1&verifier=SECRETTOKEN")
        assertEquals("/files/:id/download (file download)", download)
        assertFalse(download.contains("SECRETTOKEN"))
    }

    @Test fun readsAreGroupedAndNothingPrivateIsKept() {
        val raw = SchoolActivity.append(null, SchoolActivity.readEntry(5, "q.utoronto.ca", listOf("/courses/1/announcements", "/courses/2/announcements", "/api/v1/users/self/profile")))
        val entries = SchoolActivity.parse(SchoolActivity.append(raw, SchoolActivity.uploadEntry(9, "assignments", 4)))
        assertEquals(2, entries.size)
        // Newest first.
        assertEquals("assignments", entries[0].name)
        assertEquals(4, entries[0].amount)
        assertFalse(entries[0].read)
        assertEquals(listOf("/courses/:id/announcements" to 2, "/api/v1/users/self/profile" to 1), entries[1].requests)
    }

    @Test fun theRecordIsCapped() {
        var raw: String? = null
        for (i in 1..SchoolActivity.KEEP + 20) raw = SchoolActivity.append(raw, SchoolActivity.uploadEntry(i.toLong(), "file", i))
        val entries = SchoolActivity.parse(raw)
        assertEquals(SchoolActivity.KEEP, entries.size)
        assertEquals(SchoolActivity.KEEP + 20, entries.first().amount)
    }

    @Test fun brokenStorageIsIgnoredNotFatal() {
        assertTrue(SchoolActivity.parse("not json").isEmpty())
        assertTrue(SchoolActivity.parse(null).isEmpty())
        assertEquals(1, SchoolActivity.parse(SchoolActivity.append("garbage", SchoolActivity.uploadEntry(1, "feed", 1))).size)
    }
}
