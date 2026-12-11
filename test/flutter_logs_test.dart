import 'package:flutter/services.dart';
import 'package:flutter_logs/flutter_logs.dart';
import 'package:flutter_test/flutter_test.dart';

void main() {
  const MethodChannel channel = MethodChannel('flutter_logs');

  TestWidgetsFlutterBinding.ensureInitialized();

  final List<MethodCall> calls = <MethodCall>[];

  setUp(() {
    calls.clear();
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (MethodCall methodCall) async {
      calls.add(methodCall);
      return '42';
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  group('logLine', () {
    test('sends stream, line and extension, and nothing else', () async {
      await FlutterLogs.logLine(
          stream: 'Audit', line: 'a|b|c', extension: 'txt');

      expect(calls, hasLength(1));
      expect(calls.single.method, 'logLine');
      expect(calls.single.arguments, <String, dynamic>{
        'stream': 'Audit',
        'line': 'a|b|c',
        'extension': 'txt',
      });
    });

    test('extension defaults to log', () async {
      await FlutterLogs.logLine(stream: 'Audit', line: 'hello');

      expect(calls.single.arguments['extension'], 'log');
    });

    test('sends the line verbatim, without a timestamp or a terminator',
        () async {
      const line = '2026-12-11T10:00:00|INFO|Net|GET /x|200';
      await FlutterLogs.logLine(stream: 'Net', line: line);

      expect(calls.single.arguments['line'], line);
    });

    test('an empty stream sends nothing', () async {
      await FlutterLogs.logLine(stream: '', line: 'hello');

      expect(calls, isEmpty);
    });

    test('completes when the native side replies with null', () async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (MethodCall methodCall) async {
        calls.add(methodCall);
        return null;
      });

      await FlutterLogs.logLine(stream: 'Audit', line: 'hello');

      expect(calls, hasLength(1));
    });

    test('a native error is swallowed, a failed write is dropped', () async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, (MethodCall methodCall) async {
        throw PlatformException(code: 'boom');
      });

      await FlutterLogs.logLine(stream: 'Audit', line: 'hello');
    });

    test('a missing native handler is swallowed', () async {
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
          .setMockMethodCallHandler(channel, null);

      await FlutterLogs.logLine(stream: 'Audit', line: 'hello');
    });

    test('does not change what logToFile sends', () async {
      await FlutterLogs.logToFile(
          logFileName: 'Audit', logMessage: 'hello', appendTimeStamp: true);

      expect(calls.single.method, 'logToFile');
      expect(calls.single.arguments, <String, dynamic>{
        'logFileName': 'Audit',
        'overwrite': false,
        'logMessage': 'hello',
        'appendTimeStamp': true,
      });
    });
  });
}
