import 'package:flutter_test/flutter_test.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations_ar.dart';
import 'package:tolbaprint_flutter_ui/l10n/app_localizations_en.dart';
import 'package:tolbaprint_flutter_ui/src/navigation/app_destinations.dart';

/// Destination mapping tests (A2): the bottom-nav "الوظائف" tab must open the
/// jobs list (AppSection.jobHistory). The live monitor (AppSection.liveJob)
/// is intentionally NOT a destination — job cards route to it.
void main() {
  final ar = AppLocalizationsAr();
  final en = AppLocalizationsEn();

  group('AppDestination.defaultSet', () {
    test('primary tabs', () {
      final primary = AppDestination.defaultSet.where((d) => d.group == 'main').toList();
      expect(primary.length, 5);
      expect(primary.map((d) => d.section),
          [AppSection.dashboard, AppSection.discoveryResults, AppSection.jobHistory, AppSection.printSource, AppSection.settings]);
    });

    test('jobs tab opens the jobs list (A2 fix)', () {
      final primary = AppDestination.defaultSet.where((d) => d.group == 'main').toList();
      expect(primary[2].section, AppSection.jobHistory);
      expect(primary[2].section, isNot(AppSection.liveJob));
    });

    test('no duplicate sections in the destination set', () {
      final sections = AppDestination.defaultSet.map((d) => d.section).toList();
      expect(sections.toSet().length, sections.length);
    });

    test('every section except liveJob, jobDetails, the key-gated question screen and the share card is reachable', () {
      final destinationSections = AppDestination.defaultSet.map((d) => d.section).toSet();
      final expected = AppSection.values
          // shareConfirm opens from the host's share event, not from a tab.
          .where((s) =>
              s != AppSection.liveJob &&
              // jobDetails opens from a job card, like the live monitor.
              s != AppSection.jobDetails &&
              s != AppSection.aiAssistant &&
              s != AppSection.shareConfirm)
          .toSet();
      expect(destinationSections, expected);
    });

    test('the question screen is not a navigation destination (opened from Settings, key-gated)', () {
      expect(AppDestination.defaultSet.any((d) => d.section == AppSection.aiAssistant), isFalse);
    });
  });

  group('destinationLabel', () {
    test('localizes every destination in Arabic and English', () {
      for (final destination in AppDestination.defaultSet) {
        expect(destinationLabel(ar, destination), isNotEmpty, reason: 'ar label for ${destination.section}');
        expect(destinationLabel(en, destination), isNotEmpty, reason: 'en label for ${destination.section}');
      }
    });

    test('jobs label differs per locale', () {
      final jobs = AppDestination.defaultSet.firstWhere((d) => d.section == AppSection.jobHistory);
      expect(destinationLabel(ar, jobs), 'الوظائف');
      expect(destinationLabel(en, jobs), 'Jobs');
    });
  });
}
