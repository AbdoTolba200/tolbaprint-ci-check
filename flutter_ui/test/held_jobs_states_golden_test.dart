import 'dart:io';

import 'package:flutter/material.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/models/app_models.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/held_jobs_section.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/held_jobs_strings.dart';

/// Row 43.2: the held-jobs card in each state it can be in, plus the release dialog in both forms.
///
/// The behavioural assertions run everywhere: a printer that never declared a job password gets no
/// PIN field, and the two empty states are sentences rather than a bare list. The golden images are
/// written only when HELD_JOBS_GOLDENS=1, because a golden is tied to the machine that rendered it
/// (fonts, engine version, text scaling) and a comparison that fails on a different machine teaches
/// nobody anything. To produce the images:
///
///   HELD_JOBS_GOLDENS=1 flutter test --update-goldens test/held_jobs_states_golden_test.dart
///
/// They land in test/goldens/held_jobs/.
final bool _goldenEnabled = Platform.environment['HELD_JOBS_GOLDENS'] == '1';

class _Harness {
  static Future<void> loadFonts() async {
    final loader = FontLoader('Cairo');
    for (final name in const ['Cairo-Regular.ttf', 'Cairo-Medium.ttf', 'Cairo-SemiBold.ttf']) {
      final bytes = File('assets/fonts/$name').readAsBytesSync();
      loader.addFont(Future.value(ByteData.view(bytes.buffer)));
    }
    await loader.load();
    await _loadMaterialIcons();
  }

  /// Without this the icons render as empty boxes in every image, which hides nothing real but makes
  /// the pictures hard to judge. The file is found by walking up from the running executable, so no
  /// path from one machine is baked in, and a machine without it simply renders boxes.
  static Future<void> _loadMaterialIcons() async {
    final font = _findMaterialIcons();
    if (font == null) return;
    final loader = FontLoader('MaterialIcons');
    loader.addFont(Future.value(ByteData.view(font.readAsBytesSync().buffer)));
    await loader.load();
  }

  static File? _findMaterialIcons() {
    var dir = File(Platform.resolvedExecutable).parent;
    for (var i = 0; i < 7; i++) {
      for (final path in [
        '${dir.path}/artifacts/material_fonts/MaterialIcons-Regular.otf',
        '${dir.path}/material_fonts/MaterialIcons-Regular.otf',
      ]) {
        final candidate = File(path);
        if (candidate.existsSync()) return candidate;
      }
      dir = dir.parent;
    }
    return null;
  }
}

HeldJobsVm _rows({required bool passwordSupported}) => HeldJobsVm(
      state: 'ROWS',
      declaresRelease: true,
      passwordSupported: passwordSupported,
      reason: '',
      rows: const [
        HeldJobRowVm(
          ippJobId: 21,
          name: 'تقرير-ديسمبر.pdf',
          user: 'abdul',
          holdUntil: 'indefinite',
          reasons: ['job-hold-until-specified'],
          sizeKOctets: 248,
        ),
        HeldJobRowVm(
          ippJobId: 24,
          name: 'Contract-final.docx',
          user: 'sara',
          holdUntil: 'day-time',
          reasons: [],
          sizeKOctets: 96,
        ),
      ],
    );

Future<void> _pump(WidgetTester tester, HeldJobsVm? answer) async {
  tester.view.physicalSize = const Size(1080, 1600);
  tester.view.devicePixelRatio = 2.0;
  addTearDown(tester.view.resetPhysicalSize);
  addTearDown(tester.view.resetDevicePixelRatio);
  await tester.pumpWidget(
    MaterialApp(
      theme: ThemeData(useMaterial3: true, fontFamily: 'Cairo'),
      home: Directionality(
        textDirection: TextDirection.rtl,
        child: Scaffold(
          body: Padding(
            padding: const EdgeInsets.all(16),
            child: HeldJobsSection(
              load: () async => answer,
              release: (ippJobId, pin) async => null,
              lang: 'ar',
            ),
          ),
        ),
      ),
    ),
  );
  await tester.pumpAndSettle();
}

Future<void> _maybeGolden(WidgetTester tester, Finder finder, String name) async {
  if (!_goldenEnabled) return;
  await expectLater(finder, matchesGoldenFile(name));
}

void main() {
  setUpAll(_Harness.loadFonts);

  testWidgets('ROWS: the jobs the printer is holding', (tester) async {
    await _pump(tester, _rows(passwordSupported: true));
    expect(find.text('تقرير-ديسمبر.pdf'), findsOneWidget);
    expect(find.text('Contract-final.docx'), findsOneWidget);
    await _maybeGolden(tester, find.byType(HeldJobsSection), 'goldens/held_jobs/1_rows.png');
  });

  testWidgets('NONE: the printer answered and holds nothing, and says so', (tester) async {
    await _pump(
      tester,
      const HeldJobsVm(
        state: 'NONE',
        declaresRelease: true,
        passwordSupported: true,
        reason: '',
        rows: [],
      ),
    );
    // The sentence is the state: an empty card with nothing under the header is the failure.
    expect(find.text('الطابعة لا تحتجز أي مهمة الآن.'), findsOneWidget);
    await _maybeGolden(tester, find.byType(HeldJobsSection), 'goldens/held_jobs/2_none.png');
  });

  testWidgets('NOT_DECLARED: a printer that never said it holds jobs', (tester) async {
    await _pump(
      tester,
      const HeldJobsVm(
        state: 'NOT_DECLARED',
        declaresRelease: false,
        passwordSupported: false,
        reason: '',
        rows: [],
      ),
    );
    expect(find.textContaining('لم تُعلن أنها تحتجز'), findsOneWidget);
    await _maybeGolden(tester, find.byType(HeldJobsSection), 'goldens/held_jobs/3_not_declared.png');
  });

  testWidgets('COULD_NOT_ASK: the question failed and the reason is shown', (tester) async {
    await _pump(
      tester,
      const HeldJobsVm(
        state: 'COULD_NOT_ASK',
        declaresRelease: true,
        passwordSupported: true,
        reason: 'connection refused',
        rows: [],
      ),
    );
    // The localized sentence first, then the printer's own words underneath it, named as the
    // printer's: not translated, not paraphrased, and still exactly what the printer said.
    expect(find.textContaining('تعذّر سؤال الطابعة'), findsOneWidget);
    expect(find.text('من الطابعة: connection refused'), findsOneWidget);
    await _maybeGolden(tester, find.byType(HeldJobsSection), 'goldens/held_jobs/4_could_not_ask.png');
  });

  testWidgets('the host could not be asked at all, which is not the same as empty', (tester) async {
    await _pump(tester, null);
    expect(find.text('تعذّر سؤال الطابعة عن مهامها المحتجزة. جرّب التحديث.'), findsOneWidget);
    await _maybeGolden(tester, find.byType(HeldJobsSection), 'goldens/held_jobs/5_host_unavailable.png');
  });

  testWidgets('release dialog when the printer declared a job password', (tester) async {
    await _pump(tester, _rows(passwordSupported: true));
    await tester.tap(find.byType(FilledButton).first);
    await tester.pumpAndSettle();
    expect(find.byType(TextField), findsOneWidget);
    await _maybeGolden(tester, find.byType(AlertDialog), 'goldens/held_jobs/6_release_dialog_with_pin.png');
  });

  testWidgets('release dialog when the printer never declared a job password', (tester) async {
    await _pump(tester, _rows(passwordSupported: false));
    await tester.tap(find.byType(FilledButton).first);
    await tester.pumpAndSettle();
    // No PIN field at all: a printer that cannot honour one must not be handed one.
    expect(find.byType(TextField), findsNothing);
    expect(find.textContaining('لم تُعلن أنها تقبل رقم PIN'), findsOneWidget);
    await _maybeGolden(
      tester,
      find.byType(AlertDialog),
      'goldens/held_jobs/7_release_dialog_without_pin.png',
    );
  });

  // The hold keyword is a protocol value. Every one RFC 8011 defines is rendered in the language on
  // screen, and a keyword this table does not know stays raw rather than being hidden.
  test('every hold keyword is rendered, and a keyword we do not know stays raw', () {
    const known = {
      'no-hold': 'بدون تعليق',
      'indefinite': 'معلّقة حتى الإفراج',
      'day-time': 'حتى نهاية اليوم',
      'night-time': 'حتى نهاية الليلة',
      'second-shift': 'حتى نهاية الوردية الثانية',
      'third-shift': 'حتى نهاية الوردية الثالثة',
      'weekend': 'حتى نهاية عطلة الأسبوع',
    };
    for (final entry in known.entries) {
      expect(heldUntilText('ar', entry.key), entry.value, reason: entry.key);
      expect(heldUntilText('ar', entry.key), isNot(entry.key), reason: entry.key);
      expect(heldUntilText('en', entry.key), isNot(entry.key), reason: entry.key);
    }
    // Case and stray whitespace from the attribute value must not defeat the table.
    expect(heldUntilText('ar', ' INDEFINITE '), 'معلّقة حتى الإفراج');
    expect(heldUntilText('ar', 'next-tuesday'), 'next-tuesday');
  });
}
