import '../models/queue_rows.dart';

/// 33.2: the one place a job duration becomes words.
///
/// A duration the app projects from elapsed time and a duration the printer reported are different
/// facts, and they must not read the same. The projected one says "about"; the measured one is the
/// plain number; and a duration whose confirmation level is unknown is not put on screen at all,
/// because choosing a form for it would claim a certainty nothing reported.
///
/// Every surface that shows a duration or a time remaining goes through [jobDurationText], so the
/// vocabulary cannot drift back into a bare countdown on one screen and a hedged one on another.
const Map<String, Map<String, String>> _jt = {
  'durationMeasured': {'ar': '{n} دقيقة', 'en': '{n} min'},
  'durationEstimated': {'ar': 'حوالي {n} دقيقة', 'en': 'about {n} min'},
};

/// A string from this file's own table, with `{placeholders}` filled in.
String jtText(String lang, String key, {Map<String, String> values = const {}}) {
  var text = _jt[key]![lang == 'en' ? 'en' : 'ar']!;
  values.forEach((name, value) {
    text = text.replaceAll('{$name}', value);
  });
  return text;
}

/// [ms] as a duration, phrased by [confidence].
///
/// Null when there is no duration to show, and null when the level is unknown: silence is the only
/// honest form for a number nothing vouched for. Minutes are rounded up, so a duration never reads
/// shorter than it is.
String? jobDurationText(String lang, int? ms, EstimateConfidence confidence) {
  if (ms == null || ms < 0) return null;
  final number = '${(ms / 60000).ceil()}';
  return switch (confidence) {
    EstimateConfidence.confirmed ||
    EstimateConfidence.reported =>
      jtText(lang, 'durationMeasured', values: {'n': number}),
    EstimateConfidence.estimated => jtText(lang, 'durationEstimated', values: {'n': number}),
    EstimateConfidence.unknown => null,
  };
}
