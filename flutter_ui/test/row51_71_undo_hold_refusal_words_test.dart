import 'package:flutter/material.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/undo_hold_card.dart';

/// Row 51.71: a refused request emits a key, and a screen turns it into words a person can read.
///
/// The host answers a failed undo hold with a code (failureCode) and, in its own words, a message. The
/// card ignored the code and printed the host's message, which is Arabic whichever language the screen
/// is speaking - and for a refusal it said nothing about the one fact that matters: nothing was sent.
///
/// What this reads: the rendered card. Every case is pumped with a real FAILED answer in the shape the
/// bridge answers with, and the assertion is on the text a person sees.
void main() {
  Future<void> pump(WidgetTester t, Map<String, dynamic> answer, {String lang = 'en'}) async {
    await t.pumpWidget(MaterialApp(
      locale: Locale(lang),
      supportedLocales: AppLocalizations.supportedLocales,
      localizationsDelegates: AppLocalizations.localizationsDelegates,
      home: Scaffold(
        body: UndoHoldCard(
          load: () async => answer,
          undo: (id) async => {'ok': true},
          onInterrupted: (key) async {},
        ),
      ),
    ));
    await t.pump();
    await t.pump();
  }

  testWidgets('51.71: a refusal is worded from its code, and says nothing was sent', (t) async {
    await pump(t, {
      'ok': true,
      'state': 'FAILED',
      'failureCode': 'NO_PROTOCOL_KNOWN',
      'failureMessage': 'لم تُعرف طريقة اتصال تعمل مع هذه الطابعة.',
    });
    expect(find.textContaining('Nothing was sent to the printer'), findsOneWidget);
    expect(find.textContaining('No working connection method'), findsOneWidget);
    expect(find.textContaining('لم تُعرف طريقة اتصال'), findsNothing,
        reason: 'the host message is Arabic whichever language the screen speaks');
    await t.pump(const Duration(seconds: 5));
  });

  testWidgets('51.71: an Office refusal that carries no note key still says nothing was sent', (t) async {
    await pump(t, {
      'ok': true,
      'state': 'FAILED',
      'failureCode': 'NO_TEXT_IN',
    });
    expect(find.textContaining('Nothing was sent to the printer'), findsOneWidget);
    expect(find.textContaining('refused this Office file'), findsOneWidget);
    expect(find.textContaining('may have printed'), findsNothing);
    await t.pump(const Duration(seconds: 5));
  });

  testWidgets('51.71: a refused plan keeps its reason, in the screen\'s language', (t) async {
    const reasonAr = 'لا درج مطابق للمطلوب. لن تُرسل المهمة الآن.';
    const reasonEn =
        'The tray the job asks for is no longer declared by the printer: Tray 2. The job is not being sent now; choose an available tray or try again.';
    await pump(t, {
      'ok': true,
      'state': 'FAILED',
      'failureCode': 'PRINT_DECISION_CHANGED',
      'failureMessage': reasonAr,
      'failureMessageEn': reasonEn,
    });
    expect(find.textContaining('Tray 2'), findsOneWidget,
        reason: 'the specific reason survives, because only the host knows which tray changed');
    expect(find.textContaining(reasonAr), findsNothing,
        reason: 'an English screen must not read the Arabic sentence');
    await t.pump(const Duration(seconds: 5));
  });

  testWidgets('51.71: without an English sentence the code is worded, not the Arabic', (t) async {
    await pump(t, {
      'ok': true,
      'state': 'FAILED',
      'failureCode': 'PRINT_DECISION_CHANGED',
      'failureMessage': 'لا درج مطابق للمطلوب. لن تُرسل المهمة الآن.',
    });
    expect(find.textContaining('لا درج مطابق'), findsNothing,
        reason: 'a host that sends no English falls through to the app\'s own wording');
    expect(find.textContaining('Something about the printer changed'), findsOneWidget);
    await t.pump(const Duration(seconds: 5));
  });

  testWidgets('51.71: a code the app does not know is worded, not printed as a token', (t) async {
    await pump(t, {
      'ok': true,
      'state': 'FAILED',
      'failureCode': 'SOMETHING_NEW_FROM_THE_HOST',
    });
    expect(find.textContaining('SOMETHING_NEW_FROM_THE_HOST'), findsNothing);
    expect(find.textContaining('Check the printer'), findsOneWidget);
    await t.pump(const Duration(seconds: 5));
  });

  testWidgets('51.71: the same refusal reads in Arabic on an Arabic screen', (t) async {
    await pump(t, {
      'ok': true,
      'state': 'FAILED',
      'failureCode': 'PAPER_PREFLIGHT',
    }, lang: 'ar');
    expect(find.textContaining('لم يُرسل شيء إلى الطابعة'), findsOneWidget);
    expect(find.textContaining('PAPER_PREFLIGHT'), findsNothing);
    await t.pump(const Duration(seconds: 5));
  });
}
