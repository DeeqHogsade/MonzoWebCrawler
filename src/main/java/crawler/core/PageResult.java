package crawler.core;

import java.net.URI;
import java.util.List;

/**
 * Stores the result of processing one URL.
 *
 * @param url the URL the worker processed
 * @param outcome the status of the result
 * @param links the links found on the page or the redirect target
 * @param detail extra information about the result, such as an HTTP error
 */
public record PageResult(URI url, Outcome outcome, List<URI> links, String detail) {
    /** Identifies a parsed page, a redirect, a skipped response, or a failure. */
    public enum Outcome { VISITED, REDIRECT, SKIPPED, FAILED }

    public PageResult {
        // Keep an unmodifiable copy so later changes to the input list do not affect the result.
        links = List.copyOf(links);
    }

    static PageResult visited(URI url, List<URI> links) {
        return new PageResult(url, Outcome.VISITED, links, "");
    }

    static PageResult failed(URI url, String detail) {
        return new PageResult(url, Outcome.FAILED, List.of(), detail);
    }
}
