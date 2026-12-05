import 'package:flutter/widgets.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/src/widgets/bidi_text.dart';

const String fsi = '\u2068';
const String pdi = '\u2069';

void main() {
  test('direction comes from the string, not from the app locale', () {
    expect(bidiDirectionOf('تم حفظ الطابعة بنجاح'), TextDirection.rtl);
    expect(bidiDirectionOf('Printer saved successfully'), TextDirection.ltr);
    expect(bidiDirectionOf('HP LaserJet 400 جاهزة للطباعة'), TextDirection.rtl);
    expect(bidiDirectionOf('10.0.2.2'), TextDirection.ltr);
    expect(bidiDirectionOf(''), TextDirection.ltr);
  });

  test('a Latin product name inside an Arabic sentence is isolated', () {
    const source = 'الطابعة HP LaserJet 400 جاهزة';
    final isolated = isolateBidiRuns(source);
    expect(isolated.contains('${fsi}HP LaserJet 400$pdi'), isTrue);
    expect(isolated.replaceAll(fsi, '').replaceAll(pdi, ''), source);
  });

  test('an IP address and a number keep their own order', () {
    const source = 'العنوان 10.0.2.2 يستجيب في 1200 مللي ثانية';
    final isolated = isolateBidiRuns(source);
    expect(isolated.contains('${fsi}10.0.2.2$pdi'), isTrue);
    expect(isolated.contains('${fsi}1200$pdi'), isTrue);
    expect(isolated.replaceAll(fsi, '').replaceAll(pdi, ''), source);
  });

  test('a JSON fragment inside an Arabic sentence is isolated as one run', () {
    const source = 'النتيجة {"status":"ready","ink":42} من الطابعة';
    final isolated = isolateBidiRuns(source);
    expect(isolated.contains('${fsi}{"status":"ready","ink":42}$pdi'), isTrue);
    expect(isolated.replaceAll(fsi, '').replaceAll(pdi, ''), source);
  });

  test('Arabic-Indic digits and Arabic punctuation stay inside the Arabic text', () {
    const source = 'الطابعة جاهزة، مستوى الحبر ٤٢٪ هل تريد الطباعة؟';
    expect(bidiDirectionOf(source), TextDirection.rtl);
    final isolated = isolateBidiRuns(source);
    // U+0660-U+0669 (Arabic-Indic digits), U+060C (Arabic comma), U+061F
    // (Arabic question mark) and U+066A (Arabic percent) are Arabic script, so
    // none of them starts a Latin run and nothing gets isolated.
    expect(isolated.contains(fsi), isFalse);
    expect(isolated, source);
    expect(bidiDirectionOf('٤٢'), TextDirection.rtl);
  });

  test('an English string is left exactly as it was', () {
    const english = 'TolbaSim-IPP answered in 1200 ms';
    expect(isolateBidiRuns(english), english);
  });
  test('a bracket in Arabic keeps mirroring: only the token inside is isolated', () {
    const source = 'مدعوم (1)';
    final isolated = isolateBidiRuns(source);
    expect(isolated, 'مدعوم (${fsi}1$pdi)');
    // A bracket inside the isolate would show up as an isolate that STARTS with the opening bracket
    // or ENDS with the closing one. A bracket immediately BEFORE an isolate is the correct shape.
    expect(isolated.contains('$fsi('), isFalse, reason: 'no isolate starts with the opening bracket');
    expect(isolated.contains(')$pdi'), isFalse, reason: 'no isolate ends with the closing bracket');
    expect(isolated.contains('(${fsi}1$pdi)'), isTrue, reason: 'the bracket sits outside the isolated 1');
    expect(isolated.replaceAll(fsi, '').replaceAll(pdi, ''), source);
  });

  test('Arabic-Indic digits in brackets hold nothing to isolate', () {
    const source = '(٢)';
    expect(isolateBidiRuns(source), source);
    expect(isolateBidiRuns(source).contains(fsi), isFalse);
  });

  test('a bracketed Latin token keeps its brackets outside the isolate', () {
    const source = 'الطابعة (HP) جاهزة';
    final isolated = isolateBidiRuns(source);
    expect(isolated.contains('(${fsi}HP$pdi)'), isTrue);
    expect(isolated.replaceAll(fsi, '').replaceAll(pdi, ''), source);
  });

  test('a bracketed IP address isolates the address, not the brackets', () {
    const source = 'الطابعة (192.168.1.5) لا تستجيب';
    final isolated = isolateBidiRuns(source);
    expect(isolated.contains('(${fsi}192.168.1.5$pdi)'), isTrue);
    expect(isolated.replaceAll(fsi, '').replaceAll(pdi, ''), source);
  });

  test('a URL or host name is still one isolated run', () {
    const source = 'العنوان ipp://192.168.1.5 غير مستجيب';
    final isolated = isolateBidiRuns(source);
    expect(isolated.contains('${fsi}ipp://192.168.1.5$pdi'), isTrue);
    expect(isolated.replaceAll(fsi, '').replaceAll(pdi, ''), source);
  });

}
