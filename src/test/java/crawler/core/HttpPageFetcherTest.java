package crawler.core;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import javax.net.ssl.SSLSession;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpHeaders;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;

/** Tests fetch results with stub responses and no network requests. */
class HttpPageFetcherTest {
    private static final URI URL = URI.create("https://example.test/");
    private static final Duration TIMEOUT = Duration.ofSeconds(1);

    @Test
    void parsesASuccessfulHtmlResponse() throws Exception {
        // Act
        var result = withResponse(200, "<a href='/about'>About</a>").fetch(URL);

        // Assert
        assertEquals(URL, result.url());
        assertEquals(PageResult.Outcome.VISITED, result.outcome());
        assertEquals(List.of(URL.resolve("about")), result.links());
        assertTrue(result.detail().isEmpty());
    }

    @ParameterizedTest
    @ValueSource(ints = {404, 500, 403})
    void reportsHttpErrorStatuses(int status) throws Exception {
        // Act
        var result = withResponse(status, "<a href='/ignored'>Ignored</a>").fetch(URL);

        // Assert
        assertEquals(PageResult.Outcome.FAILED, result.outcome());
        assertEquals("HTTP " + status, result.detail());
        assertTrue(result.links().isEmpty());
    }

    @Test
    void reportsATimeoutAndCancelsTheRequest() throws Exception {
        // Arrange
        var exchange = new CompletableFuture<HttpResponse<byte[]>>();
        var fetcher = new HttpPageFetcher(Duration.ofMillis(10), (request, handler) -> exchange);

        // Act
        var result = fetcher.fetch(URL);

        // Assert
        assertEquals(PageResult.Outcome.FAILED, result.outcome());
        assertTrue(result.detail().contains("timed out"));
        assertTrue(result.links().isEmpty());
        assertTrue(exchange.isCancelled());
    }

    @Test
    void rejectsANullRequestSender() {
        // Act and assert
        assertThrows(NullPointerException.class, () -> new HttpPageFetcher(TIMEOUT, null));
    }

    // #region Helper methods
    private static HttpPageFetcher withResponse(int status, String html) {
        var headers = HttpHeaders.of(Map.of("Content-Type", List.of("text/html")), (name, value) -> true);
        byte[] body = html.getBytes(StandardCharsets.UTF_8);
        return new HttpPageFetcher(TIMEOUT, (request, handler) ->
                CompletableFuture.completedFuture(new StubResponse(request, status, headers, body)));
    }
    // #endregion

    // #region Helper records
    private record StubResponse(HttpRequest request, int statusCode, HttpHeaders headers,
                                byte[] body) implements HttpResponse<byte[]> {
        @Override
        public Optional<HttpResponse<byte[]>> previousResponse() {
            return Optional.empty();
        }

        @Override
        public Optional<SSLSession> sslSession() {
            return Optional.empty();
        }

        @Override
        public URI uri() {
            return request.uri();
        }

        @Override
        public HttpClient.Version version() {
            return HttpClient.Version.HTTP_1_1;
        }
    }
    // #endregion
}
