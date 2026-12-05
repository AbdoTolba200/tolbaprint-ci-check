import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/queue_rows.dart';

/// Row 33.3, bridge half: the refusal list the host sends beside the rows reaches the app. getQueueRows used to read
/// only raw['rows'], so the list was dropped on the way in.
///
/// Written, not run: there is no Dart toolchain where this was written, so the first execution is CI's.
/// No screen reads this yet and no Dart queue action exists to trigger a refusal: that is a product decision.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  Object? payload;

  setUp(() {
    payload = null;
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getQueueRows') return payload;
      return null;
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(channel, null);
  });

  Map<String, Object?> row(String id) => {'jobId': id, 'printerId': 'p1', 'printerName': 'P', 'state': 'QUEUED', 'priority': 'NORMAL'};

  test('the top-level refusal list arrives beside the rows, with code and reason', () async {
    payload = {
      'rows': [row('j1'), row('j2')],
      'unsupportedOperations': [
        {'operation': 'PAUSE', 'code': 'PAUSE_NOT_SUPPORTED', 'reason': 'هذه الطابعة لا تدعم الإيقاف المؤقت.'},
        {'operation': 'CANCEL', 'code': 'CANCEL_NOT_SUPPORTED', 'reason': 'لا يمكن الإلغاء بعد الإرسال.'},
      ],
    };
    final snap = await TolbaBridge().getQueueSnapshot();
    expect(snap, isNotNull);
    expect(snap!.rows.map((r) => r.jobId), ['j1', 'j2']);
    expect(snap.refusals.length, 2);
    expect(snap.refusalFor('PAUSE')!.code, 'PAUSE_NOT_SUPPORTED');
    expect(snap.refusalFor('PAUSE')!.reason, 'هذه الطابعة لا تدعم الإيقاف المؤقت.');
    expect(queueRefusalText(snap.refusalFor('CANCEL')!, 'en'), 'Cancel: لا يمكن الإلغاء بعد الإرسال.');
    expect(snap.refusalFor('SCHEDULE'), isNull);
  });

  test('getQueueRows still returns just the rows, so existing callers are unchanged', () async {
    payload = {
      'rows': [row('j1')],
      'unsupportedOperations': [
        {'operation': 'PAUSE', 'code': 'C', 'reason': 'r'},
      ],
    };
    final rows = await TolbaBridge().getQueueRows();
    expect(rows!.map((r) => r.jobId), ['j1']);
  });

  test('a payload with no refusal list has none, and a bare list of rows still reads', () async {
    payload = {'rows': [row('j1')]};
    expect((await TolbaBridge().getQueueSnapshot())!.refusals, isEmpty);
    payload = [row('j9')];
    final snap = await TolbaBridge().getQueueSnapshot();
    expect(snap!.rows.single.jobId, 'j9');
    expect(snap.refusals, isEmpty);
  });

  test('no rows list is null, not an empty queue', () async {
    payload = {'unsupportedOperations': <Object?>[]};
    expect(await TolbaBridge().getQueueSnapshot(), isNull);
    payload = null;
    expect(await TolbaBridge().getQueueRows(), isNull);
  });

  test('a refusal with a blank reason still says only not supported, not a generic failure', () async {
    payload = {
      'rows': <Object?>[],
      'unsupportedOperations': [
        {'operation': 'PRIORITY', 'code': 'PRIORITY_NOT_SUPPORTED', 'reason': ''},
      ],
    };
    final snap = await TolbaBridge().getQueueSnapshot();
    expect(snap!.rows, isEmpty);
    expect(queueRefusalText(snap.refusalFor('PRIORITY')!, 'en'), 'Priority: not supported (PRIORITY_NOT_SUPPORTED)');
  });
}
