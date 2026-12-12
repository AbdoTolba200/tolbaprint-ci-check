import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/screens/confirm_model_sheet.dart';

/// Row 51.57: a refusal that comes back from the bridge is a reason code, and the sentence is the screen's.
///
/// The host used to compose Arabic sentences for the two bind refusals, and this sheet printed them after its own
/// English words: an English screen read "Binding failed: الموديل المختار ليس أحد الاقتراحات…". The sheet's own
/// words were hardcoded English too, so an Arabic screen read English chrome. Both halves are witnessed here, and
/// every case drives the language the sentence is NOT written in first, because that is the only screen where this
/// defect shows itself.
void main() {
  /// The Arabic sentence the host used to send. It must never appear on any screen now, in any language.
  const hostArabic = 'الموديل المختار ليس أحد الاقتراحات التي عرضتها الشاشة';

  Widget harness(Locale locale, Future<String?> Function(String, String) bind) => MaterialApp(
        locale: locale,
        supportedLocales: AppLocalizations.supportedLocales,
        localizationsDelegates: AppLocalizations.localizationsDelegates,
        home: Scaffold(
          body: ConfirmModelSheet(
            printerId: 'p1',
            printerName: 'Office LaserJet',
            candidateModel: 'LaserJet Pro M404dn',
            bind: bind,
          ),
        ),
      );

  Future<void> refuse(WidgetTester tester, Locale locale, String code) async {
    await tester.pumpWidget(harness(locale, (_, __) async => code));
    await tester.pumpAndSettle();
    await tester.tap(find.byKey(const Key('confirm-model-confirm')));
    await tester.pumpAndSettle();
  }

  testWidgets('an English screen refuses in English, and never shows the host Arabic sentence', (tester) async {
    await refuse(tester, const Locale('en'), 'MODEL_NOT_A_CANDIDATE');

    final error = tester.widget<Text>(find.byKey(const Key('confirm-model-error'))).data!;
    expect(error, contains('was not among the suggestions'));
    expect(error.contains(hostArabic), isFalse);
    expect(find.textContaining('ليس أحد الاقتراحات'), findsNothing);
  });

  testWidgets('an Arabic screen refuses in Arabic', (tester) async {
    await refuse(tester, const Locale('ar'), 'MODEL_NOT_A_CANDIDATE');

    final error = tester.widget<Text>(find.byKey(const Key('confirm-model-error'))).data!;
    expect(error, contains('ليس أحد الاقتراحات'));
  });

  testWidgets('the other refusal has its own sentence in both languages', (tester) async {
    await refuse(tester, const Locale('en'), 'MODEL_CONFIRM_REQUIRED');
    expect(
        tester.widget<Text>(find.byKey(const Key('confirm-model-error'))).data,
        contains('only be set from a suggestion'));

    await refuse(tester, const Locale('ar'), 'MODEL_CONFIRM_REQUIRED');
    expect(
        tester.widget<Text>(find.byKey(const Key('confirm-model-error'))).data,
        contains('لم يظهر كاقتراح'));
  });

  testWidgets('a code this build does not know is named, in the screen language', (tester) async {
    // Not one of the nine this build words: this is the last resort, for a code from a newer host. READBACK_MISMATCH
    // used to be the example here and it is worded now, which is why the example had to change.
    await refuse(tester, const Locale('en'), 'SOMETHING_NEW');
    final text = tester.widget<Text>(find.byKey(const Key('confirm-model-error'))).data!;
    expect(text, contains('SOMETHING_NEW'));
    expect(text, contains('refused this model'));
  });

  testWidgets('a refusal that named no reason says so instead of printing a developer string', (tester) async {
    // An empty code is what a thrown call becomes; the exception's own words are not a sentence for a person.
    await refuse(tester, const Locale('en'), '');
    expect(
        tester.widget<Text>(find.byKey(const Key('confirm-model-error'))).data,
        contains('did not say why'));
  });


  // The seven codes the binder can answer with. With these, every code this sheet can receive is worded in both
  // languages, and the generic sentence becomes a last resort for a code from a newer host.
  const binderCodes = <String, List<String>>{
    // code: [English fragment, Arabic fragment]
    'MODEL_EMPTY': ['No model was chosen.', 'لم يُختَر أي موديل'],
    'READ_FAILED': ['Could not read the device.', 'تعذّرت قراءة الجهاز'],
    'PRINTER_NOT_FOUND': ['no longer saved', 'لم يبقَ محفوظًا'],
    'WRITE_FAILED': ['could not be saved', 'تعذّر حفظ الموديل'],
    'READBACK_FAILED': ['Could not confirm the saved model.', 'تعذّر التأكد من الموديل المحفوظ'],
    'READBACK_MISSING': ['vanished after saving', 'اختفى الجهاز بعد الحفظ'],
    'READBACK_MISMATCH': ['The app did not keep the chosen model.', 'لم يحتفظ التطبيق بالموديل المختار'],
  };

  testWidgets('every binder code is worded in English on an English screen', (tester) async {
    for (final entry in binderCodes.entries) {
      await refuse(tester, const Locale('en'), entry.key);
      final text = tester.widget<Text>(find.byKey(const Key('confirm-model-error'))).data!;
      expect(text.toLowerCase(), contains(entry.value[0].toLowerCase()),
          reason: '${entry.key} must be worded in English, not left to the generic sentence');
      expect(text.contains(entry.key), isFalse, reason: '${entry.key} must not show its raw code');
      expect(RegExp(r'[\u0600-\u06FF]').hasMatch(text), isFalse,
          reason: '${entry.key} on an English screen must not contain Arabic: $text');
    }
  });

  testWidgets('every binder code is worded in Arabic on an Arabic screen', (tester) async {
    for (final entry in binderCodes.entries) {
      await refuse(tester, const Locale('ar'), entry.key);
      final text = tester.widget<Text>(find.byKey(const Key('confirm-model-error'))).data!;
      expect(text, contains(entry.value[1]), reason: '${entry.key} must be worded in Arabic');
      expect(text.contains(entry.key), isFalse, reason: '${entry.key} must not show its raw code');
    }
  });

  testWidgets('the sheet speaks the screen language on its own chrome too', (tester) async {
    await tester.pumpWidget(harness(const Locale('en'), (_, __) async => null));
    await tester.pumpAndSettle();
    expect(find.text('Is Office LaserJet a LaserJet Pro M404dn?'), findsOneWidget);
    expect(find.text('Cancel'), findsOneWidget);
    expect(find.text('Confirm'), findsOneWidget);

    await tester.pumpWidget(harness(const Locale('ar'), (_, __) async => null));
    await tester.pumpAndSettle();
    expect(find.textContaining('هل'), findsOneWidget);
    expect(find.text('إلغاء'), findsOneWidget);
    expect(find.text('تأكيد'), findsOneWidget);
  });
}
