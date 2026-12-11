import 'package:flutter/material.dart';

import '../../l10n/app_localizations.dart';
import '../widgets/banner.dart';
import '../widgets/bidi_text.dart';

/// One range a sweep covered, as the host listed it.
///
/// A phone on more than one network sweeps one range per network, and the host
/// sends them all. Dart words them; it does not build, merge or reformat them.
class DiscoveryCoverageRange {
  const DiscoveryCoverageRange({
    required this.sweptPrefix,
    this.source,
    this.narrowed = false,
    this.interfaceName,
    this.interfaceNetwork,
    this.transport,
  });

  /// The range actually probed, as the host wrote it. Never reformatted.
  final String sweptPrefix;

  /// `override`, `stored` or `derived`.
  final String? source;

  /// The range covers part of its interface's network.
  final bool narrowed;

  final String? interfaceName;
  final String? interfaceNetwork;

  /// `wifi`, `ethernet`, `cellular`, `vpn`, `tethered` or `unknown`: what kind of network this
  /// range came from, as the engine labelled it. Null when the range is the user's own.
  final String? transport;

  /// Every range the host listed. Empty when it sent none, which is not the
  /// same as a sweep of nothing: the single-range fields still describe it.
  static List<DiscoveryCoverageRange> list(Object? raw) {
    if (raw is! List) return const <DiscoveryCoverageRange>[];
    return <DiscoveryCoverageRange>[
      for (final e in raw)
        if (e is Map && DiscoveryCoverageVm._text(e['sweptPrefix']) != null)
          DiscoveryCoverageRange(
            sweptPrefix: DiscoveryCoverageVm._text(e['sweptPrefix'])!,
            source: DiscoveryCoverageVm._text(e['source'])?.toLowerCase(),
            narrowed: e['narrowed'] == true,
            interfaceName: DiscoveryCoverageVm._text(e['interfaceName']),
            interfaceNetwork: DiscoveryCoverageVm._text(e['interfaceNetwork']),
            transport: DiscoveryCoverageVm._text(e['transport'])?.toLowerCase(),
          ),
    ];
  }
}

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
    this.ranges = const <DiscoveryCoverageRange>[],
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

  /// Every range the sweep covered, in the order the host listed them. Empty
  /// for a host that predates the list; [sweptPrefix] then describes the sweep.
  final List<DiscoveryCoverageRange> ranges;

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
      ranges: DiscoveryCoverageRange.list(raw['ranges']),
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
    // Several ranges are several networks the phone is on. Naming only the first would be wrong
    // about where the app looked, so every range the host listed is named. One range reads exactly
    // as it did before.
    final several = c.ranges.length > 1
        ? c.ranges.map((r) => isolateValue(r.sweptPrefix)).join(' · ')
        : null;
    final swept = [
      if (hosts != null) l.discoveryCovHosts('$hosts'),
      if (several != null)
        l.discoveryCovRange(several)
      else if (range != null)
        l.discoveryCovRange(isolateValue(range)),
    ].join(l.discoveryCovJoin);
    // Whose range it was is only sayable when the ranges agree: three networks, one of them the
    // user's saved prefix, is not "derived from the network". Disagreement claims nothing.
    final sources = c.ranges.map((r) => r.source).whereType<String>().toSet();
    final sourceKey = sources.length == 1
        ? sources.first
        : (c.ranges.length > 1 ? null : c.source);
    final sourceLine = switch (sourceKey) {
      'override' => l.discoveryCovSrcOverride,
      'stored' => l.discoveryCovSrcStored,
      'derived' => l.discoveryCovSrcDerived,
      _ => null,
    };
    // Mobile data is not a refused range and not a device fault: there is no local network to
    // search. It gets its own sentence rather than the "range was refused" one, which would tell
    // the person to correct a range they never typed.
    // A network that hands out no IPv4 address at all is a network the phone is on, and the sweep
    // cannot use it. Its own sentence: the "no attempt was made" one tells the person to check that
    // they are on a network they are already on.
    if (c.kind == 'none' && c.reason == 'activeInterfaceIsIpv6Only') {
      return DiscoveryCoverageText(
        title: l.discoveryCovIpv6OnlyTitle,
        message: l.discoveryCovIpv6OnlyBody,
      );
    }
    if (c.kind == 'none' && c.reason == 'mobileData') {
      return DiscoveryCoverageText(
        title: l.discoveryCovMobileDataTitle,
        message: l.discoveryCovMobileDataBody,
      );
    }
    // What the swept networks were, said only when the ranges themselves say it. The VPN sentence
    // exists because a normal result for a tunnel reads as a result for the LAN; the hotspot one
    // because the person is standing next to the printer they just shared. When the platform did
    // not say what an interface is, its transport is unknown and neither sentence is claimed.
    final extra = <String>[
      if (c.ranges.isNotEmpty && c.ranges.every((r) => r.transport == 'vpn'))
        l.discoveryCovVpnOnlySuffix,
      if (c.ranges.any((r) => r.transport == 'tethered')) l.discoveryCovHotspotSuffix,
    ];
    switch (c.treatment) {
      case DiscoveryEmptyTreatment.swept:
        return DiscoveryCoverageText(
          title: l.discoveryCovSweptTitle,
          message: [
            swept.isEmpty ? l.discoveryCovSweptBodyBare : l.discoveryCovSweptBody(swept),
            ...extra,
          ].join(' '),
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
          message: [
            lead,
            if (c.truncated) l.discoveryCovPartialTimeout,
            l.discoveryCovPartialRest,
            ...extra,
          ].join(' '),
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
