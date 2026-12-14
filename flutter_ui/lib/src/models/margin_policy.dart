/// Spec 34.26: the margin a job can honestly carry, as the host reported it.
///
/// Every value here is the host's. Nothing in this file clamps, rounds or re-derives the limit:
/// the sentence the screen shows and the clamp that will actually be applied come from the same
/// MarginPolicy code on the host, which is the only reason a user can trust either. If this file
/// ever needs a rule of its own to explain what the host does, that rule belongs on the host.
class MarginFactsVm {
  const MarginFactsVm({
    required this.path,
    required this.canCarry,
    required this.limitSource,
    required this.noteAr,
    required this.noteEn,
    required this.absentCollapsesToZero,
    this.printerMinMarginMm,
    this.requestedMm,
    this.appliedMm,
    this.clamped = false,
  });

  /// IPP, ANDROID_PRINT_ATTRIBUTES or BYTES_ONLY, named by the host.
  final String path;

  /// False on a path that carries no print attributes at all (RAW, LPD, USB, Bluetooth). The screen
  /// then offers no control and says why, rather than showing a field nothing would apply.
  final bool canCarry;

  /// PRINTER_ADVERTISED, APP_CHOSEN or PATH_CANNOT_CARRY. Where the LIMIT came from, never who chose
  /// the value: the user always chooses the margin, and this says what constrained it.
  final String limitSource;

  /// The host's own sentence for this path, or for this clamp, in both languages. The screen picks by
  /// locale: translating it here would be a second copy of the rule that could drift from the first.
  /// Empty when nothing needs saying.
  final String noteAr;
  final String noteEn;

  /// True on the framework path, where PrintAttributes cannot express "unset". Carried because the
  /// host answers it and other callers may need it; the print flow this screen builds is
  /// DIRECT_BACKEND, so a job from here never prints on that path and this screen draws nothing from it.
  final bool absentCollapsesToZero;

  /// The smallest margin the printer advertised it can print. Null means it advertised none, so
  /// nothing constrains the value beyond the app's own bounds.
  final int? printerMinMarginMm;

  /// The number the user asked for, and the number that will print. Both are kept because a user who
  /// asked for 2 mm and will get 5 mm needs to see both, not one number that looks like their choice.
  final int? requestedMm;
  final int? appliedMm;
  final bool clamped;

  /// A number the host sent as a number, or null. A string, a bool or a blank is not silently turned
  /// into 0: an unreadable margin is unknown, and unknown is never a value.
  static int? _int(Object? value) => value is num ? value.toInt() : null;

  factory MarginFactsVm.fromMap(Map<dynamic, dynamic> map) => MarginFactsVm(
        path: map['path']?.toString() ?? '',
        canCarry: map['canCarry'] == true,
        limitSource: map['limitSource']?.toString() ?? '',
        noteAr: map['noteAr']?.toString() ?? '',
        noteEn: map['noteEn']?.toString() ?? '',
        absentCollapsesToZero: map['absentCollapsesToZero'] == true,
        printerMinMarginMm: _int(map['printerMinMarginMm']),
        requestedMm: _int(map['requestedMm']),
        appliedMm: _int(map['appliedMm']),
        clamped: map['clamped'] == true,
      );

  /// Both numbers are known and they differ: the screen states what was asked and what will happen.
  bool get showsClamp => clamped && requestedMm != null && appliedMm != null;

  /// The host's sentence in the language the screen is showing. A language the host left empty says
  /// nothing rather than borrowing the other language's words.
  String noteIn(String lang) => lang == 'en' ? noteEn : noteAr;
}

/// Spec 34.26: the margin argument for a bridge call.
///
/// The key is ALWAYS present, and null means "no margin asked". The host reads an absent key as
/// "keep the job's current value", so omitting the key would make clearing a margin impossible;
/// null is the clear. It is never 0 unless the user typed 0: absent is not zero, and a real zero is
/// a request for edge-to-edge that a printer may refuse.
Map<String, dynamic> withMarginArg(Map<String, dynamic> args, int? marginMm) {
  args['marginMillimetres'] = marginMm;
  return args;
}

/// Spec 34.26: the margin the draft holds, or null when the user asked for none.
///
/// A draft value that is not a number is not read as 0: it is "not asked", because a margin nobody
/// chose must never travel as a request for edge-to-edge.
int? draftMarginMm(Map<String, dynamic> draft) {
  final raw = draft['marginMillimetres'];
  if (raw is num) return raw.toInt();
  if (raw is String) {
    final text = raw.trim();
    if (text.isEmpty) return null;
    return int.tryParse(text);
  }
  return null;
}
