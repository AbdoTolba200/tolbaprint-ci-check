import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';

/// Row 20.2: the scan settings and job retention values the host reports, and
/// what a write actually achieved. A host that does not store a key must read as
/// "not stored", and a missing value must read as unknown rather than as 0,
/// because 0 means keep the job history forever.
const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, null);
  });

  Map<String, dynamic> settingsMap({Map<String, dynamic> extra = const {}}) => {
        'darkMode': false,
        'languageCode': 'ar',
        ...extra,
      };

  Future<TolbaBridge> bridgeWith({
    required Object? Function(MethodCall call) onSave,
    Map<String, dynamic> settings = const {},
  }) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(_channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': <dynamic>[],
          'jobs': <dynamic>[],
          'settings': settingsMap(extra: settings),
          'preview': <String, dynamic>{},
        };
      }
      if (call.method == 'saveAppSettings') return onSave(call);
      if (call.method == 'getPreviewState') return <String, dynamic>{};
      throw MissingPluginException('no mock for ${call.method}');
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    // The rule (test/NOTES_widget_pumping.md): a test that bootstraps disposes the bridge in its own
    // body, not in a teardown - the binding checks for pending timers before teardowns run.
    return bridge;
  }

  test('Row20_2AMissingRetentionIsUnknownAndZeroIsAChoice', () {
    final absent = AppSettingsVm.fromMap({'darkMode': false});
    expect(absent.jobRetentionDays, isNull, reason: 'no answer is not 30 and is not 0');
    expect(absent.defaultSubnet, isNull);
    expect(absent.scanStart, isNull);

    final forever = AppSettingsVm.fromMap({'darkMode': false, 'jobRetentionDays': 0});
    expect(forever.jobRetentionDays, 0, reason: '0 means keep forever and must survive');

    final thirty = AppSettingsVm.fromMap({'darkMode': false, 'jobRetentionDays': 30});
    expect(thirty.jobRetentionDays, 30);

    // An absent key keeps what was known before instead of wiping it.
    final carried = AppSettingsVm.fromMap(
      {'darkMode': false},
      previous: thirty,
    );
    expect(carried.jobRetentionDays, 30);
  });

  test('Row20_2AScanSettingsWriteIsSavedOnlyWhenTheSnapshotComesBackWithIt', () async {
    final bridge = await bridgeWith(
      onSave: (call) => settingsMap(extra: {
        'defaultSubnet': '192.168.1',
        'scanStart': 10,
        'scanEnd': 200,
        'timeoutMs': 800,
      }),
    );
    final outcome = await bridge.saveScanSettings(
      defaultSubnet: '192.168.1',
      scanStart: 10,
      scanEnd: 200,
      scanTimeoutMs: 800,
    );
    expect(outcome, SettingsSaveOutcome.saved);
    expect(bridge.settings.scanStart, 10);
    expect(bridge.settings.scanTimeoutMs, 800);
    bridge.dispose();
  });

  test('Row20_2AHostThatIgnoresTheScanKeysReadsAsNotStoredNeverAsSaved', () async {
    final bridge = await bridgeWith(onSave: (call) => settingsMap());
    final outcome = await bridge.saveScanSettings(defaultSubnet: '10.0.0', scanStart: 2);
    expect(outcome, SettingsSaveOutcome.notStored);
    expect(bridge.settings.defaultSubnet, isNull);
    bridge.dispose();
  });

  test('Row20_2RetentionZeroIsSentAndCheckedAsZero', () async {
    final bridge = await bridgeWith(
      onSave: (call) => settingsMap(extra: {'jobRetentionDays': 0}),
    );
    expect(await bridge.saveJobRetention(0), SettingsSaveOutcome.saved);
    expect(bridge.settings.jobRetentionDays, 0);
    bridge.dispose();
  });

  test('Row20_2ARetentionWriteTheHostDoesNotStoreIsNotReportedAsSaved', () async {
    final bridge = await bridgeWith(onSave: (call) => settingsMap());
    expect(await bridge.saveJobRetention(90), SettingsSaveOutcome.notStored);
    expect(bridge.settings.jobRetentionDays, isNull);
    bridge.dispose();
  });

  test('Row20_2AFailedRetentionWriteIsFailedNotSaved', () async {
    final bridge = await bridgeWith(onSave: (call) => throw PlatformException(code: 'invalid_retention_days'));
    expect(await bridge.saveJobRetention(7), SettingsSaveOutcome.failed);
    expect(bridge.settings.jobRetentionDays, isNull);
    bridge.dispose();
  });
}
