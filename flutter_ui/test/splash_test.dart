import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/splash_screen.dart';

/// Splash screen tests.
///
/// FIXTURE NOTE: statusText values below are the real bridge bootstrap
/// messages (constants from TolbaBridge) — no fabricated runtime data. The
/// splash runs a repeating pulse animation, so tests pump fixed durations
/// instead of pumpAndSettle.
void main() {
  Widget harness({required Widget child}) {
    return MaterialApp(
      locale: const Locale('ar'),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: child,
    );
  }

  testWidgets('loading state shows the real bootstrap message and a spinner',
      (tester) async {
    await tester.pumpWidget(harness(
      // Real initial bridge message (TolbaBridge.bootstrapMessage default).
      child: const TolbaSplashScreen(statusText: 'جاري تهيئة الاتصال بالنواة الحقيقية'),
    ));
    await tester.pump(const Duration(milliseconds: 300));

    expect(find.byType(CircularProgressIndicator), findsOneWidget);
    expect(find.text('جاري تهيئة الاتصال بالنواة الحقيقية'), findsOneWidget);
    expect(find.byType(OutlinedButton), findsNothing); // no retry while loading
  });

  testWidgets('failure state shows honest error + retry that re-runs bootstrap',
      (tester) async {
    var retryCount = 0;
    await tester.pumpWidget(harness(
      child: TolbaSplashScreen(
        // Real failure message produced by TolbaBridge.bootstrap() on hydration
        // failure (phase 'disconnected') — shown verbatim, no invented text.
        statusText: 'تعذر الاتصال بالنواة: MissingPluginException',
        failed: true,
        onRetry: () => retryCount++,
      ),
    ));
    await tester.pump(const Duration(milliseconds: 300));

    expect(find.text('تعذر الاتصال بنواة TolbaPrint'), findsOneWidget);
    expect(find.text('تعذر الاتصال بالنواة: MissingPluginException'), findsOneWidget);
    // No spinner on failure — the app is not pretending to load.
    expect(find.byType(CircularProgressIndicator), findsNothing);
    expect(find.byType(OutlinedButton), findsOneWidget);

    await tester.tap(find.byType(OutlinedButton));
    expect(retryCount, 1);
  });
}
