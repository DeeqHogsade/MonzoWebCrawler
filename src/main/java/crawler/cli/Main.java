package crawler.cli;

import crawler.core.Crawler;
import crawler.core.PageResult;
import crawler.core.UrlPolicy;

import java.io.PrintStream;
import java.net.URI;
import java.time.Duration;
import java.util.EnumMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;

/** Reads the start URL, runs the crawler, and prints results and totals. */
public final class Main {
    private static final int MAX_WORKERS = 10;
    private static final long MAX_PAGES = Long.MAX_VALUE;
    private static final String USAGE =
            "Usage: java -jar monzo-crawler-1.0.0.jar <start-url>";

    private Main() {}

    public static void main(String[] args) {
        Thread coordinator = Thread.currentThread();
        var done = new CountDownLatch(1);
        var shutdown = new Thread(() -> {
            coordinator.interrupt();
            try {
                done.await(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "crawler-shutdown");
        Runtime.getRuntime().addShutdownHook(shutdown);
        int exit;
        try {
            exit = run(args, System.out, System.err);
        } finally {
            done.countDown();
        }
        System.exit(exit);
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length == 1 && args[0].equals("--help")) {
            out.println(USAGE);
            return 0;
        }
        if (args.length != 1) {
            err.println("Provide exactly one starting URL.");
            err.println(USAGE);
            return 2;
        }
        var seed = UrlPolicy.normalise(args[0]);
        if (seed.isEmpty()) {
            err.println("Provide an absolute HTTP(S) starting URL.");
            err.println(USAGE);
            return 2;
        }

        var counts = new EnumMap<PageResult.Outcome, Long>(PageResult.Outcome.class);
        try {
            var crawler = new Crawler(Duration.ofSeconds(10));
            boolean truncated = crawler.crawl(seed.get(), MAX_WORKERS, MAX_PAGES,
                    result -> {
                        counts.merge(result.outcome(), 1L, Long::sum);
                        print(result, out);
                    });
            printSummary(counts, truncated, out);
            if (truncated) {
                err.println("Page limit reached. The crawl is incomplete.");
            }
            return 0;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            err.println("Crawl interrupted.");
            return 130;
        } catch (ExecutionException e) {
            err.println("Crawler worker failed: " + e.getCause());
            return 1;
        }
    }

    private static void print(PageResult result, PrintStream out) {
        String label = switch (result.outcome()) {
            case VISITED -> "✓ Visited: ";
            case FAILED -> "✗ Failed: ";
            case REDIRECT -> "↪ Redirect: ";
            case SKIPPED -> "– Skipped: ";
        };
        out.println(label + result.url().toASCIIString());
        if (!result.detail().isEmpty()) {
            out.println("  " + result.detail().replaceAll("[\\p{Cntrl}]", " "));
        }
        var links = result.links().iterator();
        while (links.hasNext()) {
            URI link = links.next();
            out.println((links.hasNext() ? "  ├─ " : "  └─ ") + link.toASCIIString());
        }
        out.println();
    }

    private static void printSummary(EnumMap<PageResult.Outcome, Long> counts, boolean truncated, PrintStream out) {
        long total = counts.values().stream().mapToLong(Long::longValue).sum();
        out.println("─────────────────────────────────────");
        out.println(truncated ? "Crawl stopped at the page limit." : "Crawl complete!");
        out.println("  Total pages: " + total);
        boolean useColour = out == System.out && System.console() != null;
        String green = useColour ? "\u001B[32m" : "";
        String red = useColour ? "\u001B[31m" : "";
        String reset = useColour ? "\u001B[0m" : "";
        out.println(green + "  Successful: " + counts.getOrDefault(PageResult.Outcome.VISITED, 0L) + reset);
        out.println(red + "  Failed: " + counts.getOrDefault(PageResult.Outcome.FAILED, 0L) + reset);
        if (counts.containsKey(PageResult.Outcome.REDIRECT)) {
            out.println("  Redirected: " + counts.get(PageResult.Outcome.REDIRECT));
        }
        if (counts.containsKey(PageResult.Outcome.SKIPPED)) {
            out.println("  Skipped: " + counts.get(PageResult.Outcome.SKIPPED));
        }
    }
}
