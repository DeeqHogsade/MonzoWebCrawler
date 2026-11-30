package crawler.core;

import org.jsoup.Jsoup;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.util.LinkedHashSet;
import java.util.List;

/**
 * Uses Jsoup to find links in a page's HTML.
 * Each call creates its own HTML document and set of links.
 */
final class LinkExtractor {
    /**
     * Resolves links to absolute URLs and removes duplicates after normalisation.
     *
     * @param page the URL that provides the base for relative links
     * @param body the HTML response body as bytes
     * @return an unmodifiable list of links in the order in which they first occur
     * @throws IOException if Jsoup cannot read the HTML
     */
    List<URI> extract(URI page, byte[] body) throws IOException {
        var document = Jsoup.parse(new ByteArrayInputStream(body), null, page.toString());
        var links = new LinkedHashSet<URI>();
        for (var anchor : document.select("a[href]")) {
            if (!anchor.attr("href").isBlank()) {
                UrlPolicy.normalise(anchor.absUrl("href")).ifPresent(links::add);
            }
        }
        return List.copyOf(links);
    }
}
