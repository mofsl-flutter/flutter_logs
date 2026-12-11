package com.flutter.logs.plogs.flutter_logs

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * Plain JVM tests (no Android, no Robolectric) for [DailyLineWriter], the writer
 * behind FlutterLogs.logLine.
 *
 * It must append the line verbatim plus one "\n" to `<root>/<day>/<stream>.<ext>`,
 * keep every stream's state apart (the bug of the shared data-log part-file
 * globals), cap a file per day, and never throw.
 */
class DailyLineWriterTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private lateinit var root: File
    private var day = "11122026"

    @Before
    fun setUp() {
        // A "Logs" folder that does not exist yet: the writer must create the day folder under it.
        root = File(tmp.root, "Logs")
        day = "11122026"
    }

    private fun writer(cap: Long = DailyLineWriter.DEFAULT_DAILY_CAP_BYTES) =
        DailyLineWriter(logsRoot = { root }, today = { day }, dailyCapBytes = cap)

    private fun fileOf(stream: String, ext: String = "log", forDay: String = day) =
        File(File(root, forDay), "$stream.$ext")

    private fun File.bytes(): List<Byte> = readBytes().toList()

    private fun String.utf8(): List<Byte> = toByteArray(Charsets.UTF_8).toList()

    // ---- append, exactly one newline --------------------------------------

    @Test
    fun appendsTheLineVerbatimWithExactlyOneNewline() {
        writer().append("Audit", "log", "2026-12-11T10:00:00.123|INFO|Net|GET /x|200")

        assertEquals(
            "2026-12-11T10:00:00.123|INFO|Net|GET /x|200\n".utf8(),
            fileOf("Audit").bytes()
        )
    }

    @Test
    fun addsNoTimestampWrapperOrLevel() {
        writer().append("Audit", "log", "{x} | y")

        assertEquals("{x} | y\n", fileOf("Audit").readText())
    }

    @Test
    fun keepsSpacesAndNewlinesInsideTheLine() {
        writer().append("Audit", "log", "  a | b  \nsecond part ")

        assertEquals("  a | b  \nsecond part \n", fileOf("Audit").readText())
    }

    @Test
    fun anEmptyLineIsAnEmptyLine() {
        writer().append("Audit", "log", "")

        assertEquals("\n", fileOf("Audit").readText())
    }

    @Test
    fun writesUtf8() {
        writer().append("Audit", "log", "ก|é|🙂")

        assertEquals("ก|é|🙂\n".utf8(), fileOf("Audit").bytes())
    }

    @Test
    fun linesKeepTheirOrder() {
        val w = writer()
        for (i in 0 until 100) w.append("Audit", "log", "line $i")

        assertEquals((0 until 100).joinToString("") { "line $it\n" }, fileOf("Audit").readText())
    }

    // ---- terminator stripping ---------------------------------------------

    @Test
    fun aTrailingNewlineIsStrippedSoThereIsStillExactlyOne() {
        writer().append("Audit", "log", "a\n")

        assertEquals("a\n", fileOf("Audit").readText())
    }

    @Test
    fun aTrailingCrLfIsStrippedSoThereIsStillExactlyOneNewline() {
        writer().append("Audit", "log", "a\r\n")

        assertEquals("a\n".utf8(), fileOf("Audit").bytes())
    }

    @Test
    fun severalTrailingTerminatorsStillGiveOneNewline() {
        writer().append("Audit", "log", "a\n\r\n\n")

        assertEquals("a\n", fileOf("Audit").readText())
    }

    @Test
    fun stripTrailingTerminatorsOnlyTouchesTheEnd() {
        assertEquals("a|b", DailyLineWriter.stripTrailingTerminators("a|b"))
        assertEquals("a|b", DailyLineWriter.stripTrailingTerminators("a|b\n"))
        assertEquals("a|b", DailyLineWriter.stripTrailingTerminators("a|b\r\n"))
        assertEquals("a|b", DailyLineWriter.stripTrailingTerminators("a|b\r"))
        assertEquals("", DailyLineWriter.stripTrailingTerminators("\r\n"))
        assertEquals("", DailyLineWriter.stripTrailingTerminators(""))
        assertEquals("a\nb", DailyLineWriter.stripTrailingTerminators("a\nb\n"))
        assertEquals("a ", DailyLineWriter.stripTrailingTerminators("a \n"))
        assertEquals("  a  ", DailyLineWriter.stripTrailingTerminators("  a  "))
    }

    // ---- streams do not interfere (the shared part-file globals bug) -------

    @Test
    fun twoStreamsInTheSameDayWriteToTwoFilesAndDoNotMix() {
        val w = writer()
        w.append("Audit", "log", "audit 1")
        w.append("Net", "log", "net 1")
        w.append("Audit", "log", "audit 2")
        w.append("Net", "log", "net 2")

        assertEquals("audit 1\naudit 2\n", fileOf("Audit").readText())
        assertEquals("net 1\nnet 2\n", fileOf("Net").readText())
        assertEquals(setOf("Audit.log", "Net.log"), File(root, day).list()!!.toSet())
    }

    @Test
    fun oneStreamPassingTheSizeCapDoesNotTouchTheOther() {
        // Tiny cap: 3 lines of 11 bytes fit under 40, the 4th does not.
        val w = writer(cap = 40)
        for (i in 0 until 6) w.append("Audit", "log", "0123456789")
        w.append("Net", "log", "net 1")
        w.append("Net", "log", "net 2")
        w.append("Audit", "log", "after")
        w.append("Net", "log", "net 3")

        assertEquals(
            "0123456789\n0123456789\n0123456789\n${DailyLineWriter.CAP_MARKER}\n",
            fileOf("Audit").readText()
        )
        assertEquals("net 1\nnet 2\nnet 3\n", fileOf("Net").readText())
    }

    @Test
    fun sameStreamWithTwoExtensionsAreTwoFiles() {
        val w = writer()
        w.append("Audit", "log", "in log")
        w.append("Audit", "txt", "in txt")

        assertEquals("in log\n", fileOf("Audit", "log").readText())
        assertEquals("in txt\n", fileOf("Audit", "txt").readText())
    }

    // ---- days --------------------------------------------------------------

    @Test
    fun aNewDayStartsANewFileAndLeavesTheOldOne() {
        val w = writer()
        w.append("Audit", "log", "late")
        day = "12122026"
        w.append("Audit", "log", "early")

        assertEquals("late\n", fileOf("Audit", forDay = "11122026").readText())
        assertEquals("early\n", fileOf("Audit", forDay = "12122026").readText())
    }

    @Test
    fun theSizeCapIsPerDay() {
        val w = writer(cap = 30)
        w.append("Audit", "log", "0123456789")
        w.append("Audit", "log", "0123456789")
        w.append("Audit", "log", "this one is over the cap")
        day = "12122026"
        w.append("Audit", "log", "fresh day")

        assertEquals("fresh day\n", fileOf("Audit", forDay = "12122026").readText())
    }

    // ---- the daily size cap ------------------------------------------------

    @Test
    fun aLineThatWouldPassTheCapIsDroppedAndOneMarkerLineIsWritten() {
        val w = writer(cap = 30)
        w.append("Audit", "log", "0123456789") // 11 bytes
        w.append("Audit", "log", "0123456789") // 22 bytes
        w.append("Audit", "log", "0123456789") // 33 > 30: dropped, marker written

        assertEquals(
            "0123456789\n0123456789\n${DailyLineWriter.CAP_MARKER}\n",
            fileOf("Audit").readText()
        )
    }

    @Test
    fun theMarkerTextIsExactlyAsSpecified() {
        assertEquals("# daily size cap reached, further lines dropped", DailyLineWriter.CAP_MARKER)
    }

    @Test
    fun theMarkerIsWrittenOnceNoMatterHowManyLinesFollow() {
        val w = writer(cap = 30)
        for (i in 0 until 50) w.append("Audit", "log", "0123456789")

        val text = fileOf("Audit").readText()
        assertEquals(1, text.split(DailyLineWriter.CAP_MARKER).size - 1)
        assertTrue(text.endsWith("${DailyLineWriter.CAP_MARKER}\n"))
    }

    @Test
    fun afterTheCapEvenALineThatWouldFitIsDroppedForTheRestOfTheDay() {
        val w = writer(cap = 200)
        w.append("Audit", "log", "x".repeat(149)) // 150 bytes
        w.append("Audit", "log", "Y".repeat(99)) // 250 > 200: dropped, marker (48 bytes) -> 198
        w.append("Audit", "log", "Z") // 200 would still fit, but the day is capped

        val text = fileOf("Audit").readText()
        assertFalse(text.contains("Y"))
        assertFalse(text.contains("Z"))
        assertEquals("${"x".repeat(149)}\n${DailyLineWriter.CAP_MARKER}\n", text)
    }

    @Test
    fun theCapCountsBytesNotCharacters() {
        val w = writer(cap = 20)
        w.append("Audit", "log", "ก".repeat(5)) // 15 + 1 bytes = 16
        w.append("Audit", "log", "ก".repeat(2)) // 16 + 7 = 23 > 20

        assertEquals("${"ก".repeat(5)}\n${DailyLineWriter.CAP_MARKER}\n", fileOf("Audit").readText())
    }

    @Test
    fun aSingleLineBiggerThanTheCapIsDropped() {
        val w = writer(cap = 20)
        w.append("Audit", "log", "x".repeat(100))

        assertEquals("${DailyLineWriter.CAP_MARKER}\n", fileOf("Audit").readText())
    }

    @Test
    fun aNewWriterOnACappedFileDoesNotWriteTheMarkerAgain() {
        // The app restarted the same day: the file already ends with the marker.
        val first = writer(cap = 30)
        for (i in 0 until 5) first.append("Audit", "log", "0123456789")
        val second = writer(cap = 30)
        for (i in 0 until 5) second.append("Audit", "log", "0123456789")

        val text = fileOf("Audit").readText()
        assertEquals(1, text.split(DailyLineWriter.CAP_MARKER).size - 1)
        assertEquals("0123456789\n0123456789\n${DailyLineWriter.CAP_MARKER}\n", text)
    }

    @Test
    fun aFileDeletedAfterTheCapStartsAgain() {
        // Retention or a manual clear removed the file: the stream is not stuck as capped.
        val w = writer(cap = 30)
        for (i in 0 until 5) w.append("Audit", "log", "0123456789")
        assertTrue(fileOf("Audit").delete())

        w.append("Audit", "log", "again")

        assertEquals("again\n", fileOf("Audit").readText())
    }

    @Test
    fun theDefaultCapIs20Megabytes() {
        assertEquals(20L * 1024 * 1024, DailyLineWriter.DEFAULT_DAILY_CAP_BYTES)
    }

    // ---- sanitising --------------------------------------------------------

    @Test
    fun aPathTraversalStreamStaysInsideTheDayFolder() {
        writer().append("../x", "log", "hi")

        val dayDir = File(root, day)
        assertEquals(listOf("___x.log"), dayDir.list()!!.toList())
        assertEquals("hi\n", File(dayDir, "___x.log").readText())
        assertFalse("nothing written next to the day folder", File(root, "x.log").exists())
        assertFalse(File(tmp.root, "x.log").exists())
        assertEquals(listOf(day), root.list()!!.toList())
    }

    @Test
    fun anAbsolutePathStreamStaysInsideTheDayFolder() {
        writer().append("/etc/passwd", "log", "hi")

        assertEquals(listOf("_etc_passwd.log"), File(root, day).list()!!.toList())
    }

    @Test
    fun aTraversalExtensionStaysInsideTheDayFolder() {
        writer().append("Audit", "../../evil", "hi")

        val files = File(root, day).list()!!.toList()
        assertEquals(1, files.size)
        assertTrue("got $files", files.single().startsWith("Audit."))
        assertFalse(files.single().contains('/'))
        assertEquals(listOf(day), root.list()!!.toList())
    }

    @Test
    fun streamKeepsOnlyLettersDigitsUnderscoreAndDash() {
        assertEquals("Audit_2-x", DailyLineWriter.sanitizeStream("Audit_2-x"))
        assertEquals("a_b", DailyLineWriter.sanitizeStream("a b"))
        assertEquals("a_b", DailyLineWriter.sanitizeStream("a/b"))
        assertEquals("a_b", DailyLineWriter.sanitizeStream("a.b"))
        assertEquals("___x", DailyLineWriter.sanitizeStream("../x"))
        assertEquals("___", DailyLineWriter.sanitizeStream("ก|é"))
        assertEquals("a_b", DailyLineWriter.sanitizeStream("a\u0000b"))
    }

    @Test
    fun aVeryLongStreamNameIsShortened() {
        assertEquals(DailyLineWriter.MAX_STREAM_LENGTH, DailyLineWriter.sanitizeStream("a".repeat(1000)).length)
    }

    @Test
    fun extensionRulesAreLeadingDotsRemovedBadCharsReplacedEmptyMeansLog() {
        assertEquals("log", DailyLineWriter.sanitizeExtension("log"))
        assertEquals("txt", DailyLineWriter.sanitizeExtension(".txt"))
        assertEquals("txt", DailyLineWriter.sanitizeExtension("..txt"))
        assertEquals("log", DailyLineWriter.sanitizeExtension(""))
        assertEquals("log", DailyLineWriter.sanitizeExtension("."))
        assertEquals("log", DailyLineWriter.sanitizeExtension("..."))
        assertEquals("tar_gz", DailyLineWriter.sanitizeExtension("tar.gz"))
        assertEquals("_x", DailyLineWriter.sanitizeExtension("../x"))
        assertEquals("CSV", DailyLineWriter.sanitizeExtension("CSV"))
        assertEquals(DailyLineWriter.MAX_EXTENSION_LENGTH, DailyLineWriter.sanitizeExtension("e".repeat(100)).length)
    }

    @Test
    fun anEmptyExtensionWritesALogFile() {
        writer().append("Audit", "", "hi")

        assertEquals("hi\n", fileOf("Audit", "log").readText())
    }

    @Test
    fun aLeadingDotExtensionWritesWithoutADoubleDot() {
        writer().append("Audit", ".txt", "hi")

        assertEquals(listOf("Audit.txt"), File(root, day).list()!!.toList())
    }

    @Test
    fun theDayIsSanitisedToo() {
        day = "../../up"
        writer().append("Audit", "log", "hi")

        assertEquals(listOf("______up"), root.list()!!.toList())
        assertFalse(File(tmp.root, "up").exists())
    }

    // ---- nothing throws ----------------------------------------------------

    @Test
    fun anEmptyStreamIsIgnoredAndCreatesNothing() {
        val wrote = writer().append("", "log", "hi")

        assertFalse(wrote)
        assertFalse("not even the folder", root.exists())
    }

    @Test
    fun noLogsFolderMeansTheLineIsDroppedWithoutThrowing() {
        val w = DailyLineWriter(logsRoot = { null }, today = { day })

        assertFalse(w.append("Audit", "log", "hi"))
    }

    @Test
    fun aFolderThatCannotBeCreatedDoesNotThrow() {
        // A regular file where the folder should be, so mkdirs() cannot succeed.
        val blocker = tmp.newFile("blocker")
        val w = DailyLineWriter(logsRoot = { File(blocker, "Logs") }, today = { day })

        assertFalse(w.append("Audit", "log", "hi"))
        assertFalse(w.append("Audit", "log", "hi again"))
    }

    @Test
    fun aDayFolderThatIsActuallyAFileDoesNotThrow() {
        root.mkdirs()
        File(root, day).writeText("not a folder")

        assertFalse(writer().append("Audit", "log", "hi"))
    }

    @Test
    fun aTargetThatIsAFolderDoesNotThrow() {
        File(File(root, day), "Audit.log").mkdirs()

        assertFalse(writer().append("Audit", "log", "hi"))
    }

    @Test
    fun aReadOnlyFolderDoesNotThrow() {
        val dayDir = File(root, day)
        assertTrue(dayDir.mkdirs())
        dayDir.setWritable(false)
        try {
            // Running as root ignores the permission bit; the check is only meaningful otherwise.
            assumeTrue(!runCatching { File(dayDir, "probe").createNewFile() }.getOrDefault(false))

            assertFalse(writer().append("Audit", "log", "hi"))
        } finally {
            dayDir.setWritable(true)
        }
    }

    @Test
    fun aFailingClockOrFolderProviderDoesNotThrow() {
        assertFalse(DailyLineWriter(logsRoot = { root }, today = { error("clock") }).append("Audit", "log", "hi"))
        assertFalse(DailyLineWriter(logsRoot = { error("config") }, today = { day }).append("Audit", "log", "hi"))
    }

    @Test
    fun aWriteThatWorksReturnsTrue() {
        assertTrue(writer().append("Audit", "log", "hi"))
    }

    // ---- threads -----------------------------------------------------------

    @Test
    fun linesFromManyThreadsAreNeitherLostNorSplit() {
        val w = writer()
        val pool = Executors.newFixedThreadPool(6)
        val start = CountDownLatch(1)
        for (t in 0 until 6) {
            pool.execute {
                start.await()
                for (i in 0 until 100) w.append("Audit", "log", "thread$t-line$i")
            }
        }
        start.countDown()
        pool.shutdown()
        assertTrue(pool.awaitTermination(30, TimeUnit.SECONDS))

        val lines = fileOf("Audit").readText().split("\n").filter { it.isNotEmpty() }
        assertEquals(600, lines.size)
        assertEquals(600, lines.toSet().size)
        assertTrue(lines.all { Regex("thread\\d-line\\d+").matches(it) })
    }
}
