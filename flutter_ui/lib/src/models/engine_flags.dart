/// Capability flags reported by the engine (`getEngineFlags`). Everything
/// defaults to false: an older host, or a failed call, never enables a feature.
class EngineFlags {
  const EngineFlags({
    this.securePrintPin = false,
    this.securePrintRequiresIpp = false,
    this.interruptedSendChoice = false,
    this.pagesPrintedKnown = false,
    this.resumeFromPageOnlyForPdf = false,
  });

  final bool securePrintPin;
  final bool securePrintRequiresIpp;
  final bool interruptedSendChoice;
  final bool pagesPrintedKnown;
  final bool resumeFromPageOnlyForPdf;

  factory EngineFlags.fromMap(Map<dynamic, dynamic>? map) {
    final raw = map?['flags'];
    if (map?['ok'] == false || raw is! Map) return const EngineFlags();
    bool f(String k) => raw[k] == true;
    return EngineFlags(
      securePrintPin: f('securePrintPin'),
      securePrintRequiresIpp: f('securePrintRequiresIpp'),
      interruptedSendChoice: f('interruptedSendChoice'),
      pagesPrintedKnown: f('pagesPrintedKnown'),
      resumeFromPageOnlyForPdf: f('resumeFromPageOnlyForPdf'),
    );
  }
}
