package crawler.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies the links returned from one page's HTML. */
class LinkExtractorTest {
    private static final URI PAGE = URI.create("https://example.test/section/current");
    private final LinkExtractor extractor = new LinkExtractor();

    @Test
    void extractsLinksFromValidHtml() throws IOException {
        // Act and assert
        assertEquals(urls("https://example.test/about", "https://example.test/careers", "https://other.test/blog"),
                extract("""
                        <a href="/about">About</a>
                        <a href="/careers">Careers</a>
                        <a href="https://other.test/blog">Blog</a>
                        """));
    }

    @Test
    void removesDuplicateLinksAfterNormalisation() throws IOException {
        // Act and assert
        assertEquals(urls("https://example.test/about", "https://example.test/careers"),
                extract("""
                        <a href="/about">About</a>
                        <a href="/about#team">Our team</a>
                        <a href="/about">About again</a>
                        <a href="/careers">Careers</a>
                        """));
    }

    @ParameterizedTest
    @ValueSource(strings = {"<a>Missing</a>", "<a href=''>Empty</a>", "<a href='   '>Whitespace</a>"})
    void ignoresAnchorsWithoutUsableLinks(String html) throws IOException {
        // Act and assert
        assertTrue(extract(html).isEmpty());
    }

    @Test
    void rejectsANullHtmlBody() {
        // Act and assert
        assertThrows(NullPointerException.class, () -> extractor.extract(PAGE, null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void findsNoLinksInBlankHtml(String html) throws IOException {
        // Act and assert
        assertTrue(extract(html).isEmpty());
    }

    @Test
    void stillExtractsLinksFromIncompleteHtml() throws IOException {
        // Act and assert
        assertEquals(urls("https://example.test/about"), extract("<a href='/about'>About"));
        assertTrue(extract("<<<>>> not html at all {}[]").isEmpty());
    }

    @Test
    void resolvesRelativeLinksAgainstTheCurrentPage() throws IOException {
        // Act and assert
        assertEquals(urls("https://example.test/about", "https://example.test/parent",
                        "https://example.test/section/page", "https://other.test/path"),
                extract("""
                        <a href="/about">Root-relative</a>
                        <a href="../parent">Parent-relative</a>
                        <a href="page">Relative</a>
                        <a href="//other.test/path">Same scheme as the page</a>
                        """));
    }

    @Test
    void removesFragmentsAndKeepsQueries() throws IOException {
        // Act and assert
        assertEquals(urls("https://example.test/page", "https://example.test/search?q=test",
                        "https://example.test/section/current?page=2"),
                extract("""
                        <a href="/page#section">Section</a>
                        <a href="/search?q=test">Search</a>
                        <a href="?page=2">Next page</a>
                        """));
    }

    @Test
    void keepsTheWebLinkAmongUnsupportedSchemes() throws IOException {
        // Act and assert
        assertEquals(urls("https://example.test/"),
                extract("""
                        <a href="mailto:contact@example.test">Email</a>
                        <a href="javascript:void(0)">Script</a>
                        <a href="https://example.test/">Home</a>
                        """));
    }

    @Test
    void findsLinksInNestedHtml() throws IOException {
        // Act and assert
        assertEquals(urls("https://example.test/home", "https://example.test/about",
                        "https://example.test/inline", "https://example.test/contact"),
                extract("""
                        <nav><ul><li><a href="/home">Home</a></li></ul></nav>
                        <main><section><a href="/about">About</a></section>
                              <p>Text <a href="/inline">inline</a>.</p></main>
                        <footer><a href="/contact">Contact</a></footer>
                        """));
    }

    @Test
    void ignoresEmailTelephoneAndJavascriptLinks() throws IOException {
        // Act and assert
        assertEquals(urls("https://example.test/about", "https://example.test/careers"),
                extract("""
                        <a href="/about">About</a>
                        <a href="mailto:contact@example.test">Email</a>
                        <a href="tel:+441234567890">Telephone</a>
                        <a href="javascript:void(0)">Script</a>
                        <a href="/careers">Careers</a>
                        <a href="MAILTO:contact@example.test">Uppercase scheme</a>
                        """));
    }

    // #region Helper methods
    private List<URI> extract(String html) throws IOException {
        return extractor.extract(PAGE, html.getBytes(StandardCharsets.UTF_8));
    }

    private static List<URI> urls(String... urls) {
        return Arrays.stream(urls).map(URI::create).toList();
    }
    // #endregion
}
