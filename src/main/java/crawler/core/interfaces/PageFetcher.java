package crawler.core.interfaces;

import crawler.core.PageResult;

import java.io.IOException;
import java.net.URI;

/**
 * Defines how the crawler fetches one URL.
 * Multiple worker threads can call the same fetcher at the same time.
 */
@FunctionalInterface
public interface PageFetcher {
    /**
     * Fetches one URL. Any links in the result must be normalised HTTP or HTTPS URLs.
     *
     * @param url the normalised URL to fetch
     * @return the result for this URL
     */
    PageResult fetch(URI url) throws IOException, InterruptedException;
}
