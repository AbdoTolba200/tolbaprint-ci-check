import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/bridge/tolba_bridge.dart';
import 'package:tolbaprint_flutter_ui/src/models/refusal_vocabulary.dart';
import 'package:tolbaprint_flutter_ui/src/screens/saved_presets_bar.dart';

/// A refused save says the host's own reason, in the language on screen.
///
/// This bar used to answer every failed save with one generic line ("Could not save the preset") and
/// drop the reason the host sent, so an empty name, a name already taken and a storage failure all
/// read the same to the person. These are the witnesses that the reason now travels to the screen and
/// is worded there.
void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  const channel = MethodChannel('com.mtolba.printerhubpro/flutter_bridge');

  /// What the host answers to `savePrinterPreset`. Every case below keeps the list call working so the
  /// bar renders, then makes the save fail in the shape that case is about.
  Future<void> pumpBar(WidgetTester tester, {required String locale, required Object? saveAnswer}) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getPrinterPresets') {
        return {
          'ok': true,
          'presets': [
            {'name': 'Draft A4', 'quality': 'DRAFT', 'copies': 1},
          ],
        };
      }
      if (call.method == 'savePrinterPreset') return saveAnswer;
      return null;
    });
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: SavedPresetsBar(
          bridge: bridge,
          printerId: 'p1',
          locale: locale,
          currentValues: () => const {'quality': 'NORMAL', 'copies': 2},
          onApply: (_) {},
        ),
      ),
    ));
    await tester.pumpAndSettle();
    await tester.tap(find.text(locale == 'ar' ? 'حفظ الإعدادات الحالية' : 'Save current settings'));
    await tester.pumpAndSettle();
    await tester.enterText(find.byKey(const ValueKey('saved-preset-name')), 'Mine');
    await tester.tap(find.byKey(const ValueKey('saved-preset-save')));
    await tester.pumpAndSettle();
  }


  /// Same bar, but the delete call is the one that fails. Kept beside the save cases because it is the
  /// same defect on the other button of the same screen.
  Future<void> pumpDelete(WidgetTester tester,
      {required String locale, required Object? deleteAnswer}) async {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, (call) async {
      if (call.method == 'getPrinterPresets') {
        return {
          'ok': true,
          'presets': [
            {'name': 'Draft A4', 'quality': 'DRAFT', 'copies': 1},
          ],
        };
      }
      if (call.method == 'deletePrinterPreset') return deleteAnswer;
      return null;
    });
    final bridge = TolbaBridge();
    addTearDown(bridge.dispose);
    await tester.pumpWidget(MaterialApp(
      home: Scaffold(
        body: SavedPresetsBar(
          bridge: bridge,
          printerId: 'p1',
          locale: locale,
          currentValues: () => const {'quality': 'NORMAL', 'copies': 2},
          onApply: (_) {},
        ),
      ),
    ));
    await tester.pumpAndSettle();
    await tester.tap(find.byTooltip(locale == 'ar' ? 'حذف' : 'Delete'));
    await tester.pumpAndSettle();
    await tester.tap(find.widgetWithText(FilledButton, locale == 'ar' ? 'حذف' : 'Delete'));
    await tester.pumpAndSettle();
  }

  tearDown(() {
    TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger
        .setMockMethodCallHandler(channel, null);
  });

  testWidgets('SavedPresetARefusedSaveIsWordedFromTheHostKeyInArabic', (tester) async {
    await pumpBar(tester, locale: 'ar', saveAnswer: {'ok': false, 'error': 'PRESET_NAME_EMPTY'});
    final wording = refusalText('ar', 'PRESET_NAME_EMPTY');
    expect(wording, isNot(equals(refusalFallback('ar'))));
    expect(find.text(wording), findsOneWidget);
    expect(find.text('تعذّر حفظ الإعداد'), findsNothing);
  });

  testWidgets('SavedPresetARefusedSaveIsWordedFromTheHostKeyInEnglish', (tester) async {
    await pumpBar(tester, locale: 'en', saveAnswer: {'ok': false, 'error': 'PRESET_NAME_EMPTY'});
    final wording = refusalText('en', 'PRESET_NAME_EMPTY');
    expect(wording, isNot(equals(refusalFallback('en'))));
    expect(find.text(wording), findsOneWidget);
    expect(find.text('Could not save the preset'), findsNothing);
  });

  testWidgets('SavedPresetAHostThatSentASentenceIsShownAsItSent', (tester) async {
    // A host that predates keys sends its own sentence. Dropping it would lose the reason and
    // rewording it would change what the host said.
    const sentence = 'Host said the storage is full';
    await pumpBar(tester, locale: 'en', saveAnswer: {'ok': false, 'error': sentence});
    expect(find.text(sentence), findsOneWidget);
  });

  testWidgets('SavedPresetAHostThatSaidNothingStillGetsAnAnswer', (tester) async {
    await pumpBar(tester, locale: 'en', saveAnswer: null);
    expect(find.text('Could not save the preset'), findsOneWidget);
  });

  testWidgets('SavedPresetAnUnknownKeyIsNeverShownAsAToken', (tester) async {
    await pumpBar(tester, locale: 'en', saveAnswer: {'ok': false, 'error': 'NOT_A_REAL_KEY'});
    expect(find.text('NOT_A_REAL_KEY'), findsNothing);
    expect(find.text(refusalFallback('en')), findsOneWidget);
  });
  testWidgets('SavedPresetARefusedDeleteIsWordedFromTheHostKey', (tester) async {
    await pumpDelete(tester, locale: 'en', deleteAnswer: {'ok': false, 'error': 'PRESET_NAME_EMPTY'});
    final wording = refusalText('en', 'PRESET_NAME_EMPTY');
    expect(find.text(wording), findsOneWidget);
    expect(find.text('Could not delete the preset'), findsNothing);
  });

  testWidgets('SavedPresetADeleteTheHostNeverAnsweredStillGetsAnAnswer', (tester) async {
    await pumpDelete(tester, locale: 'en', deleteAnswer: null);
    expect(find.text('Could not delete the preset'), findsOneWidget);
  });
}
