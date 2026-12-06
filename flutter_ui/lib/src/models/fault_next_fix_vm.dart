/// One answer from the host's `faultNextFix` call: what to offer after the user says a fix did not work.
///
/// The host decides. This model only carries its answer, so the panel never invents a next step: when
/// [status] is not `found` there is nothing to show and the panel says so in words rather than drawing
/// an empty card.
///
/// [source] is `web` for a fix read off a vendor page and `db` for one from the maker's error-code
/// table. A web fix is always shown with its own unconfirmed marker - it is the one thing in this flow
/// that has not been verified against the printer in front of the user.
class FaultNextFixVm {
  const FaultNextFixVm({
    required this.status,
    this.fixKey = '',
    this.source = '',
    this.meaningEn = '',
    this.meaningAr = '',
    this.stepsEn = '',
    this.stepsAr = '',
    this.moreLocalFixes = false,
    this.triedLabelsAr = '',
    this.triedLabelsEn = '',
  });

  const FaultNextFixVm.none() : this(status: 'none');

  /// `searching`, `found`, `no_fix`, `offline`, `unsupported`, `exhausted`, or `none` when the host said nothing.
  final String status;

  final String fixKey;

  /// `web` or `db`. Empty when there is no fix.
  final String source;

  final String meaningEn;
  final String meaningAr;
  final String stepsEn;
  final String stepsAr;

  /// True when the host still has a maker-table fix the user has not tried. Then the web is not asked.
  final bool moreLocalFixes;

  /// What the user reads for the fixes already tried, one per line, in the order they were tried.
  ///
  /// The host builds these from the fix's own name and its step number. The keys themselves are never
  /// shown: a key is a vendor reference with pipes in it, and a person must not have to read that.
  final String triedLabelsAr;
  final String triedLabelsEn;

  bool get isSearching => status == 'searching';
  bool get isFound => status == 'found';
  bool get isOffline => status == 'offline';

  /// Every fix, the web one included, was offered and the user said none worked. Not "no fix found".
  bool get isExhausted => status == 'exhausted';
  bool get isNoFix => status == 'no_fix' || status == 'unsupported';

  /// A web fix is unconfirmed by definition: it was read off a page, not from the maker's own table.
  bool get isUnconfirmed => source == 'web';

  String meaning(String languageCode) => languageCode == 'ar' ? meaningAr : meaningEn;

  List<String> steps(String languageCode) {
    final raw = languageCode == 'ar' ? stepsAr : stepsEn;
    return raw
        .split('\n')
        .map((e) => e.trim())
        .where((e) => e.isNotEmpty)
        .toList(growable: false);
  }

  List<String> triedLabels(String languageCode) {
    final raw = languageCode == 'ar' ? triedLabelsAr : triedLabelsEn;
    return raw
        .split('\n')
        .map((e) => e.trim())
        .where((e) => e.isNotEmpty)
        .toList(growable: false);
  }

  factory FaultNextFixVm.fromMap(Map<dynamic, dynamic>? map) {
    if (map == null) return const FaultNextFixVm.none();
    String s(String key) => (map[key] as String?)?.trim() ?? '';
    return FaultNextFixVm(
      status: s('status').isEmpty ? 'none' : s('status'),
      fixKey: s('fixKey'),
      source: s('source'),
      meaningEn: s('meaningEn'),
      meaningAr: s('meaningAr'),
      stepsEn: s('stepsEn'),
      stepsAr: s('stepsAr'),
      moreLocalFixes: map['moreLocalFixes'] == true,
      triedLabelsAr: s('triedLabelsAr'),
      triedLabelsEn: s('triedLabelsEn'),
    );
  }
}
