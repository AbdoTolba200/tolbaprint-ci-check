import '../../l10n/app_localizations.dart';
import 'document_finding_strings.dart';

/// 51.96: one plan line, worded by the screen.
///
/// The host builds the plan's lines in its own language (DocumentPlanEstimator's twelve `line(...)` calls) and used
/// to send the finished sentence. The card printed it, so an English screen showed Arabic. The host now sends a code
/// and the values the sentence names; the words are here.
///
/// The fallback rule, and it has two halves that must not be confused:
///  - for a code this build knows, the host's own text is a defect: it is the wrong language on the screen;
///  - for a code this build does not know, the host's text is the least-bad answer. Inventing words for a code we
///    have never seen is worse than showing what the host sent.
/// The completeness test in row51_96_plan_lines_language_test.dart is what keeps the first half from becoming the
/// second: every code the host can emit must have an entry here, or that test reds.
class PlanLineText {
  const PlanLineText(this.label, this.value);

  final String label;
  final String value;
}

/// Every code the host can put on a plan line. The completeness test reads the host's own file and compares.
const List<String> planLineCodes = <String>[
  'PRINTER',
  'TRAY',
  'MEDIA_SIZE',
  'MEDIA_TYPE',
  'COLOUR',
  'QUALITY',
  'DUPLEX',
  'FINISHING',
  'COPIES',
  'PAGES',
  'MARGIN',
  'SCALING',
];

/// The line in this language, or null for a code this build does not know (the caller then shows the host's line).
PlanLineText? planLineText(AppLocalizations l, String code, Map<dynamic, dynamic> params) {
  String p(String key) => params[key]?.toString().trim() ?? '';
  final notChosen = l.planValueNotChosen;
  final label = switch (code.trim().toUpperCase()) {
    'PRINTER' => l.planLinePrinter,
    'TRAY' => l.planLineTray,
    'MEDIA_SIZE' => l.planLineMediaSize,
    'MEDIA_TYPE' => l.planLineMediaType,
    'COLOUR' => l.planLineColour,
    'QUALITY' => l.planLineQuality,
    'DUPLEX' => l.planLineDuplex,
    'FINISHING' => l.planLineFinishing,
    'COPIES' => l.planLineCopies,
    'PAGES' => l.planLinePages,
    'MARGIN' => l.planLineMargin,
    'SCALING' => l.planLineScaling,
    _ => null,
  };
  if (label == null) return null;

  final value = switch (code.trim().toUpperCase()) {
    // A name the printer or the file carries: it is data, not a word of ours.
    'PRINTER' || 'TRAY' || 'MEDIA_SIZE' || 'MEDIA_TYPE' => p('value').isEmpty ? notChosen : p('value'),
    'COLOUR' => switch (p('value').toLowerCase()) {
        'colour' => l.planColourColour,
        'mono' => l.planColourMono,
        _ => notChosen,
      },
    'QUALITY' => switch (p('value').toLowerCase()) {
        'draft' => l.planQualityDraft,
        'normal' => l.planQualityNormal,
        'high' => l.planQualityHigh,
        _ => notChosen,
      },
    'DUPLEX' => p('on').toLowerCase() == 'true' ? l.planValueYes : l.planValueNo,
    'FINISHING' => p('key').isEmpty
        ? l.planFinishingNone
        // A finishing name this build cannot word is shown as the printer's own word: the job did ask for
        // something, and "none" would be the card inventing an answer.
        : _finishing(l, p('key'), p('name')),
    // A count is a number in both languages.
    'COPIES' => p('count').isEmpty ? notChosen : p('count'),
    'PAGES' => _pages(l, p('all'), p('total'), p('none'), p('listed'), p('count')),
    'MARGIN' => p('mm').isEmpty ? notChosen : l.planMarginMm(p('mm')),
    'SCALING' => switch (p('mode').toLowerCase()) {
        '' => notChosen,
        'fit' => l.planScalingFit,
        'fill' => l.planScalingFill,
        'actual' => l.planScalingActual,
        // A mode this table does not know is the host's own word, for the same reason as a finishing name.
        _ => p('mode'),
      },
    _ => notChosen,
  };
  return PlanLineText(label, value);
}

/// A finishing in this language. An unknown key is shown as the host's own name when it sent one, and as the key
/// itself otherwise - an ugly honest name beats a fluent wrong one.
String _finishing(AppLocalizations l, String key, String name) {
  final word = finishingWord(l, key);
  if (word != key) return word;
  return name.isEmpty ? key : name;
}

/// The page selection in this language. A list longer than the host listed says how many pages there are, the same
/// rule the host applies to its own sentence - a truncated list that looks complete is the defect.
String _pages(AppLocalizations l, String all, String total, String none, String listed, String count) {
  if (all == 'true') return total.isEmpty ? l.planPagesAllUnknown : l.planPagesAll(total);
  if (none == 'true') return l.planPagesNone;
  final shown = listed.split(',').where((e) => e.isNotEmpty).length;
  final whole = int.tryParse(count) ?? 0;
  return whole > shown ? l.planPagesMore(listed, count) : listed;
}
