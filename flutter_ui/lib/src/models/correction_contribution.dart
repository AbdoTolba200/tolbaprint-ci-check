import 'dart:convert';

/// Spec 51.25: «يمكن مشاركة التصحيح مع قاعدة بيانات الموديلات بعد مراجعة، مع إخفاء أي بيانات تخص شبكة المستخدم» - a
/// correction can be shared with the model database after a review, with any data about the user's network hidden.
///
/// This file builds the contribution and does the hiding. It is an ALLOWLIST, not a blocklist: a field leaves only if
/// it is named in [kContributionKeptFields]. A blocklist would leak the first field nobody thought of - a new hostname
/// key, a subnet, a device serial - and this is another person's device data, so the safe direction is to send less.
///
/// What leaves is what makes a correction useful to the catalog: what the device was called, what the user corrected it
/// to, the confidence it was corrected at, and when. What stays: every network fact and every identifier that points
/// back at this user's device.
///
/// There is no upload here and no server to upload to. The contribution is prepared, shown, and handed off by the user.
library;

/// The only fields that may leave the device. Everything else is withheld, including anything added later.
const Set<String> kContributionKeptFields = <String>{
  'modelName',
  'kindLabel',
  'bandLabel',
  'confidence',
  'correctedAtMs',
};

/// A prepared contribution: exactly what would leave, and the names of what was withheld so the user can see it.
class CorrectionContribution {
  const CorrectionContribution({
    required this.payload,
    required this.withheldFields,
  });

  /// The map that would leave the device. Only allowlisted keys are ever present.
  final Map<String, Object?> payload;

  /// Every key of the source facts that is NOT in [payload], named so the review can show it.
  final List<String> withheldFields;

  bool get isEmpty => payload.isEmpty;

  /// The exact text handed off. Kept here so what the user reviews and what is handed off are the same bytes.
  String get json => const JsonEncoder.withIndent('  ').convert(payload);
}

/// Builds the contribution from the facts the app holds about one device.
///
/// The result is deterministic: same facts in, same payload out, keys sorted, so the review cannot show one thing and
/// hand off another.
CorrectionContribution buildCorrectionContribution(Map<String, Object?> facts) {
  final List<String> keys = facts.keys.map((k) => '$k').toList()..sort();
  final Map<String, Object?> kept = <String, Object?>{};
  final List<String> withheld = <String>[];
  for (final String key in keys) {
    if (kContributionKeptFields.contains(key)) {
      final Object? value = facts[key];
      // A field the app does not hold is not sent as an empty value: it simply does not leave.
      if (value != null && '$value'.trim().isNotEmpty) kept[key] = value;
    } else {
      withheld.add(key);
    }
  }
  return CorrectionContribution(payload: kept, withheldFields: withheld);
}
