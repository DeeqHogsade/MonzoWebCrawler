package crawler.core;

import crawler.core.interfaces.PageFetcher;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Objects;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * Queues URLs, starts a limited number of fetch jobs, and reports the results.
 * Uses a FIFO queue for BFS-style traversal.
 * With multiple workers, a fetch can start at a deeper level before all shallower fetches finish.
 * Only the coordinator changes the queue and the set of URLs already seen.
 */
public final class Crawler {
    private final PageFetcher fetcher;

    /**
     * Creates a crawler that fetches pages over HTTP.
     *
     * @param requestTimeout the time limit for an HTTP request
     */
    public Crawler(Duration requestTimeout) {
        this(new HttpPageFetcher(requestTimeout));
    }

    /**
     * Creates a crawler with the supplied fetcher.
     *
     * @param fetcher the object that fetches each page
     */
    Crawler(PageFetcher fetcher) {
        this.fetcher = Objects.requireNonNull(fetcher, "fetcher");
    }

    /**
     * Crawls the start host and sends each completed result to the caller.
     *
     * @param seed the start URL
     * @param concurrency the maximum number of fetch jobs in flight
     * @param maxPages the maximum number of URLs to submit
     * @param output the callback that receives each completed result
     * @return {@code true} if the page limit leaves URLs in the queue
     * @throws InterruptedException if the coordinator is interrupted
     * @throws ExecutionException if a worker fails without returning a result
     */
    public boolean crawl(URI seed, int concurrency, long maxPages, Consumer<PageResult> output)
            throws InterruptedException, ExecutionException {
        if (concurrency < 1 || maxPages < 1) {
            throw new IllegalArgumentException("Concurrency and page limit must be positive");
        }
        Objects.requireNonNull(seed, "seed");
        Objects.requireNonNull(output, "output");
        var start = UrlPolicy.normalise(seed.toString())
                .orElseThrow(() -> new IllegalArgumentException("Invalid starting URL"));

        var pending = new ArrayDeque<URI>();
        var seen = new HashSet<URI>();
        seen.add(start);
        pending.add(start);

        var pool = Executors.newFixedThreadPool(concurrency);
        var completions = new ExecutorCompletionService<PageResult>(pool);
        int inFlight = 0;
        long submitted = 0;
        try {
            while (inFlight > 0 || (!pending.isEmpty() && submitted < maxPages)) {
                // Clear the interrupt flag so cleanup can wait for the workers.
                if (Thread.interrupted()) {
                    throw new InterruptedException();
                }
                while (inFlight < concurrency && !pending.isEmpty() && submitted < maxPages) {
                    URI next = pending.remove();
                    completions.submit(() -> fetch(next));
                    inFlight++;
                    submitted++;
                }

                // A running job can return new links even when the URL queue is empty.
                PageResult result = completions.take().get();
                inFlight--;
                output.accept(result);
                for (URI link : result.links()) {
                    // Add only new links on the start host.
                    if (UrlPolicy.sameHost(start, link) && seen.add(link)) {
                        pending.add(link);
                    }
                }
            }
            return !pending.isEmpty();
        } finally {
            pool.shutdownNow();
            pool.awaitTermination(2, TimeUnit.SECONDS);
        }
    }

    /** Reports an I/O error as a failed page so the crawl can continue. */
    private PageResult fetch(URI url) throws InterruptedException {
        try {
            return fetcher.fetch(url);
        } catch (IOException e) {
            return PageResult.failed(url, e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }
}
