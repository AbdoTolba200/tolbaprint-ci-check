import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/numeral_style.dart';
import 'package:tolbaprint_flutter_ui/src/screens/dashboard_screen.dart';

/// Spec 50.72 on the dashboard: stat tiles, the active job's pages and the
/// header date follow the saved numeral style, live.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  testWidgets('dashboard digits flip with the numeral style', (t) async {
    t.view.physicalSize = const Size(800, 3200);
    t.view.devicePixelRatio = 1.0;
    addTearDown(t.view.reset);
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getBootstrap') {
        return {
          'printers': [
            {'id': 'p1', 'displayName': 'P', 'model': 'M', 'onlineState': 'ONLINE',
             'readinessState': 'READY', 'isDefault': true}
          ],
          'jobs': [
            {
              'id': 'j1', 'traceId': 't', 'documentName': 'Doc', 'printerName': 'P',
              'status': 'printing', 'protocol': 'IPP', 'createdAtText': '', 'fileType': 'pdf',
              'pagesPrinted': 3, 'totalPages': 12, 'progress': 0.25, 'explanation': '',
              'failureReason': '', 'canRetry': false, 'canCancel': true,
            }
          ],
          'settings': const {},
        };
      }
      return null;
    });
    final b = TolbaBridge();
    await b.bootstrap();
    await t.pumpWidget(MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: ListenableBuilder(
        listenable: b,
        builder: (_, __) => DashboardScreen(bridge: b, setSection: (_) {}),
      ),
    ));
    await t.pumpAndSettle();
    expect(find.text('1/1'), findsOneWidget, reason: 'connected / total printers');
    expect(find.textContaining('3 / 12'), findsOneWidget);
    final western = RegExp(r'[0-9]');
    final dateBefore = find.textContaining(western);
    expect(dateBefore, findsWidgets);

    b.numerals.value = NumeralStyle.hindi;
    await t.pumpAndSettle();
    expect(find.text('١/١'), findsOneWidget);
    expect(find.textContaining('٣ / ١٢'), findsOneWidget);
    expect(find.text('1/1'), findsNothing);
    expect(find.textContaining('3 / 12'), findsNothing);
    // Nothing on the dashboard is left in western digits, the header date
    // included: the date is formatted through the same style, not beside it.
    expect(find.textContaining(RegExp(r'[0-9]')), findsNothing);
    b.dispose();
  });
}
