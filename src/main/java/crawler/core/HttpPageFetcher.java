package crawler.core;

import crawler.core.interfaces.PageFetcher;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpResponse.BodySubscriber;
import java.net.http.HttpResponse.BodySubscribers;
import java.nio.ByteBuffer;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Flow;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Fetches one URL over HTTP and passes HTML to the link extractor.
 * Workers share the HTTP client and the timeout value.
 * The link extractor keeps each page's data in its own call.
 */
final class HttpPageFetcher implements PageFetcher {
    private static final int MAX_HTML_BYTES = 2 * 1024 * 1024;
    private final SendRequest sendRequest;
    private final Duration timeout;
    private final LinkExtractor extractor = new LinkExtractor();

    /**
     * Creates the HTTP client for this fetcher.
     *
     * @param timeout the time limit for connecting and receiving a response
     */
    HttpPageFetcher(Duration timeout) {
        this(timeout, HttpClient.newBuilder()
                .connectTimeout(timeout)
                // The crawler checks each redirect target before it schedules a request.
                .followRedirects(HttpClient.Redirect.NEVER)
                .build()::sendAsync);
    }

    /** Accepts a request sender so tests can supply responses without using the network. */
    HttpPageFetcher(Duration timeout, SendRequest sendRequest) {
        this.timeout = Objects.requireNonNull(timeout, "timeout");
        this.sendRequest = Objects.requireNonNull(sendRequest, "sendRequest");
    }

    /**
     * Fetches one URL and reports links, a redirect, a skipped response, or a failure.
     *
     * @param url the normalised URL to fetch
     * @return the result for this URL
     */
    @Override
    public PageResult fetch(URI url) throws IOException, InterruptedException {
        var request = HttpRequest.newBuilder(url)
                .timeout(timeout)
                .header("User-Agent", "MonzoTakeHomeCrawler/1.0")
                .header("Accept", "text/html, application/xhtml+xml")
                .GET().build();
        // Each request has its own response future and, for HTML, its own body buffer.
        var exchange = sendRequest.send(request, info ->
                successful(info.statusCode()) && isHtml(contentType(info.headers()))
                        ? new LimitedBody() : BodySubscribers.replacing((byte[]) null));
        HttpResponse<byte[]> response;
        try {
            // Wait for the headers and body within the same time limit.
            response = exchange.get(timeout.toNanos(), TimeUnit.NANOSECONDS);
        } catch (TimeoutException e) {
            exchange.cancel(true);
            return PageResult.failed(url, "Request timed out");
        } catch (InterruptedException e) {
            exchange.cancel(true);
            throw e;
        } catch (ExecutionException e) {
            Throwable cause = e.getCause();
            if (cause instanceof IOException failure) {
                throw failure;
            }
            throw new IOException("HTTP request failed: " + cause, cause);
        }

        int status = response.statusCode();
        if (status == 301 || status == 302 || status == 303 || status == 307 || status == 308) {
            return response.headers().firstValue("Location")
                    .filter(value -> !value.isBlank())
                    .flatMap(value -> UrlPolicy.resolve(url, value.strip()))
                    .map(target -> new PageResult(url, PageResult.Outcome.REDIRECT, List.of(target), "HTTP " + status))
                    .orElseGet(() -> PageResult.failed(url, "HTTP " + status + " with invalid or missing Location"));
        }
        if (!successful(status)) {
            return PageResult.failed(url, "HTTP " + status);
        }
        String type = contentType(response.headers());
        if (!isHtml(type)) {
            return new PageResult(url, PageResult.Outcome.SKIPPED, List.of(), "Non-HTML response");
        }
        return PageResult.visited(url, extractor.extract(url, response.body()));
    }

    private static boolean successful(int status) {
        return status >= 200 && status < 300;
    }

    private static String contentType(java.net.http.HttpHeaders headers) {
        return headers.firstValue("Content-Type").orElse("");
    }

    private static boolean isHtml(String contentType) {
        String mediaType = contentType.split(";", 2)[0].strip();
        return mediaType.equalsIgnoreCase("text/html") || mediaType.equalsIgnoreCase("application/xhtml+xml");
    }

    @FunctionalInterface
    interface SendRequest {
        CompletableFuture<HttpResponse<byte[]>> send(HttpRequest request, HttpResponse.BodyHandler<byte[]> handler);
    }

    /** Counts and buffers bytes for one HTML response. Stops the download above the byte limit. */
    private static final class LimitedBody implements BodySubscriber<byte[]> {
        private final BodySubscriber<byte[]> body = BodySubscribers.ofByteArray();
        private Flow.Subscription subscription;
        private long bytes;

        @Override
        public CompletionStage<byte[]> getBody() {
            return body.getBody();
        }

        @Override
        public void onSubscribe(Flow.Subscription subscription) {
            this.subscription = subscription;
            body.onSubscribe(subscription);
        }

        @Override
        public void onNext(List<ByteBuffer> buffers) {
            for (ByteBuffer buffer : buffers) {
                bytes += buffer.remaining();
                if (bytes > MAX_HTML_BYTES) {
                    subscription.cancel();
                    body.onError(new IOException("HTML response exceeds 2 MiB"));
                    return;
                }
            }
            body.onNext(buffers);
        }

        @Override
        public void onError(Throwable error) {
            body.onError(error);
        }

        @Override
        public void onComplete() {
            body.onComplete();
        }
    }
}
