package com.flutter.logs.plogs.flutter_logs

import android.content.Context
import com.blackbox.plog.elk.PLogMetaInfoProvider
import com.blackbox.plog.elk.models.fields.MetaInfo
import com.blackbox.plog.mqtt.PLogMQTTProvider
import com.blackbox.plog.pLogs.PLog
import com.blackbox.plog.pLogs.backpressure.BackpressureConfig
import com.blackbox.plog.pLogs.config.LogsConfig
import com.blackbox.plog.pLogs.impl.PLogImpl
import com.blackbox.plog.pLogs.models.LogLevel
import com.blackbox.plog.pLogs.redaction.RedactionConfig
import com.blackbox.plog.pLogs.redaction.RedactionRule
import com.blackbox.plog.pLogs.utils.LOG_FOLDER
import com.blackbox.plog.pLogs.utils.getLogPath
import com.blackbox.plog.utils.DateControl
import com.blackbox.plog.utils.DateTimeUtils
import java.io.File
import java.io.InputStream
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit


object LogsHelper {

    private val TAG = "LogsHelper"
    var savePathProvided = ""
    var exportPathProvided = ""

    fun setUpLogger(context: Context, logLevelsEnabled: ArrayList<LogLevel>,
                    logTypesEnabled: ArrayList<String>,
                    logsRetentionPeriodInDays: Int?,
                    zipsRetentionPeriodInDays: Int?,
                    autoDeleteZipOnExport: Boolean?,
                    autoClearLogs: Boolean?,
                    autoExportErrors: Boolean?,
                    encryptionEnabled: Boolean?,
                    encryptionKey: String?,
                    directoryStructure: String?,
                    logSystemCrashes: Boolean?,
                    isDebuggable: Boolean?,
                    debugFileOperations: Boolean?,
                    attachTimeStamp: Boolean?,
                    attachNoOfFiles: Boolean?,
                    timeStampFormat: String?,
                    logFileExtension: String?,
                    zipFilesOnly: Boolean?,
                    savePath: String?,
                    zipFileName: String?,
                    exportPath: String?,
                    singleLogFileSize: Int?,
                    enabled: Boolean?,
                    forceWriteLogs: Boolean?,
                    enableLogsWriteToFile: Boolean?,
                    formatType: String?,
                    customFormatOpen: String?,
                    customFormatClose: String?,
                    logFilesLimit: Int?,
                    nameForEventDirectory: String?,
                    autoExportLogTypes: ArrayList<String>,
                    autoExportLogTypesPeriod: Int?,
                    csvDelimiter: String?,
                    exportFormatted: Boolean?,
                    exportFileNamePostFix: String?,
                    exportFileNamePreFix: String?,
                    backpressureConfigMap: Map<String, Any>?,
                    redactionConfigMap: Map<String, Any>?) {

        val backpressure = backpressureConfigMap?.let { map ->
            BackpressureConfig(
                queueCapacity = (map["queueCapacity"] as? Int) ?: 500,
                warnQueueCapacity = (map["warnQueueCapacity"] as? Int) ?: 750,
                perLevelQuotas = ((map["perLevelQuotas"] as? Map<*, *>)?.entries?.associate { (k, v) ->
                    getLogLevel(k as? String) to ((v as? Int) ?: 0)
                }) ?: emptyMap(),
                quotaWindowMillis = ((map["quotaWindowMillis"] as? Int)?.toLong()) ?: 60_000L
            )
        }

        val redaction = redactionConfigMap?.let { map ->
            RedactionConfig(
                enableBuiltInPatterns = ((map["enableBuiltInPatterns"] as? List<*>)?.mapNotNull { p ->
                    getBuiltInPattern(p as? String)
                }?.toSet()) ?: emptySet(),
                customRules = ((map["customRules"] as? List<*>)?.mapNotNull { r ->
                    (r as? Map<*, *>)?.let { ruleMap ->
                        RedactionRule(
                            name = ruleMap["name"] as? String ?: "",
                            patternString = ruleMap["patternString"] as? String ?: "",
                            maskType = getMaskType(ruleMap["maskType"] as? String),
                            replacement = ruleMap["replacement"] as? String
                        )
                    }
                }) ?: emptyList(),
                defaultMaskType = getMaskType(map["defaultMaskType"] as? String)
            )
        }

        val config = LogsConfig(
                logLevelsEnabled = logLevelsEnabled,
                logTypesEnabled = logTypesEnabled,
                logsRetentionPeriodInDays = logsRetentionPeriodInDays ?: 7,
                zipsRetentionPeriodInDays = zipsRetentionPeriodInDays ?: 7,
                autoDeleteZipOnExport = autoDeleteZipOnExport ?: false,
                autoClearLogs = autoClearLogs ?: false,
                autoExportErrors = autoExportErrors ?: false,
                encryptionEnabled = encryptionEnabled ?: false,
                encryptionKey = encryptionKey ?: "",
                directoryStructure = getDirectoryStructure(directoryStructure),
                logSystemCrashes = logSystemCrashes ?: false,
                isDebuggable = isDebuggable ?: false,
                debugFileOperations = debugFileOperations ?: false,
                attachTimeStamp = attachTimeStamp ?: false,
                attachNoOfFiles = attachNoOfFiles ?: false,
                timeStampFormat = getTimeStampFormat(timeStampFormat),
                logFileExtension = getLogFileExtension(logFileExtension),
                zipFilesOnly = zipFilesOnly ?: false,
                savePath = File(context.getExternalFilesDir(null), savePath).path,
                zipFileName = zipFileName ?: "",
                exportPath = File(context.getExternalFilesDir(null), savePath + File.separator + exportPath).path,
                singleLogFileSize = singleLogFileSize ?: 1,
                isEnabled = enabled ?: true,
                forceWriteLogs = forceWriteLogs ?: true,
                enableLogsWriteToFile = enableLogsWriteToFile ?: true,
                formatType = getFormatType(formatType),
                customFormatOpen = customFormatOpen ?: " ",
                customFormatClose = customFormatClose ?: " ",
                logFilesLimit = logFilesLimit ?: 100,
                nameForEventDirectory = nameForEventDirectory ?: "",
                autoExportLogTypes = autoExportLogTypes,
                autoExportLogTypesPeriod = autoExportLogTypesPeriod ?: 0,
                csvDelimiter = csvDelimiter ?: "",
                exportFormatted = exportFormatted ?: true,
                exportFileNamePostFix = exportFileNamePostFix ?: "",
                exportFileNamePreFix = exportFileNamePreFix ?: "",
                backpressureConfig = backpressure,
                redactionConfig = redaction
        )

        savePath?.let {
            this.savePathProvided = it
        }

        exportPath?.let {
            this.exportPathProvided = it
        }

        PLog.applyConfigurations(config, context = context)
    }

    fun writeLogToFile(type: String, data: String?, appendTimeStamp: Boolean) {

        try {
            if (appendTimeStamp) {
                PLog.getLoggerFor(type)
                        ?.appendToFile("$data [${DateTimeUtils.getTimeFormatted()}]\n")
            } else {
                PLog.getLoggerFor(type)
                        ?.appendToFile("$data")
            }
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    /**
     * One serial background thread for `logLine`: method-channel calls arrive on the
     * main thread, which must never wait on the disk, and a single thread keeps the
     * lines in the order they were sent. Daemon, so it never keeps the process alive.
     */
    internal val lineExecutor: ExecutorService = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "flutter_logs-logLine").apply { isDaemon = true }
    }

    private val lineWriter = DailyLineWriter(
            logsRoot = { linesRootFolder() },
            today = { DateControl.instance.today }
    )

    /**
     * `<PLog.logPath>Logs`, the folder that holds PLog's day folders, or null when
     * the config has not been applied yet. Null config is the launch-time state that
     * used to crash PLog (see NullConfigGuardTest). A save path that is not absolute is
     * the default of a config that was never applied ("PLogs"): it would resolve against
     * the process working directory, so it counts as "not ready" too.
     *
     * Runs on [lineExecutor], so it must not touch the `PLog` object: its initialiser
     * does `Handler()`, which throws on a thread without a Looper, and a class whose
     * initialiser failed stays unusable for the whole process, main thread included.
     * `PLog.logPath` is only `getLogPath(getConfig())`, so this calls that instead.
     */
    internal fun linesRootFolder(): File? {
        val config = PLogImpl.getConfig() ?: return null
        val base = File(getLogPath(config))
        if (!base.isAbsolute) return null
        return File(base, LOG_FOLDER)
    }

    /**
     * Android end of `FlutterLogs.logLine`: appends [line] verbatim plus one newline to
     * `<PLog.logPath>Logs/<ddMMyyyy>/<stream>.<extension>`. See [DailyLineWriter] for the
     * rules (one file per day and stream, 20 MB daily cap, sanitised names).
     *
     * Returns at once; the write happens on [lineExecutor]. Does nothing while the
     * config is null. Never throws: a failed write is dropped.
     */
    fun writeLine(stream: String, extension: String, line: String) {
        try {
            if (stream.isEmpty()) return
            if (PLogImpl.getConfig() == null) return

            lineExecutor.execute {
                try {
                    lineWriter.append(stream, extension, line)
                } catch (t: Throwable) {
                    // DailyLineWriter does not throw; this is the last line of defence for the thread.
                }
            }
        } catch (t: Throwable) {
            // A logging call must not take the app down.
        }
    }

    /**
     * Waits until every line given to [writeLine] so far has been written or dropped.
     * For tests: the executor is serial, so a task queued behind them ends after them.
     */
    internal fun awaitPendingLines(timeoutMillis: Long = 10_000): Boolean {
        return try {
            lineExecutor.submit { }.get(timeoutMillis, TimeUnit.MILLISECONDS)
            true
        } catch (t: Throwable) {
            false
        }
    }

    fun overWriteLogToFile(type: String, data: String?, appendTimeStamp: Boolean) {

        try {
            if (appendTimeStamp) {
                PLog.getLoggerFor(type)?.overwriteToFile("$data [${DateTimeUtils.getTimeFormatted()}]")
            } else {
                PLog.getLoggerFor(type)?.overwriteToFile(data!!)
            }
        } catch (e: java.lang.Exception) {
            e.printStackTrace()
        }
    }

    fun setupForELKStack(appId: String?,
                         appName: String?,
                         appVersion: String?,
                         deviceId: String?,
                         environmentId: String?,
                         environmentName: String?,
                         organizationId: String?,
                         organizationName: String?,
                         organizationUnitId: String?,
                         language: String?,
                         userId: String?,
                         userName: String?,
                         userEmail: String?,
                         deviceSerial: String?,
                         deviceBrand: String?,
                         deviceName: String?,
                         deviceManufacturer: String?,
                         deviceModel: String?,
                         deviceSdkInt: String?,
                         deviceBatteryPercent: String?,
                         latitude: String?,
                         longitude: String?,
                         labels: Map<String, String>?
    ) {

        PLogMetaInfoProvider.elkStackSupported = true

        PLogMetaInfoProvider.setMetaInfo(
                MetaInfo(
                        appId = appId ?: "",
                        appName = appName ?: "",
                        appVersion = appVersion ?: "",
                        deviceId = deviceId ?: "",
                        environmentId = environmentId ?: "",
                        environmentName = environmentName ?: "",
                        organizationId = organizationId ?: "",
                        organizationName = organizationName ?: "",
                        organizationUnitId = organizationUnitId ?: "",
                        language = language ?: "",
                        userId = userId ?: "",
                        userName = userName ?: "",
                        userEmail = userEmail ?: "",
                        deviceSerial = deviceSerial ?: "",
                        deviceBrand = deviceBrand ?: "",
                        deviceName = deviceName ?: "",
                        deviceManufacturer = deviceManufacturer ?: "",
                        deviceModel = deviceModel ?: "",
                        deviceSdkInt = deviceSdkInt ?: "",
                        batteryPercent = deviceBatteryPercent ?: "",
                        latitude = latitude?.toDouble() ?: 0.0,
                        longitude = longitude?.toDouble() ?: 0.0,
                        labels = HashMap(labels ?: emptyMap())
                )
        )
    }

    fun setMQTT(
            context: Context,
            writeLogsToLocalStorage: Boolean?,
            topic: String?,
            brokerUrl: String,
            certificateInputStream: InputStream?,
            clientId: String?,
            port: String?,
            qos: Int?,
            retained: Boolean?,
            debug: Boolean?,
            initialDelaySecondsForPublishing: Int?

    ) {

        if (brokerUrl.isNotEmpty()) {
            PLogMQTTProvider.initMQTTClient(context,
                    writeLogsToLocalStorage = writeLogsToLocalStorage ?: true,
                    topic = topic ?: "",
                    brokerUrl = brokerUrl,
                    certificateStream = certificateInputStream,
                    clientId = clientId ?: "",
                    port = port ?: "",
                    qos = qos ?: 0,
                    retained = retained ?: false,
                    debug = debug ?: true,
                    initialDelaySecondsForPublishing = initialDelaySecondsForPublishing?.toLong()
                            ?: 30L
            )
        }
    }
}
