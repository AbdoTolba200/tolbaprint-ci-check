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
        val source = VendorDocs.sourceFor(query.vendor)
            ?: return WebFixResult(
                WebFixStatus.VENDOR_UNSUPPORTED, emptyList(), SupportHandoff(query.vendor, null),
                "no documentation parser for this vendor"
            )
        val handoff = SupportHandoff(source.vendor, source.supportUrl)
        val url = source.byFamily[query.modelFamily.lowercase()]
            ?: return WebFixResult(WebFixStatus.VENDOR_UNSUPPORTED, emptyList(), handoff, "no documentation page is known for ${query.modelFamily}")
        val html = fetcher.fetch(url)
            ?: return WebFixResult(WebFixStatus.DOC_UNREACHABLE, emptyList(), handoff, "page could not be fetched")
        val entries = source.parser.parse(html)
            ?: return WebFixResult(WebFixStatus.DOC_UNREACHABLE, emptyList(), handoff, "page is not the table this parser reads")
        val matched = DocMatcher.match(entries, query.matchValue)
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
                        if (step.isBlank()) continue
                        if (!seen.add(HtmlText.norm(step) + "|" + HtmlText.norm(causeText ?: ""))) continue
                        steps += WebFixStep(step, causeText, pageUrl, section, fetchedAt)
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
}
