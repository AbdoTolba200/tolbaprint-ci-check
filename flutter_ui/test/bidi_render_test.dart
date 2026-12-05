import 'package:flutter/material.dart';
import 'package:flutter/rendering.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';

/// Rendered order, not string content. bidi_text_test.dart checks that isolation marks are inserted; this file
/// lays the text out and reads where each token lands (bigger x = further right), because a mark in the right
/// place is not the same claim as a sentence that reads in the right order.
void main() {
  double xOf(RenderParagraph rp, String shown, String sub) {
    final i = shown.indexOf(sub);
    expect(i, greaterThanOrEqualTo(0), reason: sub);
    return rp
        .getBoxesForSelection(TextSelection(baseOffset: i, extentOffset: i + sub.length))
        .first
        .left;
  }

  /// Renders [raw] through BidiText under [ambient] (the direction a plain Text would inherit) and returns the x of
  /// every token. The tokens are searched in the string BidiText actually shows.
  Future<List<double>> layout(WidgetTester t, String raw, List<String> tokens, TextDirection ambient) async {
    await t.pumpWidget(Directionality(
      textDirection: ambient,
      child: Align(alignment: Alignment.topLeft, child: SizedBox(width: 3000, child: BidiText(raw))),
    ));
    final rp = t.renderObject<RenderParagraph>(find.byType(RichText));
    final shown = isolateBidiRuns(raw);
    return [for (final k in tokens) xOf(rp, shown, k)];
  }

  bool increasing(List<double> v) => [for (var i = 1; i < v.length; i++) v[i] > v[i - 1]].every((b) => b);

  for (final ambient in TextDirection.values) {
    group('ambient ${ambient.name}', () {
      testWidgets('product name inside an Arabic sentence', (t) async {
        final x = await layout(t, 'الطابعة HP LaserJet M404dn جاهزة', ['الطابعة', 'HP', 'LaserJet', 'M404dn', 'جاهزة'], ambient);
        expect(increasing([x[1], x[2], x[3]]), isTrue, reason: 'the Latin name reads left to right: $x');
        expect(x[0], greaterThan(x[3]), reason: 'the first Arabic word is to the right of the name: $x');
        expect(x[4], lessThan(x[1]), reason: 'the last Arabic word is to the left of the name: $x');
      });

      testWidgets('Latin first, Arabic after', (t) async {
        final x = await layout(t, 'HP LaserJet M404dn جاهزة للطباعة', ['HP', 'M404dn', 'جاهزة', 'للطباعة'], ambient);
        expect(x[0], lessThan(x[1]));
        expect(x[2], lessThan(x[0]), reason: 'an Arabic sentence that starts with a Latin name still flows right to left: $x');
        expect(x[3], lessThan(x[2]));
      });

      testWidgets('an IP address in the middle', (t) async {
        final x = await layout(t, 'العنوان 192.168.1.5 يستجيب الآن', ['العنوان', '192.168.1.5', 'يستجيب', 'الآن'], ambient);
        expect(x[0], greaterThan(x[1]));
        expect(x[1], greaterThan(x[2]));
        expect(x[2], greaterThan(x[3]));
      });

      testWidgets('JSON with an Arabic value stays in the order it was written', (t) async {
        final x = await layout(
            t,
            'النتيجة {"name":"طابعة","ink":42} تمت',
            ['النتيجة', '{', 'name', 'طابعة', 'ink', '42', '}', 'تمت'],
            ambient);
        expect(increasing(x.sublist(1, 7)), isTrue, reason: 'the fragment reads { name طابعة ink 42 } left to right: $x');
        expect(x[0], greaterThan(x[6]), reason: 'the word before it is to its right: $x');
        expect(x[7], lessThan(x[1]), reason: 'the word after it is to its left: $x');
      });

      testWidgets('the sentence-final full stop stays at the end of the sentence, not inside the name', (t) async {
        final x = await layout(t, 'تعذرت الطباعة على HP LaserJet M404dn.', ['تعذرت', 'HP', 'M404dn', '.'], ambient);
        expect(x[3], lessThan(x[1]), reason: 'the full stop is at the far left of the line, before the name: $x');
      });

      testWidgets('a status line with a Latin value and a percent', (t) async {
        final x = await layout(t, 'الحالة: ready، الحبر: 42%', ['الحالة', 'ready', 'الحبر', '42%'], ambient);
        expect(x[0], greaterThan(x[1]));
        expect(x[1], greaterThan(x[2]));
        expect(x[2], greaterThan(x[3]));
      });
    });
  }

  const fsi = '\u2068';
  const pdi = '\u2069';

  group('a balanced JSON fragment is one isolate (a depth counter, not a brace match)', () {
    test('nested objects and arrays', () {
      const j = '{"a":{"b":"طابعة"},"c":[1,2,{"d":"ب"}]}';
      expect(isolateBidiRuns('النتيجة $j تمت'), 'النتيجة $fsi$j$pdi تمت');
    });

    test('a brace inside a quoted string does not count', () {
      const j = '{"s":"}","t":"{{","n":"ب"}';
      expect(isolateBidiRuns('النتيجة $j تمت'), 'النتيجة $fsi$j$pdi تمت');
    });

    test('an escaped quote does not end the string', () {
      const j = r'{"s":"a\"}b","n":"ب"}';
      expect(isolateBidiRuns('النتيجة $j تمت'), 'النتيجة $fsi$j$pdi تمت');
    });

    test('an unbalanced fragment falls back to exactly the old behaviour', () {
      // Old behaviour: the Latin pieces are isolated and the Arabic letter splits the run.
      expect(isolateBidiRuns('النتيجة {"a":"ب" تمت'), 'النتيجة $fsi{"a":"$pdiب$fsi"$pdi تمت');
      expect(isolateBidiRuns('النتيجة {"a":{"b":"ب"} تمت'), 'النتيجة $fsi{"a":{"b":"$pdiب$fsi"}$pdi تمت');
    });

    test('a lone brace in ordinary prose is not JSON and behaves as before', () {
      expect(isolateBidiRuns('اكتب { ثم أكمل'), 'اكتب $fsi{$pdi ثم أكمل');
      expect(isolateBidiRuns('اكتب } ثم أكمل'), 'اكتب $fsi}$pdi ثم أكمل');
      expect(isolateBidiRuns('القائمة [ مفتوحة'), 'القائمة $fsi[$pdi مفتوحة');
    });

    test('removing the marks gives back the source, for every case above', () {
      for (final src in [
        'النتيجة {"a":{"b":"طابعة"}} تمت',
        'النتيجة {"a":"ب" تمت',
        'اكتب { ثم أكمل',
        r'ب {"s":"a\"}b"} ب',
      ]) {
        expect(isolateBidiRuns(src).replaceAll(fsi, '').replaceAll(pdi, ''), src);
      }
    });
  });

  group('edge punctuation stays outside the isolate', () {
    test('a sentence-final full stop, comma, colon, question and exclamation mark', () {
      expect(isolateBidiRuns('على HP LaserJet M404dn.'), 'على $fsi' 'HP LaserJet M404dn$pdi.');
      expect(isolateBidiRuns('الطابعة HP، جاهزة'), 'الطابعة $fsi' 'HP$pdi، جاهزة');
      expect(isolateBidiRuns('الطابعة HP, جاهزة'), 'الطابعة $fsi' 'HP$pdi, جاهزة');
      expect(isolateBidiRuns('الاسم: M404dn: جاهزة'), 'الاسم: $fsi' 'M404dn$pdi: جاهزة');
      expect(isolateBidiRuns('هل هي HP?'), 'هل هي $fsi' 'HP$pdi?');
    });

    test('interior punctuation stays in the run', () {
      expect(isolateBidiRuns('العنوان 10.0.2.2:631 يستجيب'), 'العنوان $fsi' '10.0.2.2:631$pdi يستجيب');
    });
  });

  group('isolateValue (a placeholder inside a sentence)', () {
    test('wraps a value in one isolate and leaves an empty value empty', () {
      expect(isolateValue('SocketException: refused'), '${fsi}SocketException: refused$pdi');
      expect(isolateValue(''), '');
    });

    test('removing the marks gives the value back', () {
      const v = r'C:\Users\Doc 1.pdf';
      expect(isolateValue(v).replaceAll(fsi, '').replaceAll(pdi, ''), v);
    });

    for (final ambient in TextDirection.values) {
      testWidgets('an English exception after an Arabic prefix reads left to right, ambient ${ambient.name}', (t) async {
        const value = 'SocketException: Connection refused';
        final shown = 'تعذر الاتصال بالنواة: ${isolateValue(value)}';
        await t.pumpWidget(Directionality(
          textDirection: ambient,
          child: Align(
              alignment: Alignment.topLeft,
              child: SizedBox(width: 3000, child: Text(shown, textDirection: TextDirection.rtl))),
        ));
        final rp = t.renderObject<RenderParagraph>(find.byType(RichText));
        final x = [for (final k in ['تعذر', 'SocketException', 'Connection', 'refused']) xOf(rp, shown, k)];
        expect(x[0], greaterThan(x[1]), reason: 'the Arabic prefix is to the right of the value: $x');
        expect(x[1], lessThan(x[2]));
        expect(x[2], lessThan(x[3]));
      });
    }
  });

  test('isolateBidiRuns on a lone punctuation run adds no empty isolate', () {
    expect(isolateBidiRuns('تم.'), 'تم.');
  });
}
