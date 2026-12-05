package com.mtolba.printerhubpro.faults.web

/**
 * The first [WebFixProvider]: reads the vendor's own documentation page and takes the fix from it.
 *
 * The result can never be presented as a vendor-database fix. It is a [WebFixResult] whose confidence is fixed at
 * [WebFixResult.WEB_UNCONFIRMED], its steps are [WebFixStep] (a type no database record produces), and every step
 * carries the page it came from so the UI can link to it. Nothing here is applied: the provider only returns words.
 *
 * A lookup that does not land on an entry is reported as one of the "no fix found" statuses, never as an empty FOUND.
 * Steps that the page repeats (Brother prints one "No Paper" row per tray) are kept once.
 */
class VendorDocProvider(
    private val fetcher: DocFetcher,
    private val clock: () -> Long = System::currentTimeMillis
) : WebFixProvider {

    /** One follow-up page at most: the table points at the page that has the steps, and that page does not link further. */
    private val maxFollowUps = 2

    override suspend fun find(query: FaultQuery): WebFixResult {
        val candidates = VendorDocs.sourcesFor(query.vendor)
        if (candidates.isEmpty()) {
            return WebFixResult(
                WebFixStatus.VENDOR_UNSUPPORTED, emptyList(), SupportHandoff(query.vendor, null),
                "no documentation parser for this vendor"
            )
        }
        // A vendor can have more than one kind of source: Canon's inkjet table and its laser error-code list are
        // different documents with different parsers. The model family picks the source, and a family nobody has a
        // page for is unsupported rather than answered from a different machine's manual.
        val family = query.modelFamily.lowercase()
        val source = candidates.firstOrNull { family in it.byFamily || family in it.articleFamilies }
        if (source == null) {
            return WebFixResult(
                WebFixStatus.VENDOR_UNSUPPORTED, emptyList(), SupportHandoff(candidates.first().vendor, candidates.first().supportUrl),
                "no documentation page is known for ${query.modelFamily}"
            )
        }
        val handoff = SupportHandoff(source.vendor, source.supportUrl)
        source.articleParser?.let { parser -> return articleLookup(source, parser, query, handoff) }
        val tableParser = source.parser
            ?: return WebFixResult(WebFixStatus.VENDOR_UNSUPPORTED, emptyList(), handoff, "no documentation parser for this vendor")
        val url = source.byFamily.getValue(family)
        val html = fetcher.fetch(url)
            ?: return WebFixResult(WebFixStatus.DOC_UNREACHABLE, emptyList(), handoff, "page could not be fetched")
        val entries = tableParser.parse(html)
            ?: return WebFixResult(WebFixStatus.DOC_UNREACHABLE, emptyList(), handoff, "page is not the table this parser reads")
        val canonical = tableParser.canonicalKey(query.matchValue)
        val matched = if (canonical != null) {
            entries.filter { tableParser.canonicalKey(it.label) == canonical }
        } else {
            DocMatcher.match(entries, query.matchValue)
        }
        if (matched.isEmpty()) {
            return WebFixResult(WebFixStatus.DOC_FOUND_CODE_ABSENT, emptyList(), handoff, "the page does not list this fault")
        }

        val fetchedAt = clock()
        val steps = ArrayList<WebFixStep>()
        val seen = HashSet<String>()
        fun collect(from: List<DocEntry>, pageUrl: String, section: String?) {
            for (entry in from) {
                for (cause in entry.causes) {
                    val causeText = cause.cause?.takeIf { it.isNotBlank() }
                    for (step in cause.steps) {
                        if (step.isBlank() || HtmlText.norm(step).none { it.isLetterOrDigit() }) continue
                        if (!seen.add(HtmlText.norm(step) + "|" + HtmlText.norm(causeText ?: ""))) continue
                        steps += WebFixStep(step, causeText, pageUrl, section, fetchedAt, StepClassifier.kind(step))
                    }
                }
            }
        }
        collect(matched, url, source.section)

        val followUp = source.followUpParser
        if (followUp != null) {
            val hrefs = matched.flatMap { e -> e.causes.mapNotNull { it.followUpHref } }.distinct().take(maxFollowUps)
            for (href in hrefs) {
                val followUrl = Urls.resolve(url, href) ?: continue
                val followHtml = fetcher.fetch(followUrl) ?: continue
                val followEntries = followUp.parse(followHtml) ?: continue
                collect(followEntries, followUrl, null)
            }
        }

        if (steps.isEmpty()) {
            return WebFixResult(WebFixStatus.DOC_FOUND_NO_STEPS, emptyList(), handoff, "the page lists this fault but gives no step the user can take")
        }
        return WebFixResult(WebFixStatus.FOUND, steps, handoff, null)
    }

    /**
     * The path for a vendor that publishes one article per fault (Lexmark's HTML guide, Xerox's knowledge base).
     *
     * The fault key is matched against the registered article table exactly: a key that is not registered is reported
     * as no fix found, and an article that does not name this machine is refused rather than shown. Both are the
     * honest answer, and neither is a guess at a nearby article.
     */
    private suspend fun articleLookup(
        source: DocSource,
        parser: ArticleParser,
        query: FaultQuery,
        handoff: SupportHandoff
    ): WebFixResult {
        val ref = source.byKey[HtmlText.norm(query.matchValue)]
            ?: return WebFixResult(
                WebFixStatus.DOC_FOUND_CODE_ABSENT, emptyList(), handoff,
                "the vendor's articles have none for this fault"
            )
        val html = fetcher.fetch(ref.url)
            ?: return WebFixResult(WebFixStatus.DOC_UNREACHABLE, emptyList(), handoff, "page could not be fetched")
        val entries = parser.entries(html)
            ?: return WebFixResult(WebFixStatus.DOC_UNREACHABLE, emptyList(), handoff, "page is not the article this parser reads")
        val wanted = ref.section ?: query.matchValue
        val chosen = if (ref.section != null) {
            entries.filter { HtmlText.norm(it.label) == HtmlText.norm(wanted) }
        } else if (entries.size == 1) {
            entries
        } else {
            entries.filter { HtmlText.norm(it.label) == HtmlText.norm(wanted) }
        }
        if (chosen.isEmpty()) {
            return WebFixResult(
                WebFixStatus.DOC_FOUND_CODE_ABSENT, emptyList(), handoff,
                "the article does not carry this fault"
            )
        }
        val required = source.requiredProduct
        if (required != null) {
            val products = parser.products(html)
            if (products.none { HtmlText.norm(it).contains(HtmlText.norm(required)) }) {
                return WebFixResult(
                    WebFixStatus.DOC_FOUND_CODE_ABSENT, emptyList(), handoff,
                    "the vendor article does not list this model"
                )
            }
        }
        val fetchedAt = clock()
        val steps = ArrayList<WebFixStep>()
        val seen = HashSet<String>()
        for (entry in chosen) {
            for (cause in entry.causes) {
                for (line in cause.steps) {
                    if (line.isBlank() || HtmlText.norm(line).none { it.isLetterOrDigit() }) continue
                    if (!seen.add(HtmlText.norm(line))) continue
                    steps += WebFixStep(line, null, ref.url, entry.label.ifBlank { source.section }, fetchedAt, StepClassifier.kind(line))
                }
            }
        }
        if (steps.isEmpty()) {
            return WebFixResult(WebFixStatus.DOC_FOUND_NO_STEPS, emptyList(), handoff, "the article lists this fault but gives no step the user can take")
        }
        return WebFixResult(WebFixStatus.FOUND, steps, handoff, null)
    }

    companion object {
        /**
         * The provider the app runs: the real fetcher, and the real clock. Nothing else constructs a
         * fetcher, so this is the one place a page can be reached from, and it goes through
         * [HttpDocFetcher]'s https-only, public-address-only, capped and timed rules.
         */
        fun live(clock: () -> Long = System::currentTimeMillis): VendorDocProvider =
            VendorDocProvider(HttpDocFetcher(), clock)
    }
}
