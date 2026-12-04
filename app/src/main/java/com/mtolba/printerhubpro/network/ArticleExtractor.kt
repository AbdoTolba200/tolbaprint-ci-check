package com.mtolba.printerhubpro.network

import kotlin.math.ceil
import kotlin.math.max

/** One block of the clean reading view. */
sealed class ArticleBlock {
    data class Heading(val level: Int, val text: String) : ArticleBlock()
    data class Paragraph(val text: String) : ArticleBlock()
    data class Image(val src: String, val alt: String) : ArticleBlock()
}

enum class ArticleRefusal(val messageAr: String) {
    /** The server answered 401/403, or the page is a sign-in form. Nothing is fetched past it. */
    LOGIN_REQUIRED("هذه الصفحة تتطلب تسجيل الدخول، ولا نتجاوز تسجيل الدخول. لم يُطبع شيء."),

    /** The server answered 402, or the page is marked as subscriber-only. */
    PAYWALL("هذه الصفحة خلف اشتراك مدفوع، ولا نتجاوز بوابات الدفع. لم يُطبع شيء."),

    /** No readable article text was found. Nothing is printed rather than a blank or broken page. */
    NO_CONTENT("لم نتمكن من استخراج محتوى مقروء من هذه الصفحة، فلم نطبعها. جرّب رابط الصفحة نفسها أو احفظها كـ PDF.")
}

sealed class ArticleResult {
    data class Article(val title: String?, val blocks: List<ArticleBlock>) : ArticleResult() {
        val textChars: Int
            get() = blocks.sumOf {
                when (it) {
                    is ArticleBlock.Heading -> it.text.length
                    is ArticleBlock.Paragraph -> it.text.length
                    is ArticleBlock.Image -> 0
                }
            }
    }

    data class Refused(val reason: ArticleRefusal) : ArticleResult()
}

data class ArticleOptions(val includeImages: Boolean = false)

/** Spec 52.3 layout controls: margins, font size and page width. Out-of-range values are refused, not clamped silently. */
data class ReaderLayout(val marginMm: Int = 15, val fontPt: Int = 11, val pageWidthMm: Int = 210) {
    val valid: Boolean get() = marginMm in 5..40 && fontPt in 8..20 && pageWidthMm in 100..420 && pageWidthMm - 2 * marginMm >= 60
}

data class PageEstimate(val pages: Int, val estimated: Boolean = true)

/**
 * Spec 52.3 (rows 52.17-52.23): from a fetched web page to a clean reading view.
 *
 * Pure Kotlin, no network and no rendering. It keeps the article text and, if asked, its images; it drops
 * scripts, menus, headers, footers, sidebars, forms and ad or cookie blocks. It never logs in, follows a
 * paywall or supplies credentials: a page that asks for either is refused with a message. A page with
 * too little readable text is refused too, so a blank or broken page is never printed.
 */
object ArticleExtractor {
    const val MIN_TEXT_CHARS = 200
    private const val GATED_MAX_CHARS = 1500
    private const val FORM_GATE_MAX_CHARS = 800

    /** HTTP status handled before any HTML is looked at. Null means the status says nothing against reading. */
    fun refusalForStatus(code: Int): ArticleRefusal? = when (code) {
        401, 403, 407 -> ArticleRefusal.LOGIN_REQUIRED
        402 -> ArticleRefusal.PAYWALL
        else -> null
    }

    fun extract(html: String, options: ArticleOptions = ArticleOptions()): ArticleResult {
        val root = Html.parse(html)
        val title = Html.firstText(root, "h1") ?: Html.firstText(root, "title")
        val passwordForm = Html.any(root) { it.tag == "input" && it.attrs["type"].equals("password", true) }
        val paywallMarked = Html.any(root) { n ->
            PAYWALL_ATTR.containsMatchIn((n.attrs["class"] ?: "") + " " + (n.attrs["id"] ?: ""))
        }

        Html.prune(root)
        val container = Html.mainContainer(root)
        val strict = container.tag == "article" || container.tag == "main" || container.attrs["role"] == "main"
        val blocks = ArrayList<ArticleBlock>()
        Html.collect(container, options.includeImages, strict, blocks)

        val article = ArticleResult.Article(title, blocks)
        val chars = article.textChars
        if (passwordForm && chars < FORM_GATE_MAX_CHARS) return ArticleResult.Refused(ArticleRefusal.LOGIN_REQUIRED)
        if (paywallMarked && chars < GATED_MAX_CHARS) return ArticleResult.Refused(ArticleRefusal.PAYWALL)
        if (chars < MIN_TEXT_CHARS) return ArticleResult.Refused(ArticleRefusal.NO_CONTENT)
        return article
    }

    /** A rough page count, always flagged as an estimate: the real count comes from the preview engine. */
    fun estimatePages(article: ArticleResult.Article, layout: ReaderLayout, imagesIncluded: Boolean): PageEstimate? {
        if (!layout.valid) return null
        val usable = (layout.pageWidthMm - 2 * layout.marginMm).toDouble() * (297 - 2 * layout.marginMm)
        val base = 180.0 * 267.0
        val scale = (11.0 / layout.fontPt) * (11.0 / layout.fontPt)
        val charsPerPage = max(200.0, 2200.0 * (usable / base) * scale)
        val images = if (imagesIncluded) article.blocks.count { it is ArticleBlock.Image } else 0
        val pages = ceil(article.textChars / charsPerPage + images * 0.25).toInt()
        return PageEstimate(max(1, pages))
    }

    private val PAYWALL_ATTR = Regex("""paywall|subscriber-only|premium-content|metered""", RegexOption.IGNORE_CASE)
}

/** A small tolerant HTML tree. Enough for choosing article text; not a general parser. */
internal class HNode(val tag: String, val attrs: Map<String, String>, val parent: HNode?) {
    val children = ArrayList<HNode>()
    val text = StringBuilder()
    var isText = false
}

internal object Html {
    private val VOID = setOf("img", "br", "hr", "meta", "link", "input", "source", "wbr", "area", "col", "embed")
    private val DROP_TAGS = setOf("nav", "aside", "header", "footer", "form", "iframe", "button", "select", "dialog", "figcaption")
    private val NOISE = Regex(
        """(^|[\s_-])(ad|ads|advert|advertisement|banner|sidebar|cookie|cookies|consent|promo|newsletter|share|social|related|comment|comments|popup|modal|menu|breadcrumb|breadcrumbs)([\s_-]|$)""",
        RegexOption.IGNORE_CASE
    )
    private val DROP_ROLES = setOf("navigation", "banner", "complementary", "contentinfo")
    private val BLOCK_TEXT = setOf("p", "li", "blockquote", "pre", "td")
    private val RAW = Regex("""<(script|style|noscript|svg|template)\b[^>]*>.*?</\1\s*>|<!--.*?-->""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val TOKEN = Regex("""<(/?)([a-zA-Z][a-zA-Z0-9]*)((?:[^>"']|"[^"]*"|'[^']*')*)>|[^<]+|<""")
    private val ATTR = Regex("""([a-zA-Z_:][-a-zA-Z0-9_:.]*)\s*(?:=\s*(?:"([^"]*)"|'([^']*)'|([^\s"'>]+)))?""")

    fun parse(html: String): HNode {
        val root = HNode("#root", emptyMap(), null)
        var cur = root
        for (m in TOKEN.findAll(RAW.replace(html, " "))) {
            val closing = m.groupValues[1] == "/"
            val tag = m.groupValues[2].lowercase()
            if (tag.isEmpty()) {
                val t = m.value
                if (t != "<" && t.isNotBlank()) {
                    val n = HNode("#text", emptyMap(), cur).also { it.isText = true }
                    n.text.append(decode(t))
                    cur.children += n
                }
                continue
            }
            if (closing) {
                var p: HNode? = cur
                while (p != null && p.tag != tag) p = p.parent
                if (p != null && p.parent != null) cur = p.parent!!
                continue
            }
            val attrs = HashMap<String, String>()
            for (a in ATTR.findAll(m.groupValues[3])) {
                attrs[a.groupValues[1].lowercase()] = decode(a.groupValues[2].ifEmpty { a.groupValues[3].ifEmpty { a.groupValues[4] } })
            }
            if (tag in setOf("p", "li") && cur.tag == tag) cur = cur.parent ?: cur
            val node = HNode(tag, attrs, cur)
            cur.children += node
            val selfClosed = m.value.endsWith("/>")
            if (tag !in VOID && !selfClosed) cur = node
        }
        return root
    }

    fun decode(s: String): String {
        var out = s.replace("&nbsp;", " ").replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
            .replace("&#39;", "'").replace("&apos;", "'").replace("&amp;", "&")
        out = Regex("&#(\\d{1,7});").replace(out) { r -> r.groupValues[1].toIntOrNull()?.let { cp -> if (cp in 1..0x10FFFF) String(Character.toChars(cp)) else null } ?: r.value }
        return out
    }

    fun any(n: HNode, pred: (HNode) -> Boolean): Boolean = pred(n) || n.children.any { any(it, pred) }

    fun textOf(n: HNode): String {
        val sb = StringBuilder()
        fun walk(x: HNode) {
            if (x.isText) { sb.append(x.text).append(' ') } else if (x.tag == "br") sb.append(' ') else x.children.forEach { walk(it) }
        }
        walk(n)
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    fun firstText(root: HNode, tag: String): String? {
        var found: HNode? = null
        fun walk(x: HNode) { if (found == null) { if (x.tag == tag) found = x else x.children.forEach { walk(it) } } }
        walk(root)
        return found?.let { textOf(it) }?.takeIf { it.isNotEmpty() }
    }

    private fun dropped(n: HNode): Boolean {
        if (n.isText) return false
        if (n.tag in DROP_TAGS) return true
        if (n.attrs["role"] in DROP_ROLES) return true
        if (n.attrs["aria-hidden"] == "true" || n.attrs.containsKey("hidden")) return true
        val label = (n.attrs["class"] ?: "") + " " + (n.attrs["id"] ?: "")
        return NOISE.containsMatchIn(label)
    }

    /** Removes dropped subtrees from the tree. */
    fun prune(n: HNode) {
        n.children.removeAll { dropped(it) }
        n.children.forEach { prune(it) }
    }

    fun mainContainer(root: HNode): HNode {
        fun all(n: HNode, pred: (HNode) -> Boolean, out: MutableList<HNode>) {
            if (pred(n)) out += n
            n.children.forEach { all(it, pred, out) }
        }
        for (pred in listOf<(HNode) -> Boolean>({ it.tag == "article" }, { it.tag == "main" || it.attrs["role"] == "main" })) {
            val found = ArrayList<HNode>()
            all(root, pred, found)
            val best = found.maxByOrNull { textOf(it).length }
            if (best != null && textOf(best).isNotEmpty()) return best
        }
        return root
    }

    private const val LOOSE_MIN_PARAGRAPH = 40

    fun collect(n: HNode, images: Boolean, strict: Boolean, out: MutableList<ArticleBlock>) {
        for (c in n.children) {
            when {
                c.isText -> Unit
                c.tag.length == 2 && c.tag[0] == 'h' && c.tag[1] in '1'..'6' -> {
                    val t = textOf(c)
                    if (t.isNotEmpty()) out += ArticleBlock.Heading(c.tag[1] - '0', t)
                }
                c.tag == "img" -> if (images) {
                    val src = c.attrs["src"].orEmpty()
                    if (src.isNotBlank() && !src.startsWith("data:")) out += ArticleBlock.Image(src, c.attrs["alt"].orEmpty())
                }
                c.tag in BLOCK_TEXT -> {
                    val t = textOf(c)
                    if (t.isNotEmpty() && (strict || t.length >= LOOSE_MIN_PARAGRAPH)) out += ArticleBlock.Paragraph(t)
                    if (images) collectImagesOnly(c, out)
                }
                else -> collect(c, images, strict, out)
            }
        }
    }

    private fun collectImagesOnly(n: HNode, out: MutableList<ArticleBlock>) {
        for (c in n.children) {
            if (c.tag == "img") {
                val src = c.attrs["src"].orEmpty()
                if (src.isNotBlank() && !src.startsWith("data:")) out += ArticleBlock.Image(src, c.attrs["alt"].orEmpty())
            } else collectImagesOnly(c, out)
        }
    }
}
