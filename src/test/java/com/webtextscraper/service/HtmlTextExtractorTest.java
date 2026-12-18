package com.webtextscraper.service;

import org.jsoup.Jsoup;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class HtmlTextExtractorTest {
    @Test void extractsArticleAndPreservesParagraphs() {
        var result = HtmlTextExtractor.extract(Jsoup.parse("""
                <html><head><title>Java notes</title></head><body>
                <nav>Menu link</nav><main><article>
                <h1>Java</h1><p>Java is a programming language that runs on the JVM.</p>
                <p>Spring Boot simplifies Java web application development.</p>
                <div class="cookie-banner">Accept cookies</div>
                <pre>if (true) {
                    run();
                }</pre>
                <script>secretScript()</script></article></main><footer>Footer link</footer></body></html>
                """), "https://example.com", true);
        assertEquals("Java notes", result.getTitle());
        assertTrue(result.getText().contains("Java\n\nJava is"));
        assertTrue(result.getText().contains("JVM.\n\nSpring Boot"));
        assertTrue(result.getText().contains("run();"));
        assertFalse(result.getText().contains("Menu link"));
        assertFalse(result.getText().contains("Accept cookies"));
        assertFalse(result.getText().contains("secretScript"));
        assertFalse(result.isTruncated());
    }

    @Test void prefersWikiArticleOverLanguageMenuAndToolbar() {
        var result = HtmlTextExtractor.extract(Jsoup.parse("""
                <title>Java (programming language)</title>
                <main>
                  <div class="mw-portlet-lang"><ul><li>Language selector</li><li>Deutsch</li></ul></div>
                  <div class="vector-page-toolbar">Article Talk Edit History</div>
                  <div id="mw-content-text">
                    <div class="mw-parser-output">
                      <p>Java is a general-purpose programming language designed to run on a virtual machine.</p>
                      <h2>History<span class="mw-editsection">edit</span></h2>
                      <p>The article contains information about the language and its development.</p>
                    </div>
                  </div>
                  <div>Other unrelated page text</div>
                </main>
                """), "https://en.wikipedia.org/wiki/Java", true);
        assertTrue(result.getText().contains("Java is a general-purpose"));
        assertTrue(result.getText().contains("History"));
        assertFalse(result.getText().contains("Language selector"));
        assertFalse(result.getText().contains("Talk Edit History"));
        assertFalse(result.getText().contains("unrelated page text"));
        assertFalse(result.getText().contains("Historyedit"));
    }

    @Test void prefersExplicitArticleBodyOverOtherNews() {
        var result = HtmlTextExtractor.extract(Jsoup.parse("""
                <title>Race news</title>
                <main><article>
                <div itemprop="articleBody">
                  <p>The racing team announced its plans for the next season during a press briefing today.</p>
                  <p>The driver explained how the team is preparing for the upcoming race in detail.</p>
                </div>
                <section><h3>Latest News</h3><ul>
                  <li><a href="/unrelated">Unrelated news item from another article</a></li>
                  <li><a href="/more">Another headline that does not belong to this story</a></li>
                </ul></section>
                </article></main>
                """), "https://example.com/race", true);
        assertTrue(result.getText().contains("racing team announced"));
        assertFalse(result.getText().contains("Unrelated news"));
    }

    @Test void removesLinkRecommendationsButPreservesProseAndGenuineHeadings() {
        var result = HtmlTextExtractor.extract(Jsoup.parse("""
                <title>News story</title>
                <article>
                  <p>This is the first paragraph of a news story, with enough useful content to identify the article.</p>
                  <h3>Read also</h3>
                  <ul><li><a href="/other">Unrelated recommendation</a></li>
                  <li><a href="/another">More unrelated headlines</a></li></ul>
                  <p>The story continues here with further details about the race.</p>
                  <h2>Latest News</h2>
                  <p>This legitimate article subsection contains actual explanatory prose, not a related-link widget.</p>
                  <h3>More Articles</h3>
                  <div><a href="/another-story">Remove these linked headlines from the unrelated news feed</a><time>18 December 2026</time></div>
                  <p>loading</p>
                </article>
                """), "https://example.com/story", true);
        assertTrue(result.getText().contains("story continues here"));
        assertTrue(result.getText().contains("Latest News"));
        assertTrue(result.getText().contains("legitimate article subsection"));
        assertFalse(result.getText().contains("Read also"));
        assertFalse(result.getText().contains("Unrelated recommendation"));
        assertFalse(result.getText().contains("More Articles"));
        assertFalse(result.getText().contains("Remove these linked headlines"));
        assertFalse(result.getText().contains("loading"));
    }

    @Test void refusesChallengePage() {
        var error = assertThrows(ScrapeException.class, () -> HtmlTextExtractor.extract(
                Jsoup.parse("<title>Just a moment...</title><p>Checking your browser</p>"), "https://example.com", true));
        assertEquals("ACCESS_BLOCKED", error.code());
    }

    @Test void refusesEmptyJavaScriptShell() {
        assertEquals("NO_READABLE_TEXT", assertThrows(ScrapeException.class, () -> HtmlTextExtractor.extract(
                Jsoup.parse("<body><div id='app'></div><script>load()</script></body>"), "", true)).code());
    }

    @Test void marksTruncatedResults() {
        var result = HtmlTextExtractor.extract(Jsoup.parse("<p>" + "a".repeat(100_001) + "</p>"), "", false);
        assertTrue(result.isTruncated());
        assertEquals(100_000, result.getText().length());
    }
}
