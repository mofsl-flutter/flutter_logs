## Rise fork (on top of 2.2.7)

* iOS: log files are now one per calendar day, `Log-yyyy-MM-dd.txt` and `LogFile-yyyy-MM-dd.txt`
  (they were one per month, and `LogFile` was never written: `Logger.addOutput` kept only the first
  file output, so every line went to whichever file was opened first in the session).
* iOS: the file is chosen from the date on every write, so a session that runs past midnight starts
  the next day's file. The day is read in the device time zone, with a fixed Gregorian calendar and
  POSIX locale, so it is not renamed under a Buddhist or Hijri calendar.
* Android: PLog (RxLogs v1.0.27) is now bundled as source instead of being fetched from JitPack, with
  null-config guards added to `FileUtils.kt` and `LogWriter.kt`. A log write that reaches PLog before its
  config is saved used to throw a `NullPointerException` on PLog's background thread and kill the process;
  it is now logged and dropped. The dependencies, manifest entries (permissions and `MqttService`) and
  the logs written are the same as with the RxLogs artifact. See `android/RXLOGS_VENDORED.md` and
  `THIRD_PARTY_NOTICES.md`.
* Added `FlutterLogs.logLine({required stream, required line, extension = 'log'})`: appends `line` to
  the current day's file of `stream` verbatim plus exactly one `\n` (trailing `\n` or `\r\n` on `line` are
  dropped first), with no timestamp, wrapper or level. An empty `stream` is ignored and a failed write is
  dropped without throwing. Android writes `<save path>/Logs/<ddMMyyyy>/<stream>.<extension>` on one
  background thread, one file per day and stream, with a 20 MB daily cap per file and none of the shared
  data-log part-file state. iOS writes `<stream>-yyyy-MM-dd.txt` through the daily file writer and ignores
  `extension`. `logToFile` is deliberately unchanged because older app builds depend on its output: on iOS
  it wraps the text and prefixes its own timestamp, and on Android it adds no newline when
  `appendTimeStamp` is false and shares one part-file state between all data-log streams.
* Apart from `logLine`, the Dart API is unchanged from 2.2.7.

## 2.2.7
* Refactored `FlutterLogsPlugin` to modern Flutter plugin standards — all state (`channel`, `eventChannel`, `applicationContext`) moved from static `companion object` fields to instance fields, eliminating potential memory leaks when the engine is detached and re-attached
* Removed `@JvmStatic` annotations; `setUpPluginMethods` and `invokeChannelMethod` are now private instance methods, consistent with the `FlutterPlugin` embedding API contract
* Channels are explicitly nulled out in `onDetachedFromEngine` to prevent stale reference retention
* Removed unused imports (`Activity`, `PluginRegistry`)
* Simplified example `MainActivity` — removed redundant `onCreate` override; `FlutterActivity` handles initialization automatically

## 2.2.6
* Wrapped all Native→Dart `invokeMethod` calls in `Handler(Looper.getMainLooper()).post { }` inside the shared `invokeChannelMethod` helper — guarantees main-thread dispatch regardless of the thread the RxJava subscription delivers on, preventing potential `IllegalStateException` crashes on devices where the observable completes off the main thread

## 2.2.5
* Added `MethodChannel.Result` callback to all Native→Dart `invokeMethod` calls (`logsExported`, `logsPrinted`) via a shared `invokeChannelMethod` helper — delivery outcome (success, Dart-side error, or missing handler) is now logged to Logcat under the `FlutterLogsPlugin` tag, making it straightforward to diagnose cases where `setMethodCallHandler` was not registered before export was triggered

## 2.2.4
* Fixed runtime type error (`type 'Null' is not a subtype of type 'String'`) in `exportLogs` — `invokeMethod` return type is now correctly declared as nullable (`String?`) with a safe fallback, preventing crashes when the native side returns null

## 2.2.3
* Fixed missing `result.success()` reply in `exportLogs`, `exportFileLogForName`, `exportAllFileLogs`, and `exportFilteredLogs` handlers — the omission caused the Dart-side channel call to hang indefinitely, which could silently suppress the `logsExported` callback from ever reaching the client app
* Added diagnostic logging when the method channel is unexpectedly null during a log export

## 2.2.2
* Added Backpressure support for high-volume logging scenarios
* Added Redaction & Masking support for sensitive data (Email, Phone, Credit Card, JWT, IP, custom patterns)
* Added Search & Filter functionality for logs (exportFilteredLogs, printFilteredLogs)
* Added multiple MaskTypes: FULL_MASK, PARTIAL, HASH
* Added custom RedactionRule support with regex patterns
* Updated example app with comprehensive demos for all new features

## 2.2.1
* Updated sourceCompatibility & targetCompatibility to JavaVersion.VERSION_1_8

## 2.2.0
* Updated RxLogs version
* Added support for 'isEnabled' flag to disable logs writing completely

## 2.1.10
* Set min sdkVersion to 16

## 2.1.9
* Added support for Android SDK 33

## 2.1.8
* Fixed build issues from [PR #47]

## 2.1.7
* Added Support for Android Embedding v2
* Updated dependencies
* Fixes PR #28,async functions should return Future + format

## 2.1.6
* Added support for flutter 3 build

## 2.1.5
* Removed double logs printing
* Updated RxLogs versions

## 2.1.4
* Null Safety Added

## 2.1.3
* Fixed file write issue on iOS Release Builds

## 2.1.2
* Added support for logging in iOS apps

## 2.1.1

* Improved logs export flow
* Added example for exporting logs in example app

## 2.1.0

* Updated Error messages Format in case of Errors & Exception logs

## 2.0.6

* Updated PLogs library version
* Removed Runtime permissions for storage

## 0.0.1

* TODO: Describe initial release.
