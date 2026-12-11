import 'package:flutter/widgets.dart' show Locale;
import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations_en.dart';
import 'package:tolbaprint_flutter_ui/src/models/discovery_coverage.dart';

/// What the coverage card says about the networks a sweep was on.
///
/// Three sentences, and each one exists for a reason a generic result gets wrong: a VPN sweep that
/// reads as a LAN sweep, a hotspot sweep where the person is standing next to the printer they
/// shared, and mobile data, where there is no local network at all. The words come from the l10n
/// lookup, so these cases read them from the English table rather than comparing against a copy.
void main() {
  final l = AppLocalizationsEn();

  DiscoveryCoverageVm coverage({
    required String kind,
    String? reason,
    String? reasonFamily,
    List<DiscoveryCoverageRange> ranges = const [],
    String? sweptPrefix,
    int? sweptHosts,
  }) {
    return DiscoveryCoverageVm.fromMap({
      'kind': kind,
      if (reason != null) 'reason': reason,
      if (reasonFamily != null) 'reasonFamily': reasonFamily,
      if (sweptPrefix != null) 'sweptPrefix': sweptPrefix,
      if (sweptHosts != null) 'sweptHosts': sweptHosts,
      if (ranges.isNotEmpty)
        'ranges': [
          for (final r in ranges)
            {
              'sweptPrefix': r.sweptPrefix,
              'transport': r.transport,
              'source': r.source,
            }
        ],
    })!;
  }

  test('an IPv6-only network is not told to check that it is on a network', () {
    // The engine sends this reason when no interface has an IPv4 address at all. The old wording
    // told the person to check that the device is on a network, which they are.
    final text = DiscoveryCoverageText.of(
      lookupAppLocalizations(const Locale('en')),
      DiscoveryCoverageVm.fromMap(const {
        'kind': 'none',
        'reason': 'activeInterfaceIsIpv6Only',
        'reasonFamily': 'unavailable',
      })!,
    );
    expect(text.title, contains('IPv4'));
    expect(text.message, contains('IPv4'));
    expect(text.message, isNot(contains('Check that the device is on a network')));
  });

  test('mobile data says there is no local network, not that a range was refused', () {
    final text = DiscoveryCoverageText.of(
      l,
      coverage(kind: 'none', reason: 'mobileData', reasonFamily: 'refused'),
    );
    expect(text.title, l.discoveryCovMobileDataTitle);
    expect(text.message, l.discoveryCovMobileDataBody);
    expect(text.message, isNot(contains('range')));
  });

  test('a sweep that only covered the VPN says so', () {
    final text = DiscoveryCoverageText.of(
      l,
      coverage(
        kind: 'full',
        sweptPrefix: '10.8.0.1-254',
        sweptHosts: 254,
        ranges: [
          const DiscoveryCoverageRange(sweptPrefix: '10.8.0.1-254', transport: 'vpn'),
        ],
      ),
    );
    expect(text.message, contains(l.discoveryCovVpnOnlySuffix));
    expect(text.message, isNot(contains(l.discoveryCovHotspotSuffix)));
  });

  test('a sweep that covered the phone hotspot says so', () {
    final text = DiscoveryCoverageText.of(
      l,
      coverage(
        kind: 'full',
        sweptPrefix: '192.168.43.1-254',
        sweptHosts: 254,
        ranges: [
          const DiscoveryCoverageRange(sweptPrefix: '192.168.43.1-254', transport: 'tethered'),
        ],
      ),
    );
    expect(text.message, contains(l.discoveryCovHotspotSuffix));
    expect(text.message, isNot(contains(l.discoveryCovVpnOnlySuffix)));
  });

  test('a LAN sweep with a VPN swept beside it is not called a VPN-only sweep', () {
    final text = DiscoveryCoverageText.of(
      l,
      coverage(
        kind: 'full',
        sweptPrefix: '10.0.2.1-254 · 10.8.0.1-254',
        sweptHosts: 508,
        ranges: [
          const DiscoveryCoverageRange(sweptPrefix: '10.0.2.1-254', transport: 'wifi'),
          const DiscoveryCoverageRange(sweptPrefix: '10.8.0.1-254', transport: 'vpn'),
        ],
      ),
    );
    expect(text.message, isNot(contains(l.discoveryCovVpnOnlySuffix)));
    expect(text.message, isNot(contains(l.discoveryCovHotspotSuffix)));
    expect(text.message, contains('10.0.2.1-254'));
    expect(text.message, contains('10.8.0.1-254'));
  });

  test('an interface the platform did not type claims neither sentence', () {
    final text = DiscoveryCoverageText.of(
      l,
      coverage(
        kind: 'full',
        sweptPrefix: '192.168.43.1-254',
        sweptHosts: 254,
        ranges: [
          const DiscoveryCoverageRange(sweptPrefix: '192.168.43.1-254', transport: 'unknown'),
        ],
      ),
    );
    expect(text.message, isNot(contains(l.discoveryCovHotspotSuffix)));
    expect(text.message, isNot(contains(l.discoveryCovVpnOnlySuffix)));
  });
}
