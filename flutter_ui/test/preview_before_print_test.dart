import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart' show AppSection;
import 'package:tolbaprint_flutter_ui/src/screens/print_source_screen.dart';

/// The previewBeforePrint setting, which until now was persisted, sent to the app and read by
/// nothing. Spec 1103 draws the full path as document, preview, page selection, settings, send, and
/// this setting decides whether the preview stop is shown on that path. The share card's own Print
/// is untouched: 50.3 and 50.7 make that card the ask for the share path, in two steps.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');
  late Map<String, dynamic> settings;

  setUp(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': const [],
          'jobs': const [],
          'settings': settings,
        };
      }
      if (call.method == 'useLastDocument') {
        return {'ok': true, 'hasSource': true, 'fileName': 'old.pdf'};
      }
      return null;
    });
  });

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  Future<List<AppSection>> tapLast(WidgetTester t) async {
    t.view.physicalSize = const Size(800, 3200);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    final b = TolbaBridge();
    await b.bootstrap();
    final went = <AppSection>[];
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(body: PrintSourceScreen(bridge: b, setSection: went.add)),
    ));
    await t.pumpAndSettle();
    final f = find.byKey(const Key('source-use-last-document'));
    await t.ensureVisible(f);
    await t.tap(f);
    await t.pumpAndSettle();
    b.dispose();
    return went;
  }

  testWidgets('the setting on sends the full path through the preview', (t) async {
    settings = const {'previewBeforePrint': true};
    expect(await tapLast(t), [AppSection.preview]);
  });

  testWidgets('the setting off takes the document straight to the settings', (t) async {
    settings = const {'previewBeforePrint': false};
    expect(await tapLast(t), [AppSection.printSetup]);
  });

  testWidgets('a host that does not send the key keeps the preview, as the default promises', (t) async {
    settings = const {};
    expect(await tapLast(t), [AppSection.preview]);
  });

  test('the parse reads the key and defaults to on', () {
    expect(AppSettingsVm.fromMap(const {'previewBeforePrint': false}).previewBeforePrint, isFalse);
    expect(AppSettingsVm.fromMap(const {'previewBeforePrint': true}).previewBeforePrint, isTrue);
    expect(AppSettingsVm.fromMap(const {}).previewBeforePrint, isTrue);
  });
}
