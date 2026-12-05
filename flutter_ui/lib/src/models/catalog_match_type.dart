/// The stored catalog source as the one match type the UI shows.
///
/// A stored source is a claim about how a model was matched, so each value maps on its own and nothing is inferred
/// from a word inside a name: `PAPER_FALLBACK` is not a catalog fallback, and a source this build has never heard of
/// is not a match of some kind. [_knownCatalogSources] is every value the app writes to `catalogSource`; anything
/// else, including blank and an older spelling, reads `unresolved`.
///
/// The native bridge translates the same values by the same rule in
/// `app/src/main/java/com/mtolba/printerhubpro/flutter/CatalogMatchType.kt`. The two lists must stay identical.
const Map<String, String> _knownCatalogSources = {
  'UNRESOLVED': 'unresolved', // PrinterDevice default, CatalogClaimMerge, StaleCatalogClaims
  'EXACT_MODEL': 'exact_model', // OnlinePrinterIdentityResolver 90+, applyLocalCatalogEntry
  'FAMILY_MATCH': 'family_match', // OnlinePrinterIdentityResolver 78+
  'VENDOR_CLASS_MATCH': 'vendor_class_match', // OnlinePrinterIdentityResolver 62+
  'GENERIC_FALLBACK': 'generic_fallback', // OnlinePrinterIdentityResolver below 62
  'FALLBACK': 'generic_fallback', // PrinterRepository enrich, when the stored source is blank
};

String catalogMatchTypeOf(String? catalogSource) =>
    _knownCatalogSources[catalogSource?.trim().toUpperCase() ?? ''] ?? 'unresolved';
