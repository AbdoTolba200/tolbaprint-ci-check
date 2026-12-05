import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../widgets/banner.dart';
import '../widgets/bidi_text.dart';

/// What the last sweep actually covered, as the host reported it (spec 50.x,
/// discovery empty states).
///
/// The host classifies everything: [kind], [reasonFamily] and the numbers.
/// Dart does not compute a count, rebuild a CIDR, or map reason codes to
/// families. When the host sends no `coverage`, there is no sweep to describe
/// and the screen keeps its old wording.
class DiscoveryCoverageVm {
  const DiscoveryCoverageVm({
    required this.kind,
    this.sweptPrefix,
    this.sweptHosts,
    this.networkPrefixLength,
    this.source,
    this.truncated = false,
    this.reason,
    this.reasonFamily,
  });

  /// `full`, `partial` or `none`.
  final String kind;

  /// The range actually probed, as the host wrote it (for example
  /// "10.0.2.1-254"). It is a range, not CIDR, and is never reformatted.
  final String? sweptPrefix;

  /// How many addresses were probed. Present for full and partial.
  final int? sweptHosts;

  /// The prefix length of the wider network ("/16"). Only for partial. There is
  /// no network address, so none is shown.
  final int? networkPrefixLength;

  /// `override`, `stored` or `derived`.
  final String? source;

  /// The deadline cut the sweep short.
  final bool truncated;

  /// Only when [kind] is `none`. Never decides the treatment.
  final String? reason;

  /// `unavailable` or `refused`, present whenever [kind] is `none`.
  final String? reasonFamily;

  static String? _text(Object? v) {
    final t = v?.toString().trim() ?? '';
    return t.isEmpty ? null : t;
  }

  /// Null when the host sent no coverage, or a kind this app does not know:
  /// in both cases nothing is claimed about the sweep.
  static DiscoveryCoverageVm? fromMap(Object? raw) {
    if (raw is! Map) return null;
    final kind = _text(raw['kind'])?.toLowerCase();
    if (kind != 'full' && kind != 'partial' && kind != 'none') return null;
    int? whole(Object? v) => v is num ? v.toInt() : null;
    return DiscoveryCoverageVm(
      kind: kind!,
      sweptPrefix: _text(raw['sweptPrefix']),
      sweptHosts: whole(raw['sweptHosts']),
      networkPrefixLength: whole(raw['networkPrefixLength']),
      source: _text(raw['source'])?.toLowerCase(),
      truncated: raw['truncated'] == true,
      reason: _text(raw['reason']),
      reasonFamily: _text(raw['reasonFamily'])?.toLowerCase(),
    );
  }

  /// How the empty result is shown. An unrecognised or absent family is
  /// `unavailable`: "no attempt was made", true for either family.
  DiscoveryEmptyTreatment get treatment {
    if (kind == 'none') {
      return reasonFamily == 'refused'
          ? DiscoveryEmptyTreatment.refused
          : DiscoveryEmptyTreatment.unavailable;
    }
    if (kind == 'partial' || truncated) return DiscoveryEmptyTreatment.partial;
    return DiscoveryEmptyTreatment.swept;
  }
}

enum DiscoveryEmptyTreatment { swept, partial, unavailable, refused }

/// The wording for each treatment, read from the generated l10n lookup.
/// Numbers and ranges come from [c] only and go in as placeholders.
class DiscoveryCoverageText {
  const DiscoveryCoverageText({required this.title, required this.message, this.source});
  final String title;
  final String message;

  /// A separate line about whose range it was. Null when the host did not say.
  final String? source;

  static DiscoveryCoverageText of(AppLocalizations l, DiscoveryCoverageVm c) {
    final range = c.sweptPrefix;
    final hosts = c.sweptHosts;
    final swept = [
      if (hosts != null) l.discoveryCovHosts('$hosts'),
      if (range != null) l.discoveryCovRange(isolateValue(range)),
    ].join(l.discoveryCovJoin);
    final sourceLine = switch (c.source) {
      'override' => l.discoveryCovSrcOverride,
      'stored' => l.discoveryCovSrcStored,
      'derived' => l.discoveryCovSrcDerived,
      _ => null,
    };
    switch (c.treatment) {
      case DiscoveryEmptyTreatment.swept:
        return DiscoveryCoverageText(
          title: l.discoveryCovSweptTitle,
          message: swept.isEmpty ? l.discoveryCovSweptBodyBare : l.discoveryCovSweptBody(swept),
          source: sourceLine,
        );
      case DiscoveryEmptyTreatment.partial:
        final lead = swept.isEmpty
            ? l.discoveryCovPartialUnreported
            : (c.networkPrefixLength == null
                ? l.discoveryCovPartialOnly(swept)
                : l.discoveryCovPartialOnlyOf(swept, '${c.networkPrefixLength}'));
        return DiscoveryCoverageText(
          title: l.discoveryCovPartialTitle,
          message: [lead, if (c.truncated) l.discoveryCovPartialTimeout, l.discoveryCovPartialRest].join(' '),
          source: sourceLine,
        );
      case DiscoveryEmptyTreatment.unavailable:
        return DiscoveryCoverageText(title: l.discoveryCovUnavailTitle, message: l.discoveryCovUnavailBody);
      case DiscoveryEmptyTreatment.refused:
        return DiscoveryCoverageText(
          title: l.discoveryCovRefusedTitle,
          message: range == null ? l.discoveryCovRefusedBodyBare : l.discoveryCovRefusedBody(isolateValue(range)),
          source: sourceLine,
        );
    }
  }
}

/// Each treatment has its own icon and banner colour, so the four read as
/// different facts at a glance, not only in the words.
IconData discoveryTreatmentIcon(DiscoveryEmptyTreatment t) => switch (t) {
      DiscoveryEmptyTreatment.swept => Icons.print_disabled_rounded,
      DiscoveryEmptyTreatment.partial => Icons.radar_rounded,
      DiscoveryEmptyTreatment.unavailable => Icons.wifi_off_rounded,
      DiscoveryEmptyTreatment.refused => Icons.block_rounded,
    };

InlineBannerVariant discoveryTreatmentVariant(DiscoveryEmptyTreatment t) => switch (t) {
      DiscoveryEmptyTreatment.swept => InlineBannerVariant.info,
      DiscoveryEmptyTreatment.partial => InlineBannerVariant.warning,
      DiscoveryEmptyTreatment.unavailable => InlineBannerVariant.info,
      DiscoveryEmptyTreatment.refused => InlineBannerVariant.critical,
    };
