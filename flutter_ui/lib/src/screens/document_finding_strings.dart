import '../../l10n/app_localizations.dart';

/// Row 51.68: a plan finding in the screen's own language.
///
/// The host sends a code and the values the sentence names; the words are here. Before this the card printed the
/// host's message and fix verbatim, so an English screen read Arabic, and the code the host sent was used only as a
/// widget key while the sentence it could have produced sat unread.
///
/// Two rules the caller keeps:
///  - a list arrives as a list and is joined HERE, with this language's separator, because a string joined on the
///    host carries the host's separator into every language;
///  - a finishing arrives as a key and is worded HERE, for the same reason.
class FindingText {
  const FindingText(this.message, this.fix);

  final String message;
  final String fix;
}

/// The finishing words the host names by key. An unknown key is shown as it arrived: an ugly honest name beats a
/// fluent wrong one.
String finishingWord(AppLocalizations l10n, String key) {
  switch (key.trim().toLowerCase()) {
    case 'staple':
      return l10n.finishingStaple;
    case 'punch':
      return l10n.finishingPunch;
    case 'bind':
      return l10n.finishingBind;
    case 'saddle-stitch':
      return l10n.finishingSaddleStitch;
    case 'edge-stitch':
      return l10n.finishingEdgeStitch;
    case 'fold':
      return l10n.finishingFold;
    case 'trim':
      return l10n.finishingTrim;
    case 'booklet':
      return l10n.finishingBooklet;
    default:
      return key.trim();
  }
}

/// The separator this language uses between items of a list.
String listSeparator(AppLocalizations l10n) => l10n.localeName == 'ar' ? '، ' : ', ';

/// The message and the fix for one finding, in the screen's language, or null for a code this build does not know.
/// A null return is the caller's cue to show nothing rather than the host's sentence: a sentence in the wrong
/// language is worse than an unnamed finding, and the code is already on the card as its key.
FindingText? findingText(AppLocalizations l10n, String code, Map<dynamic, dynamic> params) {
  String str(String key) => params[key]?.toString().trim() ?? '';
  int count(String key) =>
      params[key] is num ? (params[key] as num).toInt() : int.tryParse(str(key)) ?? 0;
  List<String> list(String key) {
    final raw = params[key];
    if (raw is List) {
      return raw.map((e) => e?.toString().trim() ?? '').where((e) => e.isNotEmpty).toList();
    }
    final one = str(key);
    return one.isEmpty ? const <String>[] : <String>[one];
  }

  final sep = listSeparator(l10n);
  switch (code.trim().toUpperCase()) {
    case 'MEDIA_SIZE_UNSUPPORTED':
      final sizes = list('sizes');
      return FindingText(
        l10n.findingMediaSizeMessage(str('size')),
        sizes.isEmpty ? l10n.findingMediaSizeFixOther : l10n.findingMediaSizeFixList(sizes.join(sep)),
      );
    case 'TRAY_UNKNOWN':
      final trays = list('trays');
      return FindingText(
        l10n.findingTrayMessage(str('tray')),
        trays.isEmpty ? l10n.findingTrayFixAuto : l10n.findingTrayFixList(trays.join(sep)),
      );
    case 'COLOUR_UNSUPPORTED':
      return FindingText(l10n.findingColourMessage, l10n.findingColourFix);
    case 'DUPLEX_UNSUPPORTED':
      return FindingText(l10n.findingDuplexMessage, l10n.findingDuplexFix);
    case 'FINISHING_UNSUPPORTED':
      final word = finishingWord(l10n, str('finishing'));
      return FindingText(l10n.findingFinishingMessage(word), l10n.findingFinishingFix(word));
    case 'COPIES_ABOVE_LIMIT':
      return FindingText(
        l10n.findingCopiesMessage(count('max'), count('copies')),
        l10n.findingCopiesFix(count('max')),
      );
    case 'COLOUR_CONTENT_TO_MONO':
      return FindingText(l10n.findingColourPagesMessage(count('colourPages')), l10n.findingColourPagesFix);
    case 'FILE_SIZE_DIFFERS_FROM_PAPER':
      return FindingText(
        l10n.findingFileSizeMessage(list('known').join(sep), str('size')),
        l10n.findingFileSizeFix,
      );
    default:
      return null;
  }
}
