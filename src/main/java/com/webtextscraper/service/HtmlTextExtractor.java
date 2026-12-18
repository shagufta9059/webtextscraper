package com.webtextscraper.service;

import com.webtextscraper.model.ScrapeResult;
import org.jsoup.nodes.Document;
import org.jsoup.nodes.Element;
import org.jsoup.nodes.Node;
import org.jsoup.nodes.TextNode;
import org.jsoup.select.NodeTraversor;
import org.jsoup.select.NodeVisitor;
import org.springframework.http.HttpStatus;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Extracts text only; never executes scripts, loads resources, or returns raw HTML. */
final class HtmlTextExtractor {
    private static final int MAX_TEXT_LENGTH = 100_000;
    private static final Set<String> BLOCKS = Set.of("p", "h1", "h2", "h3", "h4", "h5", "h6",
            "li", "div", "section", "article", "main", "pre", "blockquote", "tr", "table", "dl", "dt", "dd",
            "ul", "ol", "figure", "figcaption", "address", "details", "summary", "hr");
    private static final String NOISE = "script, style, noscript, iframe, svg, canvas, template, "
            + "nav, footer, aside, form, dialog, [hidden], [aria-hidden=true], [role=navigation], "
            + "[role=banner], [role=contentinfo], [role=dialog], .advertisement, .ad-container, "
            + ".cookie-banner, .cookie-consent, .social-share, .related-posts, .comments, "
            + "#p-lang, .mw-portlet-lang, .vector-page-toolbar, .vector-menu, .vector-toc, "
            + ".mw-editsection, .mw-jump-link, .mw-indicators, .printfooter, "
            + "[role=complementary], [role=menu], "
            + ".related-articles, .related-news, .related-stories, .recommended-articles, "
            + ".recommended-stories, .latest-news, .more-articles, .newsletter-signup, "
            + ".share-buttons, .social-sharing, .article-recommendations, .advertisement-container";

    private static final Set<String> RECOMMENDATION_LABELS = Set.of(
            "read also", "related articles", "related stories", "latest news", "more articles",
            "recommended articles", "you may also like", "recommended for you", "trending news");

    private HtmlTextExtractor() {}

    static ScrapeResult extract(Document doc, String source, boolean fetched) {
        String title = doc.title();
        String normalizedTitle = title.toLowerCase(Locale.ROOT).strip();
        if (fetched && (normalizedTitle.matches("(?s)^(just a moment|access denied|attention required|verify you are human|request blocked|security check).*")
                || doc.selectFirst("#challenge-form, #cf-challenge-running, #captcha-form") != null)) {
            throw new ScrapeException(HttpStatus.FORBIDDEN, "ACCESS_BLOCKED",
                    "This website returned an access verification page instead of its content. Open it in your browser and use a saved HTML file if permitted.");
        }

        doc.select(NOISE).remove();
        // Prefer the article itself over the larger main layout, which may contain menus.
        // MediaWiki exposes an explicit content container even when <main> includes toolbars.
        Element best = bestContent(doc, "#mw-content-text .mw-parser-output");
        if (best == null) best = bestContent(doc, "#mw-content-text");
        if (best == null) best = bestContent(doc,
                "[itemprop=articleBody], .article-body, .article-content, .entry-content, .post-content, .story-body, .post-body");
        if (best == null) best = bestContent(doc, "article");
        if (best == null) best = bestContent(doc, "main, [role=main]");
        Element content = best != null ? best : doc.body();
        if (content == null) throw noContent();
        if (content == doc.body()) content.select("header, [role=complementary]").remove();
        removeLinkRecommendations(content);
        String text = render(content);
        if (text.isBlank()) throw noContent();
        // Common soft-block pages: avoid reporting their error messages as article text.
        if (fetched && text.length() < 1000) {
            String lower = text.toLowerCase(Locale.ROOT);
            if (lower.contains("enable javascript and cookies to continue")
                    || lower.contains("verify that you are human")
                    || lower.contains("checking your browser before accessing")
                    || lower.contains("please complete the security check")) {
                throw new ScrapeException(HttpStatus.FORBIDDEN, "ACCESS_BLOCKED",
                        "The website requires browser verification. Use the original page or a saved HTML file if permitted.");
            }
            if (text.length() < 150 && (lower.contains("enable javascript") || lower.contains("javascript is required")
                    || lower.strip().matches("(?s)^(loading|please wait)[. !…]*$"))) {
                throw noContent();
            }
        }

        if (title.isBlank()) {
            Element heading = content.selectFirst("h1");
            title = heading != null ? heading.text() : "Webpage content";
        }
        boolean truncated = text.length() > MAX_TEXT_LENGTH;
        if (truncated) {
            int end = MAX_TEXT_LENGTH;
            if (Character.isHighSurrogate(text.charAt(end - 1))) end--;
            text = text.substring(0, end);
        }
        return new ScrapeResult(source, title, text, truncated);
    }

    private static Element bestContent(Document doc, String selector) {
        Element best = null;
        long bestScore = Long.MIN_VALUE;
        int checked = 0;
        for (Element candidate : doc.select(selector)) {
            if (++checked > 32) break;
            int length = candidate.text().length();
            if (length < 80) continue;
            long links = linkedLength(candidate);
            // A menu of many linked headlines is less likely to be an article than prose.
            long score = length - 2 * links;
            if (score > bestScore) {
                best = candidate;
                bestScore = score;
            }
        }
        return bestScore > 0 ? best : null;
    }

    private static long linkedLength(Element element) {
        if (element.normalName().equals("a") && element.hasAttr("href")) {
            return element.text().length();
        }
        long count = 0;
        for (Element link : element.select("a[href]")) {
            count += link.text().length();
        }
        return count;
    }

    /**
     * Remove exact recommendation labels only when followed by a link-dominated
     * widget. Keep ordinary content headings and prose after a recommendation.
     */
    private static void removeLinkRecommendations(Element content) {
        List<Element> labels = content.select("h2,h3,h4,h5,h6,[role=heading],p,strong,b,div,span");
        int matchedLabels = 0;
        for (Element label : labels) {
            // A previous removal may already have detached this node from the article.
            if (label == content || !isInside(label, content)) continue;
            String tag = label.normalName();
            boolean heading = tag.matches("h[2-6]") || label.attr("role").equals("heading");
            if (!heading && label.childrenSize() != 0) continue;
            String labelText = label.text();
            if (labelText.length() > 64) continue;
            String name = normalizeLabel(labelText);
            if (!RECOMMENDATION_LABELS.contains(name)) continue;
            if (++matchedLabels > 64) break;
            Element marker = label;
            // A label may sit in a heading or wrapper with no other text.
            for (int level = 0; level < 4 && marker.parent() != null && marker.parent() != content
                    && normalizeLabel(marker.parent().text()).equals(name); level++) {
                marker = marker.parent();
            }
            List<Element> linkedBlocks = new ArrayList<>();
            Element sibling = marker.nextElementSibling();
            while (sibling != null) {
                String text = sibling.text().strip();
                boolean linkHeavy = !text.isEmpty() && linkedLength(sibling) * 100 >= text.length() * 60L;
                boolean auxiliary = !linkedBlocks.isEmpty() && (text.isEmpty()
                        || sibling.normalName().equals("time") || normalizeLabel(text).equals("loading"));
                if (!linkHeavy && !auxiliary) break;
                linkedBlocks.add(sibling);
                sibling = sibling.nextElementSibling();
            }
            if (!linkedBlocks.isEmpty()) {
                marker.remove();
                linkedBlocks.forEach(Element::remove);
            }
        }
        // Remove a standalone loading placeholder, not inline "loading" in documentation.
        for (Element element : content.select("div,p")) {
            if (element == content || element.childrenSize() != 0) continue;
            String ownText = element.ownText();
            if (ownText.length() <= 12 && normalizeLabel(ownText).matches("loading(\\.{1,3}|…)?")
                    && element.closest("pre,code") == null) {
                element.remove();
            }
        }
    }

    private static boolean isInside(Element element, Element content) {
        for (Element parent = element.parent(); parent != null; parent = parent.parent()) {
            if (parent == content) return true;
        }
        return false;
    }

    private static String normalizeLabel(String value) {
        return value.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+", " ")
                .replaceFirst("[:：]+$", "").strip();
    }

    private static ScrapeException noContent() {
        return new ScrapeException(HttpStatus.UNPROCESSABLE_CONTENT, "NO_READABLE_TEXT",
                "No readable HTML text was found. The page may need JavaScript. Try a saved HTML file or read the original page.");
    }

    private static String render(Element content) {
        StringBuilder out = new StringBuilder();
        NodeTraversor.traverse(new NodeVisitor() {
            private int preDepth;

            @Override public void head(Node node, int depth) {
                if (node instanceof TextNode text) {
                    String value = text.getWholeText();
                    if (preDepth > 0) {
                        out.append(value);
                    } else {
                        value = value.replaceAll("[\\s\\u00a0]+", " ");
                        if (out.isEmpty() || Character.isWhitespace(out.charAt(out.length() - 1))) {
                            value = value.stripLeading();
                        }
                        out.append(value);
                    }
                } else if (node instanceof Element element) {
                    String tag = element.normalName();
                    if (BLOCKS.contains(tag)) newline(out, 2);
                    if (tag.equals("pre")) preDepth++;
                    if (tag.equals("br")) newline(out, 1);
                    if (tag.equals("li")) out.append("• ");
                }
            }

            @Override public void tail(Node node, int depth) {
                if (node instanceof Element element) {
                    String tag = element.normalName();
                    if (tag.equals("pre")) preDepth--;
                    if (tag.equals("td") || tag.equals("th")) out.append(" | ");
                    if (BLOCKS.contains(tag)) newline(out, 2);
                }
            }
        }, content);
        return out.toString().replaceAll("\\n{3,}", "\n\n").strip();
    }

    private static void newline(StringBuilder out, int count) {
        while (!out.isEmpty() && out.charAt(out.length() - 1) == ' ') out.setLength(out.length() - 1);
        if (out.isEmpty()) return;
        int existing = 0;
        for (int i = out.length() - 1; i >= 0 && out.charAt(i) == '\n'; i--) existing++;
        for (int i = existing; i < count; i++) out.append('\n');
    }
}
