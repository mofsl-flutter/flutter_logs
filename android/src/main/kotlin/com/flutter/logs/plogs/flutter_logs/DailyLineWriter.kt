package com.flutter.logs.plogs.flutter_logs

import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile

/**
 * Appends one line at a time to the file of the current day for a named stream:
 * `<logsRoot>/<day>/<stream>.<extension>`. It is the writer behind
 * `FlutterLogs.logLine`.
 *
 * What it does:
 *  - writes the line verbatim plus exactly one "\n" (trailing "\n" / "\r\n" on the
 *    line are dropped first), with no timestamp, wrapper or level;
 *  - keeps one file per (day, stream, extension) and never rolls into part files;
 *  - caps each file per day: when a line would take it past [dailyCapBytes], that
 *    line and every later line of the day for that file are dropped, and one last
 *    line, [CAP_MARKER], is written the first time;
 *  - never throws: any failure drops the line.
 *
 * It deliberately uses none of the data-log globals in `pLogs/utils/Constants.kt`
 * (`PART_FILE_CREATED_DATALOG`, `CURRENT_PART_FILE_PATH_DATALOG`): those are one
 * shared state for every data-log stream, so a second stream was written into the
 * first one's part file once any file passed the size limit. All state here is per
 * file path.
 *
 * Pure JVM on purpose (no Android types): the folder, the clock and the cap are
 * constructor arguments, so it is unit-tested without a device. Callers keep it off
 * the main thread (see LogsHelper.writeLine); it is also safe to call from several
 * threads.
 *
 * @param logsRoot the folder that holds the day folders (`<PLog.logPath>Logs`), or
 *   null when it is not known yet; read on every call.
 * @param today the day folder name, `ddMMyyyy` like the rest of PLog
 *   (`DateControl.instance.today`); read on every call, so a process that runs past
 *   midnight moves to the next day's file by itself.
 * @param dailyCapBytes the most a (day, stream) file may grow to, in bytes.
 */
class DailyLineWriter(
    private val logsRoot: () -> File?,
    private val today: () -> String,
    private val dailyCapBytes: Long = DEFAULT_DAILY_CAP_BYTES
) {

    /** path -> true when that file is known to have reached the cap. Only touched under the lock. */
    private val capState = HashMap<String, Boolean>()
    private var capStateDay: String? = null

    /**
     * Appends [line] to today's file of [stream].
     *
     * @return true when the line was written, false when it was dropped (empty
     *   stream, no folder, cap reached, or any failure). Never throws.
     */
    @Synchronized
    fun append(stream: String, extension: String, line: String): Boolean {
        return try {
            if (stream.isEmpty()) return false
            val root = logsRoot() ?: return false

            val day = sanitize(today())
            if (day.isEmpty()) return false // File(root, "") would be the root itself
            if (day != capStateDay) {
                // A new day: files of the old day are never written again, forget them.
                capState.clear()
                capStateDay = day
            }

            val dayDir = File(root, day)
            if (!dayDir.isDirectory && !dayDir.mkdirs() && !dayDir.isDirectory) return false

            val file = File(dayDir, "${sanitizeStream(stream)}.${sanitizeExtension(extension)}")
            val key = file.path

            var capped = capState[key]
            if (capped == null || (capped && !file.exists())) {
                // First time this process sees the file (it may have been capped before
                // a restart), or it was capped and has since been deleted.
                capped = file.exists() && endsWithCapMarker(file)
                capState[key] = capped
            }
            if (capped) return false

            val payload = (stripTrailingTerminators(line) + "\n").toByteArray(Charsets.UTF_8)
            val size = if (file.exists()) file.length() else 0L
            if (size + payload.size > dailyCapBytes) {
                capState[key] = true
                appendBytes(file, (CAP_MARKER + "\n").toByteArray(Charsets.UTF_8))
                return false
            }

            appendBytes(file, payload)
            true
        } catch (t: Throwable) {
            false
        }
    }

    private fun appendBytes(file: File, bytes: ByteArray) {
        FileOutputStream(file, true).use { it.write(bytes) }
    }

    /** True when the last line of [file] is [CAP_MARKER]. Reads only the tail. */
    private fun endsWithCapMarker(file: File): Boolean {
        return try {
            RandomAccessFile(file, "r").use { raf ->
                val wanted = CAP_MARKER.toByteArray(Charsets.UTF_8).size + 3
                val length = raf.length()
                val count = if (length < wanted) length.toInt() else wanted
                val tail = ByteArray(count)
                raf.seek(length - count)
                raf.readFully(tail)
                // The leading "\n" makes a file that holds only the marker match too.
                ("\n" + String(tail, Charsets.UTF_8)).trimEnd('\n', '\r').endsWith("\n" + CAP_MARKER)
            }
        } catch (t: Throwable) {
            false
        }
    }

    companion object {
        /** 20 MB per (day, stream) file. */
        const val DEFAULT_DAILY_CAP_BYTES: Long = 20L * 1024 * 1024

        /** The last line written to a file once it reaches the daily cap. */
        const val CAP_MARKER = "# daily size cap reached, further lines dropped"

        const val DEFAULT_EXTENSION = "log"
        const val MAX_STREAM_LENGTH = 100
        const val MAX_EXTENSION_LENGTH = 16

        /** [line] without the "\n" / "\r\n" (or lone "\r") terminators at its end; the rest is untouched. */
        fun stripTrailingTerminators(line: String): String = line.trimEnd('\n', '\r')

        /**
         * [stream] cut down to `A-Z a-z 0-9 _ -` (anything else becomes `_`) and to
         * [MAX_STREAM_LENGTH] characters, so it can never name a path outside the day folder.
         */
        fun sanitizeStream(stream: String): String = sanitize(stream).take(MAX_STREAM_LENGTH)

        /**
         * [extension] with leading dots removed, then cut down like a stream name and to
         * [MAX_EXTENSION_LENGTH] characters. Empty (or only dots) means [DEFAULT_EXTENSION].
         */
        fun sanitizeExtension(extension: String): String {
            val cleaned = sanitize(extension.trimStart('.')).take(MAX_EXTENSION_LENGTH)
            return if (cleaned.isEmpty()) DEFAULT_EXTENSION else cleaned
        }

        private fun sanitize(text: String): String {
            val out = StringBuilder(text.length)
            for (c in text) {
                val ok = (c in 'a'..'z') || (c in 'A'..'Z') || (c in '0'..'9') || c == '_' || c == '-'
                out.append(if (ok) c else '_')
            }
            return out.toString()
        }
    }
}
