// Writes the native-review list: one line per Alexandrian or Saidi string,
// next to the Cairene text it replaces.
//   dart run tool/dialect_review.dart > DIALECT-REVIEW.txt
import 'package:tolbaprint_flutter_ui/src/dialect/arabic_dialect.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/brain_dialects.dart';
import 'package:tolbaprint_flutter_ui/src/dialect/guide_dialects.dart';
import 'package:tolbaprint_flutter_ui/src/guides/guide_strings.dart';
import 'package:tolbaprint_flutter_ui/src/screens/brain_strings.dart';

void main() {
  DialectState.setPref(ArabicDialectPref.cairene);
  void dump(String label, Map<String, String> m, String Function(String) cairo) {
    for (final e in m.entries) {
      print('$label | ${e.key} | CAIRENE: ${cairo(e.key)} | $label: ${e.value}');
    }
  }

  dump('ALEXANDRIAN', kBrainAlexandrian, (k) => bs('ar', k));
  dump('ALEXANDRIAN', kGuideAlexandrian, (k) => gs('ar', k));
  dump('SAIDI', kBrainSaidi, (k) => bs('ar', k));
  dump('SAIDI', kGuideSaidi, (k) => gs('ar', k));
}
