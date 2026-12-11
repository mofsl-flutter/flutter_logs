package com.flutter.logs.plogs.flutter_logs

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.blackbox.plog.pLogs.config.LogsConfig
import com.blackbox.plog.pLogs.config.PLogPreferences
import com.blackbox.plog.pLogs.impl.PLogImpl
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.StandardMethodCodec
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.nio.ByteBuffer

/**
 * The `logLine` branch of the plugin's method-channel handler, called through a
 * fake BinaryMessenger with the real StandardMethodCodec, the way the engine does.
 *
 * What matters here: it writes through LogsHelper.writeLine, and it ALWAYS replies
 * (with null), because Dart awaits the call and a missing reply would hang it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class FlutterLogsPluginLogLineTest {

    @get:Rule
    val tmp = TemporaryFolder()

    private class FakeMessenger : BinaryMessenger {
        val handlers = HashMap<String, BinaryMessenger.BinaryMessageHandler?>()

        override fun send(channel: String, message: ByteBuffer?) {}
        override fun send(channel: String, message: ByteBuffer?, callback: BinaryMessenger.BinaryReply?) {}
        override fun setMessageHandler(channel: String, handler: BinaryMessenger.BinaryMessageHandler?) {
            handlers[channel] = handler
        }
    }

    private val codec = StandardMethodCodec.INSTANCE
    private lateinit var messenger: FakeMessenger

    @Before
    fun pluginAttachedWithNoConfigYet() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        PLogPreferences.init(context)
        PLogPreferences.getInstance().clear(context)
        setCachedConfig(null)

        messenger = FakeMessenger()
        val setUp = FlutterLogsPlugin::class.java.getDeclaredMethod(
            "setUpPluginMethods", Context::class.java, BinaryMessenger::class.java
        )
        setUp.isAccessible = true
        setUp.invoke(FlutterLogsPlugin(), context, messenger)
    }

    @After
    fun forgetTheConfig() {
        setCachedConfig(null)
    }

    private fun setCachedConfig(config: LogsConfig?) {
        val field = PLogImpl::class.java.getDeclaredField("logsConfig")
        field.isAccessible = true
        field.set(null, config)
    }

    /** Sends [method] to the plugin and returns the decoded success value; fails the test if there is no reply. */
    private fun invoke(method: String, arguments: Any?): Any? {
        val handler = messenger.handlers["flutter_logs"]
        assertNotNull("the plugin registered a handler on the flutter_logs channel", handler)

        var reply: ByteBuffer? = null
        var replied = false
        val encoded = codec.encodeMethodCall(MethodCall(method, arguments))
        encoded.rewind()
        handler!!.onMessage(encoded) { buffer ->
            replied = true
            reply = buffer
        }

        assertTrue("$method must reply, or the Dart await hangs", replied)
        reply!!.rewind()
        return codec.decodeEnvelope(reply!!) // throws on an error envelope
    }

    private fun logLine(stream: Any?, line: Any?, extension: Any?) = invoke(
        "logLine", mapOf("stream" to stream, "line" to line, "extension" to extension)
    )

    private fun applyConfig() {
        PLogImpl.saveConfig(LogsConfig(savePath = tmp.root.path))
    }

    private fun dayFolder(): File =
        File(tmp.root, "Logs").listFiles()!!.single { it.isDirectory }

    @Test
    fun logLineWritesTheLineAndRepliesNull() {
        applyConfig()

        val reply = logLine("Audit", "a|b|c\r\n", "log")
        assertNull(reply)
        assertTrue(LogsHelper.awaitPendingLines())

        assertEquals("a|b|c\n", File(dayFolder(), "Audit.log").readText())
    }

    @Test
    fun theExtensionArgumentIsUsed() {
        applyConfig()

        logLine("Audit", "x", "txt")
        assertTrue(LogsHelper.awaitPendingLines())

        assertTrue(File(dayFolder(), "Audit.txt").exists())
    }

    @Test
    fun aMissingExtensionMeansLog() {
        applyConfig()

        invoke("logLine", mapOf("stream" to "Audit", "line" to "x"))
        assertTrue(LogsHelper.awaitPendingLines())

        assertTrue(File(dayFolder(), "Audit.log").exists())
    }

    @Test
    fun withNoConfigItRepliesNullAndWritesNothing() {
        val reply = logLine("Audit", "x", "log")
        assertTrue(LogsHelper.awaitPendingLines())

        assertNull(reply)
        assertFalse(File(tmp.root, "Logs").exists())
    }

    @Test
    fun anEmptyStreamRepliesNullAndWritesNothing() {
        applyConfig()

        assertNull(logLine("", "x", "log"))
        assertTrue(LogsHelper.awaitPendingLines())

        assertFalse(File(tmp.root, "Logs").exists())
    }

    @Test
    fun missingArgumentsStillReplyNull() {
        applyConfig()

        assertNull(invoke("logLine", null))
        assertNull(invoke("logLine", emptyMap<String, Any>()))
        assertTrue(LogsHelper.awaitPendingLines())

        assertFalse(File(tmp.root, "Logs").exists())
    }

    @Test
    fun argumentsOfTheWrongTypeStillReplyNull() {
        applyConfig()

        assertNull(logLine(42, 43, 44))
        assertTrue(LogsHelper.awaitPendingLines())

        assertFalse(File(tmp.root, "Logs").exists())
    }

    @Test
    fun twoStreamsThroughTheChannelDoNotMix() {
        applyConfig()

        logLine("Audit", "a1", "log")
        logLine("Net", "n1", "log")
        logLine("Audit", "a2", "log")
        assertTrue(LogsHelper.awaitPendingLines())

        assertEquals("a1\na2\n", File(dayFolder(), "Audit.log").readText())
        assertEquals("n1\n", File(dayFolder(), "Net.log").readText())
    }
}
