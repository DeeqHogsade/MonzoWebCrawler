package crawler.core;

import java.net.URI;
import java.util.Optional;

/** Validates, normalizes and enforces exact-host scope for URL crawling. */
public final class UrlPolicy {
    private UrlPolicy() {}

    /**
     * Checks a URL and puts it in a standard form for the crawl.
     * Removes the fragment and adds a slash if the path is empty.
     *
     * @param url the HTTP or HTTPS URL to check
     * @return the normalised URI, or an empty result if the crawler rejects the URL
     */
    public static Optional<URI> normalise(String url) {
        try {
            URI uri = URI.create(url.strip());
            String scheme = uri.getScheme();
            boolean webUrl = "http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme);
            if (!webUrl || uri.getHost() == null || uri.getRawUserInfo() != null || uri.getPort() > 65535) {
                return Optional.empty();
            }

            // URI.normalize can also collapse repeated slashes, which servers may distinguish.
            if (!uri.getRawPath().contains("//")) {
                uri = uri.normalize();
            }
            // Edit the URI text to keep the original encoding of the path and query.
            String address = uri.toString();
            int fragmentStart = address.indexOf('#');
            if (fragmentStart >= 0) {
                address = address.substring(0, fragmentStart);
            }
            if (uri.getRawPath().isEmpty()) {
                int queryStart = address.indexOf('?');
                address = queryStart < 0 ? address + "/"
                        : address.substring(0, queryStart) + "/" + address.substring(queryStart);
            }
            return Optional.of(URI.create(address));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * Compares the host names of the start URL and the candidate URL.
     * The comparison ignores differences in letter case.
     *
     * @param seed the start URL of the crawl
     * @param candidate the URL to check
     * @return {@code true} if the host names match
     */
    static boolean sameHost(URI seed, URI candidate) {
        return seed.getHost().equalsIgnoreCase(candidate.getHost());
    }

    /**
     * Uses the base URL to get an absolute URL for the redirect target.
     *
     * @param base the URL that returned the redirect
     * @param reference the redirect target from the Location header
     * @return the normalised target URI, or an empty result if the crawler rejects the target
     */
    static Optional<URI> resolve(URI base, String reference) {
        try {
            URI target = URI.create(reference);
            if (reference.startsWith("?")) {
                String baseUrl = base.toString();
                int queryStart = baseUrl.indexOf('?');
                String baseWithoutQuery = queryStart < 0 ? baseUrl : baseUrl.substring(0, queryStart);
                return normalise(baseWithoutQuery + reference);
            }
            return normalise(base.resolve(target).toString());
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
