/// Which catalog this phone is matching against, and the lines that follow
/// from it. Facts and decisions only: no Flutter, no channel, no words.
///
/// The host answers `getCatalogInfo` with facts and nulls (catalog-info
/// contract). Every sentence lives in the arb files and every number here is
/// read from that payload: nothing in this file invents a count, a date or a
/// hash, and a line whose own placeholder the host left empty is dropped
/// rather than shown with a hole in it.
library;

import 'numeral_style.dart';

/// Which catalog answers lookups right now (contract field `inUse`).
enum CatalogInUse {
  /// A downloaded catalog is on disk and answers.
  installed,

  /// No download; the index shipped in the app answers, names only.
  bundled,

  /// Nothing usable on the device.
  none,

  /// A value this build does not know. Nothing is said about it.
  unknown,
}

CatalogInUse catalogInUseOf(Object? raw) => switch (raw?.toString()) {
      'installed' => CatalogInUse.installed,
      'bundled' => CatalogInUse.bundled,
      'none' => CatalogInUse.none,
      _ => CatalogInUse.unknown,
    };

/// The last catalog check the host reported.
class CatalogAttempt {
  const CatalogAttempt({this.outcome = '', this.at, this.retryInDays});

  /// `ok` or `failed`, as the host reported it. Empty when it said neither.
  final String outcome;

  /// When the check ran, in UTC. Null when the host sent nothing parseable.
  final DateTime? at;

  /// Whole days until the next attempt is allowed. Null when the check
  /// succeeded, and null when the host sent nothing.
  final int? retryInDays;

  bool get failed => outcome == 'failed';

  factory CatalogAttempt.fromMap(Object? raw) {
    if (raw is! Map) return const CatalogAttempt();
    return CatalogAttempt(
      outcome: raw['outcome']?.toString() ?? '',
      at: _utc(raw['at']),
      retryInDays: _int(raw['retryInDays']),
    );
  }
}

/// One `getCatalogInfo` answer.
class CatalogInfoVm {
  const CatalogInfoVm({
    this.inUse = CatalogInUse.unknown,
    this.identities,
    this.bundledIdentities,
    this.zipSha256,
    this.sha256Short,
    this.fetchedAt,
    this.lastAttempt,
  });

  final CatalogInUse inUse;

  /// How many models the catalog in use can match. Null when there is none.
  final int? identities;

  /// How many models the index shipped with the app carries.
  final int? bundledIdentities;

  /// The installed zip's own sha256. Diagnostics only, never the main line.
  final String? zipSha256;

  /// First 8 characters of [zipSha256]. Diagnostics only.
  final String? sha256Short;

  /// When the installed catalog landed, in UTC.
  final DateTime? fetchedAt;

  final CatalogAttempt? lastAttempt;

  factory CatalogInfoVm.fromMap(Map<dynamic, dynamic>? map) {
    if (map == null) return const CatalogInfoVm();
    final attempt = map['lastAttempt'];
    return CatalogInfoVm(
      inUse: catalogInUseOf(map['inUse']),
      identities: _int(map['identities']),
      bundledIdentities: _int(map['bundledIdentities']),
      zipSha256: _text(map['zipSha256']),
      sha256Short: _text(map['sha256Short']),
      fetchedAt: _utc(map['fetchedAt']),
      lastAttempt: attempt is Map ? CatalogAttempt.fromMap(attempt) : null,
    );
  }
}

/// Arb keys the card can be asked to show. Named here so the decision below
/// and the widget cannot drift apart.
const String kCatalogProvenanceInstalled = 'catalogProvenanceInstalled';
const String kCatalogProvenanceBundled = 'catalogProvenanceBundled';
const String kCatalogUpdateFailedInstalled = 'catalogUpdateFailedInstalled';
const String kCatalogUpdateFailedBundled = 'catalogUpdateFailedBundled';
const String kCatalogRetryTomorrow = 'catalogRetryTomorrow';
const String kCatalogRetryOnDate = 'catalogRetryOnDate';

/// The lines one payload calls for. [isEmpty] means "say nothing": no count,
/// an unknown catalog, or a sentence whose own placeholder the host left empty.
class CatalogProvenance {
  const CatalogProvenance({
    this.provenanceKey = '',
    this.failureKey = '',
    this.retryKey = '',
    this.count,
    this.installedAt,
    this.retryDate,
  });

  /// The line naming the catalog in use and how many models it holds.
  final String provenanceKey;

  /// The failure sentence, or empty when the last attempt did not fail.
  final String failureKey;

  /// The retry line, or empty when there is nothing to retry or nothing to
  /// promise. It is additional: it never appears without [failureKey].
  final String retryKey;

  /// The count for the sentences, always from the payload.
  final int? count;

  /// The day the copy in use landed, in local time.
  final DateTime? installedAt;

  /// The day the next attempt falls on, in local time. Computed when the line
  /// is built, never cached.
  final DateTime? retryDate;

  bool get isEmpty => provenanceKey.isEmpty;
}

/// Which lines to show, per the contract's when-to-show table.
///
/// [now] is read at build time so a retry date is "today plus the days the
/// host reported" as of now: an app left open past midnight must not keep
/// saying "tomorrow" about a day that is now today.
CatalogProvenance catalogProvenanceOf(CatalogInfoVm info, {required DateTime now}) {
  final count = switch (info.inUse) {
    CatalogInUse.installed => info.identities,
    CatalogInUse.bundled => info.bundledIdentities,
    CatalogInUse.none || CatalogInUse.unknown => null,
  };
  // No count, no sentence: `inUse: none` has none by contract, and a count the
  // host did not send is not one this file is allowed to make up.
  if (count == null) return const CatalogProvenance();

  final installedAt = info.fetchedAt?.toLocal();
  final String provenanceKey;
  final String failureKey;
  switch (info.inUse) {
    case CatalogInUse.installed:
      // Both sentences name the day the copy landed. Without it there is no
      // sentence, because a blank where a date belongs reads as a fault.
      if (installedAt == null) return const CatalogProvenance();
      provenanceKey = kCatalogProvenanceInstalled;
      failureKey = kCatalogUpdateFailedInstalled;
      break;
    case CatalogInUse.bundled:
      provenanceKey = kCatalogProvenanceBundled;
      failureKey = kCatalogUpdateFailedBundled;
      break;
    case CatalogInUse.none:
    case CatalogInUse.unknown:
      return const CatalogProvenance();
  }

  final attempt = info.lastAttempt;
  final failed = attempt != null && attempt.failed;
  var retryKey = '';
  DateTime? retryDate;
  if (failed) {
    final days = attempt.retryInDays;
    if (days == 1) {
      // The common first-failure case: relative wording, no number to agree
      // with a noun, so it stays grammatical in both languages.
      retryKey = kCatalogRetryTomorrow;
    } else if (days != null && days >= 2) {
      retryKey = kCatalogRetryOnDate;
      // A date-only shift: DateTime normalises the overflow and stays at
      // local midnight, so a daylight-saving change cannot move the day.
      retryDate = DateTime(now.year, now.month, now.day + days);
    }
  }

  return CatalogProvenance(
    provenanceKey: provenanceKey,
    failureKey: failed ? failureKey : '',
    retryKey: retryKey,
    count: count,
    installedAt: installedAt,
    retryDate: retryDate,
  );
}

const List<String> _monthsEn = <String>[
  'Jan', 'Feb', 'Mar', 'Apr', 'May', 'Jun',
  'Jul', 'Aug', 'Sep', 'Oct', 'Nov', 'Dec',
];

const List<String> _monthsAr = <String>[
  'يناير', 'فبراير', 'مارس', 'أبريل', 'مايو', 'يونيو',
  'يوليو', 'أغسطس', 'سبتمبر', 'أكتوبر', 'نوفمبر', 'ديسمبر',
];

/// `6 Dec 2025` / `6 ديسمبر 2025`, in the reader's language, Western digits.
String formatCatalogDate(DateTime local, {required bool arabic}) {
  final months = arabic ? _monthsAr : _monthsEn;
  final name = months[(local.month - 1).clamp(0, 11)];
  return '${local.day} $name ${local.year}';
}

/// `6,002`: grouped, Western digits in both languages, as the rest of the app
/// does (spec 50.72).
String formatCatalogCount(int count) => formatCount(count, NumeralStyle.western);

int? _int(Object? raw) {
  if (raw is int) return raw;
  if (raw is num) return raw.toInt();
  if (raw is String) return int.tryParse(raw.trim());
  return null;
}

DateTime? _utc(Object? raw) {
  if (raw is! String) return null;
  return DateTime.tryParse(raw.trim());
}

String? _text(Object? raw) {
  final s = raw?.toString().trim() ?? '';
  return s.isEmpty ? null : s;
}
