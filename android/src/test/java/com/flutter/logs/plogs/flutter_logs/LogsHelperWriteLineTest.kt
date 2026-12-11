package com.flutter.logs.plogs.flutter_logs

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.blackbox.plog.pLogs.config.LogsConfig
import com.blackbox.plog.pLogs.config.PLogPreferences
import com.blackbox.plog.pLogs.impl.PLogImpl
import com.blackbox.plog.pLogs.utils.CURRENT_PART_FILE_PATH_DATALOG
import com.blackbox.plog.pLogs.utils.PART_FILE_CREATED_DATALOG
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * LogsHelper.writeLine, the Android end of FlutterLogs.logLine: the config guard,
 * the folder it writes to, the background thread, and that it stays clear of the
 * shared data-log part-file globals.
 *
 * Robolectric, because PLog.logPath parses the save path with android.net.Uri.
 * The writing rules themselves (newline, cap, sanitising) are in DailyLineWriterTest.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LogsHelperWriteLineTest {

    @get:Rule
    val tmp = TemporaryFolder()

    @Before
    fun noConfigYet() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PLogPreferences.init(context)
        PLogPreferences.getInstance().clear(context)
        setCachedConfig(null)
    }

    @After
    fun forgetTheConfig() {
        // PLogImpl caches the config in a static that outlives the test: put it back, or
        // NullConfigGuardTest (which needs "no config yet") fails depending on the order.
        setCachedConfig(null)
    }

    private fun setCachedConfig(config: LogsConfig?) {
        val field = PLogImpl::class.java.getDeclaredField("logsConfig")
        field.isAccessible = true
        field.set(null, config)
    }

    private fun applyConfig(savePath: String) {
        PLogImpl.saveConfig(LogsConfig(savePath = savePath))
    }

    private fun logsFolder() = File(tmp.root, "Logs")

    /** The one day folder under Logs/ (the day itself is the clock's business). */
    private fun dayFolder(): File {
        val days = logsFolder().listFiles()!!.filter { it.isDirectory }
        assertEquals("one day folder, got $days", 1, days.size)
        return days.single()
    }

    @Test
    fun withNoConfigNothingIsWrittenAndNothingThrows() {
        assertEquals(null, PLogImpl.getConfig())

        LogsHelper.writeLine("Audit", "log", "hi")
        assertTrue(LogsHelper.awaitPendingLines())

        assertFalse(logsFolder().exists())
        assertFalse("no relative PLogs folder either", File("PLogs").exists())
    }

    @Test
    fun withADefaultRelativeSavePathNothingIsWrittenAnywhere() {
        // A config that was never applied has the relative default save path "PLogs":
        // that would resolve against the process working directory.
        PLogImpl.saveConfig(LogsConfig())

        LogsHelper.writeLine("Audit", "log", "hi")
        assertTrue(LogsHelper.awaitPendingLines())

        assertFalse(File("PLogs").exists())
        assertFalse(File("PLogs/Logs").exists())
    }

    @Test
    fun withAConfigTheLineGoesToTheDayFolderOfTheSavePath() {
        applyConfig(tmp.root.path)

        LogsHelper.writeLine("Audit", "log", "2026-12-11T10:00:00|INFO|Net|GET /x|200")
        assertTrue(LogsHelper.awaitPendingLines())

        assertEquals(
            "2026-12-11T10:00:00|INFO|Net|GET /x|200\n",
            File(dayFolder(), "Audit.log").readText()
        )
        // ddMMyyyy, like the other PLog day folders.
        assertTrue(dayFolder().name, Regex("\\d{8}").matches(dayFolder().name))
    }

    @Test
    fun theDayFolderIsTodaysDateControlDay() {
        applyConfig(tmp.root.path)

        LogsHelper.writeLine("Audit", "txt", "x")
        assertTrue(LogsHelper.awaitPendingLines())

        assertEquals(com.blackbox.plog.utils.DateControl.instance.today, dayFolder().name)
        assertTrue(File(dayFolder(), "Audit.txt").exists())
    }

    @Test
    fun anEmptyStreamWritesNothing() {
        applyConfig(tmp.root.path)

        LogsHelper.writeLine("", "log", "hi")
        assertTrue(LogsHelper.awaitPendingLines())

        assertFalse(logsFolder().exists())
    }

    @Test
    fun twoStreamsGoToTwoFiles() {
        applyConfig(tmp.root.path)

        LogsHelper.writeLine("Audit", "log", "a1")
        LogsHelper.writeLine("Net", "log", "n1")
        LogsHelper.writeLine("Audit", "log", "a2")
        assertTrue(LogsHelper.awaitPendingLines())

        assertEquals("a1\na2\n", File(dayFolder(), "Audit.log").readText())
        assertEquals("n1\n", File(dayFolder(), "Net.log").readText())
    }

    @Test
    fun linesKeepTheirOrderThroughTheBackgroundThread() {
        applyConfig(tmp.root.path)

        for (i in 0 until 300) LogsHelper.writeLine("Audit", "log", "line $i")
        assertTrue(LogsHelper.awaitPendingLines())

        assertEquals(
            (0 until 300).joinToString("") { "line $it\n" },
            File(dayFolder(), "Audit.log").readText()
        )
    }

    @Test
    fun theWriteIsNotDoneOnTheCallingThread() {
        applyConfig(tmp.root.path)
        // Hold the one writer thread: if writeLine wrote on this thread the file would exist already.
        val release = CountDownLatch(1)
        val started = CountDownLatch(1)
        LogsHelper.lineExecutor.execute {
            started.countDown()
            release.await(10, TimeUnit.SECONDS)
        }
        assertTrue(started.await(10, TimeUnit.SECONDS))

        LogsHelper.writeLine("Audit", "log", "queued")

        assertFalse("not written while the writer thread is busy", logsFolder().exists())
        release.countDown()
        assertTrue(LogsHelper.awaitPendingLines())
        assertEquals("queued\n", File(dayFolder(), "Audit.log").readText())
    }

    @Test
    fun itDoesNotTouchTheSharedDataLogPartFileGlobals() {
        applyConfig(tmp.root.path)
        PART_FILE_CREATED_DATALOG = true
        CURRENT_PART_FILE_PATH_DATALOG = "sentinel/path_part1.log"

        LogsHelper.writeLine("Audit", "log", "x".repeat(2000))
        LogsHelper.writeLine("Net", "log", "y")
        assertTrue(LogsHelper.awaitPendingLines())

        assertTrue(PART_FILE_CREATED_DATALOG)
        assertEquals("sentinel/path_part1.log", CURRENT_PART_FILE_PATH_DATALOG)
        PART_FILE_CREATED_DATALOG = false
        CURRENT_PART_FILE_PATH_DATALOG = ""
    }

    @Test
    fun aPathTraversalStreamStaysInTheDayFolder() {
        applyConfig(tmp.root.path)

        LogsHelper.writeLine("../../escape", "../x", "hi")
        assertTrue(LogsHelper.awaitPendingLines())

        assertEquals(1, dayFolder().listFiles()!!.size)
        assertFalse(File(tmp.root, "escape.log").exists())
        assertNotEquals("Logs", dayFolder().listFiles()!!.single().name)
        assertEquals(setOf("Logs"), tmp.root.list()!!.toSet())
    }

    @Test
    fun aFailedWriteIsDroppedAndTheNextLineStillWorks() {
        // The save path points below a regular file, so no folder can be made.
        val blocker = tmp.newFile("blocker")
        applyConfig(File(blocker, "nested").path)
        LogsHelper.writeLine("Audit", "log", "lost")
        assertTrue(LogsHelper.awaitPendingLines())

        applyConfig(tmp.root.path)
        LogsHelper.writeLine("Audit", "log", "kept")
        assertTrue(LogsHelper.awaitPendingLines())

        assertEquals("kept\n", File(dayFolder(), "Audit.log").readText())
    }
}
