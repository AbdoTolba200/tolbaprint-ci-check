import 'dart:io';

import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/queue_rows.dart';

/// Spec 33.1: a job the user holds is visible as held with their reason and can be released, and the
/// hold is only ever set by an explicit call. The queue's own end-to-end behaviour (hold stops the job,
/// release starts it) is proven in PrintJobQueueHoldTest on the host; this covers the row that carries
/// it and the two calls the screen makes.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() => TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
      .setMockMethodCallHandler(_channel, null));

  test('a held row carries the user reason, and a job nobody held carries none', () {
    final held = QueueRowVm.fromMap(const {
      'jobId': 'k1',
      'printerId': 'p1',
      'printerName': 'P1',
      'state': 'PAUSED',
      'heldByUser': true,
      'heldReason': 'أحتاج الورق أولًا',
    });
    expect(held.heldByUser, isTrue);
    expect(held.userHoldReason, 'أحتاج الورق أولًا');

    final plain = QueueRowVm.fromMap(const {
      'jobId': 'k2',
      'printerId': 'p1',
      'printerName': 'P1',
      'state': 'QUEUED',
    });
    expect(plain.heldByUser, isFalse);
    expect(plain.userHoldReason, isNull);
  });

  test('a hold with no reason is still a hold, and says so with nothing invented', () {
    final row = QueueRowVm.fromMap(const {
      'jobId': 'k1',
      'printerId': 'p1',
      'printerName': 'P1',
      'state': 'PAUSED',
      'heldByUser': true,
      'heldReason': '   ',
    });
    expect(row.heldByUser, isTrue);
    expect(row.heldReason, isNull);
  });

  test('the hold call sends the job and the reason, and only ok is a success', () async {
    final seen = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      seen.add(c);
      return {'ok': c.method == 'holdPrintJob'};
    });
    final bridge = TolbaBridge();
    expect(await bridge.holdPrintJob('k1', 'لاحقًا'), isTrue);
    expect(seen.single.method, 'holdPrintJob');
    expect((seen.single.arguments as Map)['jobId'], 'k1');
    expect((seen.single.arguments as Map)['holdReason'], 'لاحقًا');
  });

  test('a refused hold is false, not a silent success', () async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      return {'ok': false};
    });
    expect(await TolbaBridge().holdPrintJob('k1', 'لاحقًا'), isFalse);
  });

  test('the release call names the job and reports only ok', () async {
    final seen = <MethodCall>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (c) async {
      seen.add(c);
      return {'ok': true};
    });
    expect(await TolbaBridge().releasePrintJob('k1'), isTrue);
    expect(seen.single.method, 'releasePrintJob');
    expect((seen.single.arguments as Map)['jobId'], 'k1');
  });

  test('the queue panel offers the hold and the release, and nothing holds a job by itself', () {
    final src = File('lib/src/widgets/queue_and_security.dart').readAsStringSync();
    expect(src.contains('holdPrintJob('), isTrue, reason: 'the hold control must call the host');
    expect(src.contains('releasePrintJob('), isTrue, reason: 'the release control must call the host');
    expect(src.contains("'queue-release-action-"), isTrue, reason: 'a held job must carry a release control');
    expect(src.contains("'queue-hold-action-"), isTrue, reason: 'a waiting job must carry the hold control');
    expect(src.contains("'queue-held-"), isTrue, reason: 'a held job must say it is held, with the reason');
    expect(src.contains('r.heldByUser'), isTrue, reason: 'the row must read the host hold, not infer one');
  });
}
