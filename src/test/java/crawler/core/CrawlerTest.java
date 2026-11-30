package crawler.core;

import crawler.core.interfaces.PageFetcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

/** Tests crawl scheduling with a fetcher that returns predetermined results. */
@Timeout(10)
class CrawlerTest {
    private static final URI START = URI.create("https://example.test/");
    private static final URI ABOUT = START.resolve("about");

    @Test
    void singlePageWithoutLinksReturnsOneSuccess() throws Exception {
        // Act
        var results = crawl(url -> PageResult.visited(url, List.of()));

        // Assert
        assertEquals(1, results.size());
        assertEquals(START, results.get(0).url());
        assertEquals(PageResult.Outcome.VISITED, results.get(0).outcome());
        assertTrue(results.get(0).links().isEmpty());
    }

    @Test
    void crawlsAllLinkedPages() throws Exception {
        // Arrange
        URI child = START.resolve("child");
        var responses = Map.of(
                START, PageResult.visited(START, List.of(ABOUT)),
                ABOUT, PageResult.visited(ABOUT, List.of(child)),
                child, PageResult.visited(child, List.of())
        );

        // Act
        var results = crawl(responses::get);

        // Assert
        assertEquals(List.of(START, ABOUT, child), results.stream().map(PageResult::url).toList());
        assertTrue(results.stream().allMatch(result -> result.outcome() == PageResult.Outcome.VISITED));
    }

    @Test
    void runsTwoFetchesConcurrentlyWithoutExceedingTheLimit() throws Exception {
        // Arrange
        var activeFetches = new AtomicInteger();
        var peakFetches = new AtomicInteger();
        var twoStarted = new CountDownLatch(2);
        var links = List.of(ABOUT, START.resolve("products"), START.resolve("contact"), START.resolve("help"));

        var crawler = new Crawler(url -> {
            if (url.equals(START)) {
                return PageResult.visited(url, links);
            }
            peakFetches.accumulateAndGet(activeFetches.incrementAndGet(), Math::max);
            try {
                // Hold the first two fetches until both have started.
                twoStarted.countDown();
                assertTrue(twoStarted.await(3, TimeUnit.SECONDS));
                return PageResult.visited(url, List.of());
            } finally {
                activeFetches.decrementAndGet();
            }
        });
        var results = new ArrayList<PageResult>();

        // Act
        assertFalse(crawler.crawl(START, 2, Long.MAX_VALUE, results::add));
        // Assert
        assertEquals(2, peakFetches.get());
        assertEquals(5, results.size());
    }

    @Test
    void stopsAtThePageLimit() throws Exception {
        // Arrange
        var fetchCount = new AtomicInteger();
        var crawler = new Crawler(url -> {
            fetchCount.incrementAndGet();
            return PageResult.visited(url, List.of(ABOUT, START.resolve("products"), START.resolve("contact")));
        });
        var results = new ArrayList<PageResult>();

        // Act
        assertTrue(crawler.crawl(START, 5, 2, results::add));
        // Assert
        assertEquals(2, fetchCount.get());
        assertEquals(2, results.size());
    }

    @Test
    void reportsNotFoundAndContinuesToTheNextPage() throws Exception {
        // Arrange
        URI missing = START.resolve("missing");
        var responses = Map.of(
                START, PageResult.visited(START, List.of(missing, ABOUT)),
                missing, PageResult.failed(missing, "HTTP 404"),
                ABOUT, PageResult.visited(ABOUT, List.of())
        );
        var crawler = new Crawler(responses::get);
        var results = new ArrayList<PageResult>();

        // Act
        // Use one worker so the missing page finishes first.
        assertFalse(crawler.crawl(START, 1, Long.MAX_VALUE, results::add));
        // Assert
        assertEquals(List.of(START, missing, ABOUT), results.stream().map(PageResult::url).toList());
        assertEquals(PageResult.Outcome.FAILED, results.get(1).outcome());
        assertTrue(results.get(1).detail().contains("404"));
        assertEquals(PageResult.Outcome.VISITED, results.get(2).outcome());
    }

    @Test
    void neverFetchesAnExternalLink() throws Exception {
        // Arrange
        URI external = URI.create("https://other.example.test/");
        // Act
        var results = crawl(url -> {
            assertEquals(START, url);
            return PageResult.visited(url, List.of(external));
        });

        // Assert
        assertEquals(1, results.size());
        assertEquals(List.of(external), results.get(0).links());
    }

    @Test
    void fetchesDuplicateLinksOnlyOnce() throws Exception {
        // Arrange and act
        var aboutFetches = new AtomicInteger();
        var results = crawl(url -> {
            if (url.equals(START)) {
                return PageResult.visited(url, List.of(ABOUT, ABOUT));
            }
            assertEquals(ABOUT, url);
            aboutFetches.incrementAndGet();
            return PageResult.visited(url, List.of(START));
        });

        // Assert
        assertEquals(1, aboutFetches.get());
        assertEquals(List.of(START, ABOUT), results.stream().map(PageResult::url).toList());
    }

    @Test
    void interruptionCancelsAnActiveWorker() throws Exception {
        var started = new CountDownLatch(1);
        // Arrange
        // Keep the worker active until it is interrupted.
        var stopped = new CountDownLatch(1);
        var crawler = new Crawler(url -> {
            started.countDown();
            try {
                new CountDownLatch(1).await();
                throw new AssertionError("Worker should have been interrupted");
            } finally {
                stopped.countDown();
            }
        });
        var outcome = new FutureTask<>(() ->
                assertThrows(InterruptedException.class,
                        () -> crawler.crawl(START, 1, Long.MAX_VALUE, ignored -> {})));
        var coordinator = new Thread(outcome);
        coordinator.start();
        try {
            assertTrue(started.await(3, TimeUnit.SECONDS));
            // Act
            coordinator.interrupt();
            // Assert
            outcome.get(3, TimeUnit.SECONDS);
            assertEquals(0, stopped.getCount());
        } finally {
            coordinator.interrupt();
        }
    }

    @Test
    void rejectsANullFetcher() {
        // Act and assert
        assertThrows(NullPointerException.class, () -> new Crawler((PageFetcher) null));
    }

    @Test
    void rejectsNullCrawlArguments() {
        // Arrange
        var crawler = new Crawler(url -> {
            throw new AssertionError("Invalid input must fail before fetching");
        });

        // Act and assert
        assertThrows(NullPointerException.class, () -> crawler.crawl(null, 1, 10, ignored -> {}));
        assertThrows(NullPointerException.class, () -> crawler.crawl(START, 1, 10, null));
    }

    // #region Helper methods
    private static List<PageResult> crawl(PageFetcher fetcher) throws Exception {
        var results = new ArrayList<PageResult>();
        assertFalse(new Crawler(fetcher).crawl(START, 2, Long.MAX_VALUE, results::add));
        return results;
    }
    // #endregion
}
