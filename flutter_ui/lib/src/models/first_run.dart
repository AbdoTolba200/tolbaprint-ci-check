import '../navigation/app_destinations.dart';

/// Where the app goes when onboarding ends (spec 50.63: a new user reaches
/// the first printed job without opening settings or reading an explanation).
///
/// * A document already waiting (shared in) goes to its preview.
/// * No printer known yet goes straight to discovery, the first real step.
/// * Otherwise the dashboard, where the user's printers already are.
AppSection sectionAfterOnboarding({required bool hasSource, required bool hasPrinter}) {
  if (hasSource) return AppSection.preview;
  if (!hasPrinter) return AppSection.discovery;
  return AppSection.dashboard;
}
