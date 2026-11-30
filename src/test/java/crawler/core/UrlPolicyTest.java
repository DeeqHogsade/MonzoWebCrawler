package crawler.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.net.URI;

import static org.junit.jupiter.api.Assertions.*;

/** Verifies hostname scope, URL resolution, and normalisation. */
class UrlPolicyTest {
    private static final URI START = URI.create("https://example.test/");

    @ParameterizedTest
    @CsvSource({
            "https://example.test/about, true",
            "https://EXAMPLE.test/about, true",
            "http://example.test/about, true",
            "https://example.test:8080/about, true",
            "https://www.example.test/about, false",
            "https://community.example.test/about, false",
            "https://other.test/about, false"
    })
    void comparesExactHostnames(String candidate, boolean expected) {
        // Act and assert
        assertEquals(expected, UrlPolicy.sameHost(START, URI.create(candidate)));
    }

    @ParameterizedTest
    @CsvSource({
            "https://example.test/section/, https://example.test/about, https://example.test/about",
            "https://example.test/section/, /about, https://example.test/about",
            "https://example.test/section/, page, https://example.test/section/page",
            "https://example.test/section/page, ../other, https://example.test/other"
    })
    void resolvesAbsoluteAndRelativeReferences(String base, String reference, String expected) {
        // Act and assert
        assertEquals(URI.create(expected), UrlPolicy.resolve(URI.create(base), reference).orElseThrow());
    }

    @ParameterizedTest
    @CsvSource({
            "https://example.test/about#team, https://example.test/about",
            "https://example.test/about/, https://example.test/about/",
            "https://example.test/, https://example.test/",
            "https://example.test/about///, https://example.test/about///"
    })
    void removesFragmentsAndPreservesSlashes(String input, String expected) {
        // Act and assert
        assertEquals(URI.create(expected), UrlPolicy.normalise(input).orElseThrow());
    }

    @Test
    void aFragmentOnlyReferenceResolvesToTheCurrentPage() {
        // Arrange
        URI page = START.resolve("about");

        // Act and assert
        assertEquals(page, UrlPolicy.resolve(page, "#team").orElseThrow());
    }

    @ParameterizedTest
    @CsvSource({
            "https://example.test/search?q=test, https://example.test/search?q=test",
            "https://example.test/search?q=test#results, https://example.test/search?q=test",
            "https://example.test/search?q=test&page=2&sort=date, https://example.test/search?q=test&page=2&sort=date"
    })
    void keepsQueryStrings(String input, String expected) {
        // Act and assert
        assertEquals(URI.create(expected), UrlPolicy.normalise(input).orElseThrow());
    }

    @Test
    void rejectsNullUrlText() {
        // Act and assert
        assertThrows(NullPointerException.class, () -> UrlPolicy.normalise(null));
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "   "})
    void rejectsBlankUrlText(String input) {
        // Act and assert
        assertTrue(UrlPolicy.normalise(input).isEmpty());
    }

    @Test
    void rejectsMalformedReferences() {
        // Act and assert
        assertTrue(UrlPolicy.resolve(START, "not a valid url!!!").isEmpty());
    }

    @ParameterizedTest
    @ValueSource(strings = {"http", "https"})
    void acceptsHttpAndHttps(String scheme) {
        // Arrange
        String url = scheme + "://example.test/about";

        // Act and assert
        assertEquals(URI.create(url), UrlPolicy.normalise(url).orElseThrow());
    }

    @ParameterizedTest
    @ValueSource(strings = {"mailto:contact@example.test", "javascript:void(0)", "ftp://files.example.test/"})
    void rejectsNonHttpSchemes(String input) {
        // Act and assert
        assertTrue(UrlPolicy.normalise(input).isEmpty());
    }

    @ParameterizedTest
    @CsvSource({
            "'  https://example.test/about  ', https://example.test/about",
            "https://example.test:8080/about, https://example.test:8080/about",
            "http://example.test:80/about, http://example.test:80/about",
            "https://example.test:443/about, https://example.test:443/about"
    })
    void trimsWhitespaceAndPreservesExplicitPorts(String input, String expected) {
        // Act and assert
        assertEquals(URI.create(expected), UrlPolicy.normalise(input).orElseThrow());
    }

    @Test
    void keepsEncodedCharactersWhenRemovingFragments() {
        // Act and assert
        assertEquals(URI.create("https://example.test/a%2Fb?q=hello%20world%26x"),
                UrlPolicy.normalise("https://example.test/a%2Fb?q=hello%20world%26x#top").orElseThrow());
        assertEquals(URI.create("https://example.test:443/?q=a%26b"),
                UrlPolicy.normalise("https://example.test:443?q=a%26b#top").orElseThrow());
    }

    @ParameterizedTest
    @CsvSource({
            "/about/#team, https://example.test/about/",
            "../about/?ref=home#team, https://example.test/about/?ref=home"
    })
    void resolvesAndNormalisesSeveralUrlParts(String reference, String expected) {
        // Arrange
        URI base = START.resolve("products/");

        // Act and assert
        assertEquals(URI.create(expected), UrlPolicy.resolve(base, reference).orElseThrow());
    }
}
