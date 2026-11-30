package crawler.cli;

import crawler.core.Crawler;
import crawler.core.PageResult;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Exercises crawler HTTP behaviour and console output against a local server. */
@Timeout(15)
class CrawlerIntegrationTest {
    @Test
    void cliCrawlsLocalGraphAndNeverRequestsOffHostLinksOrRedirects() throws Exception {
        // Arrange
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        String root = "http://127.0.0.1:" + server.getAddress().getPort();
        String offHost = "http://localhost:" + server.getAddress().getPort();
        var targetHits = new AtomicInteger();
        var offHostHits = new AtomicInteger();
        server.createContext("/", exchange -> html(exchange, 200, """
                <a href="/folder/target#top">direct</a>
                <a href="/redirect">same host redirect</a>
                <a href="/redirect-only">redirect to an undiscovered page</a>
                <a href="/external-redirect">external redirect</a>
                <a href="%s/off-host">external</a>
                <a href="/missing">missing</a>
                <a href="/asset">asset</a>
                """.formatted(offHost)));
        server.createContext("/folder/target", exchange -> {
            targetHits.incrementAndGet();
            html(exchange, 200, "<a href='child'>child</a><a href='/'>cycle</a>");
        });
        server.createContext("/folder/child", exchange -> html(exchange, 200, "<p>child</p>"));
        server.createContext("/redirect", exchange -> redirect(exchange, "/folder/target"));
        server.createContext("/redirect-only", exchange -> redirect(exchange, "/only-via-redirect"));
        server.createContext("/only-via-redirect", exchange -> html(exchange, 200, "<p>redirect target</p>"));
        server.createContext("/external-redirect", exchange -> redirect(exchange, offHost + "/off-host"));
        server.createContext("/off-host", exchange -> {
            offHostHits.incrementAndGet();
            html(exchange, 200, "<p>outside scope</p>");
        });
        server.createContext("/missing", exchange -> html(exchange, 404, ""));
        server.createContext("/asset", exchange -> {
            exchange.getResponseHeaders().set("Content-Type", "text/plain");
            send(exchange, 200, "<a href='/off-host'>not HTML</a>");
        });
        server.start();
        try {
            var stdout = new ByteArrayOutputStream();
            var stderr = new ByteArrayOutputStream();
            // Act
            int exit = Main.run(new String[]{root}, new PrintStream(stdout), new PrintStream(stderr));
            String output = stdout.toString(StandardCharsets.UTF_8);
            // Assert
            assertEquals(0, exit, stderr.toString(StandardCharsets.UTF_8));
            assertTrue(output.contains("✓ Visited: " + root + "/folder/child"));
            assertTrue(output.contains("↪ Redirect: " + root + "/redirect" + System.lineSeparator()));
            assertTrue(output.contains("✓ Visited: " + root + "/only-via-redirect"));
            assertTrue(output.contains("  ├─ " + offHost + "/off-host"));
            assertTrue(output.contains("  └─ " + root + "/asset"));
            assertTrue(output.contains("✗ Failed: " + root + "/missing"));
            assertTrue(output.contains("– Skipped: " + root + "/asset"));
            assertTrue(output.endsWith(String.join(System.lineSeparator(),
                    "─────────────────────────────────────", "Crawl complete!",
                    "  Total pages: 9", "  Successful: 4", "  Failed: 1",
                    "  Redirected: 3", "  Skipped: 1", "")));
            assertEquals(1, targetHits.get());
            assertEquals(0, offHostHits.get());
        } finally {
            server.stop(0);
        }
    }

    @Test
    void rejectsOversizedHtml() throws Exception {
        // Arrange
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/", exchange -> html(exchange, 200, "x".repeat(2 * 1024 * 1024 + 1)));
        server.start();
        try {
            URI url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            var results = new java.util.ArrayList<PageResult>();
            // Act
            new Crawler(Duration.ofSeconds(5)).crawl(url, 1, 1, results::add);
            // Assert
            assertEquals(PageResult.Outcome.FAILED, results.get(0).outcome());
            assertTrue(results.get(0).detail().contains("exceeds 2 MiB"));
        } finally {
            server.stop(0);
        }
    }

    @Test
    void deadlineIncludesAStalledResponseBody() throws Exception {
        // Arrange
        HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        var headersSent = new CountDownLatch(1);
        var release = new CountDownLatch(1);
        server.createContext("/", exchange -> {
            try (exchange) {
                exchange.getResponseHeaders().set("Content-Type", "text/html");
                exchange.sendResponseHeaders(200, 0);
                exchange.getResponseBody().write('<');
                exchange.getResponseBody().flush();
                headersSent.countDown();
                release.await();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        });
        server.start();
        try {
            URI url = URI.create("http://127.0.0.1:" + server.getAddress().getPort() + "/");
            var results = new java.util.ArrayList<PageResult>();
            // Act
            new Crawler(Duration.ofSeconds(1)).crawl(url, 1, 1, results::add);
            // Assert
            assertEquals(0, headersSent.getCount());
            assertEquals(PageResult.Outcome.FAILED, results.get(0).outcome());
            assertTrue(results.get(0).detail().contains("timed out"));
        } finally {
            release.countDown();
            server.stop(0);
        }
    }

    // #region Helper methods
    private static void redirect(HttpExchange exchange, String location) throws IOException {
        exchange.getResponseHeaders().set("Location", location);
        send(exchange, 302, "");
    }

    private static void html(HttpExchange exchange, int status, String content) throws IOException {
        exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
        send(exchange, status, content);
    }

    private static void send(HttpExchange exchange, int status, String content) throws IOException {
        try (exchange) {
            byte[] body = content.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, body.length == 0 ? -1 : body.length);
            if (body.length > 0) {
                exchange.getResponseBody().write(body);
            }
        }
    }
    // #endregion
}
