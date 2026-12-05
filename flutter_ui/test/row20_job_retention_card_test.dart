import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/screens/settings_screen.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/job_retention_card.dart';

// Row 20.2, job retention. Default is keep everything: nothing is deleted until the user picks a
// number and confirms. Card tests prove the card; the last test mounts the real SettingsScreen and
// fails by name if the card is removed from it.

const _channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

Widget _card(AppSettingsVm s, Future<SettingsSaveOutcome> Function(int) onSave) => MaterialApp(
      home: Scaffold(body: SingleChildScrollView(child: JobRetentionCard(settings: s, onSave: onSave, languageCode: 'en'))),
    );

AppSettingsVm _s(int? days) => AppSettingsVm.fromMap({'darkMode': false, if (days != null) 'jobRetentionDays': days});

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();

  testWidgets('the card says nothing is deleted until a number is picked, and marks the stored choice', (t) async {
    await t.pumpWidget(_card(_s(0), (d) async => SettingsSaveOutcome.saved));
    expect(find.text('Nothing is deleted until you pick a number of days and confirm.'), findsOneWidget);
    expect(t.widget<ChoiceChip>(find.byKey(const Key('retention-0'))).selected, isTrue);
    expect(t.widget<ChoiceChip>(find.byKey(const Key('retention-30'))).selected, isFalse);
  });

  testWidgets('a host that did not report retention shows "Not reported" and no chip is selected', (t) async {
    await t.pumpWidget(_card(_s(null), (d) async => SettingsSaveOutcome.saved));
    expect(find.text('Not reported'), findsOneWidget);
    for (final d in JobRetentionCard.choices) {
      expect(t.widget<ChoiceChip>(find.byKey(Key('retention-$d'))).selected, isFalse);
    }
  });

  testWidgets('picking days asks first, and cancelling saves nothing', (t) async {
    final calls = <int>[];
    await t.pumpWidget(_card(_s(0), (d) async {
      calls.add(d);
      return SettingsSaveOutcome.saved;
    }));
    await t.tap(find.byKey(const Key('retention-30')));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('retention-confirm')), findsOneWidget);
    expect(find.textContaining('cannot be undone'), findsOneWidget);
    await t.tap(find.byKey(const Key('retention-cancel')));
    await t.pumpAndSettle();
    expect(calls, isEmpty);
  });

  testWidgets('confirming sends the number and reports the host result', (t) async {
    final calls = <int>[];
    await t.pumpWidget(_card(_s(0), (d) async {
      calls.add(d);
      return SettingsSaveOutcome.notStored;
    }));
    await t.tap(find.byKey(const Key('retention-90')));
    await t.pumpAndSettle();
    await t.tap(find.byKey(const Key('retention-confirm-yes')));
    await t.pumpAndSettle();
    expect(calls, [90]);
    expect(find.textContaining('did not keep'), findsOneWidget);
    expect(find.text('Saved.'), findsNothing);
  });

  testWidgets('going back to keep everything needs no confirmation', (t) async {
    final calls = <int>[];
    await t.pumpWidget(_card(_s(30), (d) async {
      calls.add(d);
      return SettingsSaveOutcome.saved;
    }));
    await t.tap(find.byKey(const Key('retention-0')));
    await t.pumpAndSettle();
    expect(find.byKey(const Key('retention-confirm')), findsNothing);
    expect(calls, [0]);
  });

  testWidgets('the settings screen shows the card with the reported value and sends the picked number', (t) async {
    t.view.physicalSize = const Size(800, 9000);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final saves = <Map<dynamic, dynamic>>[];
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, (c) async => null);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(const MethodChannel('com.mtolba.printerhubpro/events'), (c) async => null); // listen/cancel answer null: the bridge stays on polling
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, (call) async {
      Map<String, dynamic> settings() => {'darkMode': false, 'languageCode': 'en', 'jobRetentionDays': 0};
      if (call.method == 'getBootstrap') {
        return {'printers': <dynamic>[], 'jobs': <dynamic>[], 'settings': settings(), 'preview': <String, dynamic>{}};
      }
      if (call.method == 'saveAppSettings') {
        saves.add(call.arguments as Map<dynamic, dynamic>);
        return settings(); // a host that ignores the key
      }
      if (call.method == 'getPreviewState') return <String, dynamic>{};
      throw MissingPluginException('no mock for ${call.method}');
    });
    final bridge = TolbaBridge();
    await bridge.bootstrap();
    try {
      await t.pumpWidget(MaterialApp(
        locale: const Locale('en'),
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        supportedLocales: AppLocalizations.supportedLocales,
        home: Scaffold(
          body: SettingsScreen(bridge: bridge, onSimpleModeChanged: (_) async {}, onReplayOnboarding: () {}, setSection: (_) {}),
        ),
      ));
      await t.pump(const Duration(seconds: 2));
      expect(find.byKey(const Key('job-retention-card')), findsOneWidget);
      expect(t.widget<ChoiceChip>(find.byKey(const Key('retention-0'))).selected, isTrue);
      await t.ensureVisible(find.byKey(const Key('retention-7')));
      await t.tap(find.byKey(const Key('retention-7')));
      await t.pumpAndSettle();
      await t.tap(find.byKey(const Key('retention-confirm-yes')));
      await t.pumpAndSettle();
      expect(saves.any((m) => m['jobRetentionDays'] == 7), isTrue);
      expect(find.textContaining('did not keep'), findsOneWidget);
    } finally {
      await t.pumpWidget(const SizedBox());
      bridge.dispose();
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(_channel, null);
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(SystemChannels.platform, null);
      TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger.setMockMethodCallHandler(const MethodChannel('com.mtolba.printerhubpro/events'), null);
    }
  });
}
