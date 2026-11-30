# Single-host web crawler

A Java command-line app that starts from one URL, follows links on the starting hostname, and reports what it finds.

## Quick start

Use Java 17 or later and Maven. From the folder containing `pom.xml`, run:

```sh
mvn clean package
java -jar target/monzo-crawler-1.0.0.jar https://crawlme.monzo.com/
```

Pass one absolute HTTP or HTTPS URL. Use `--help` to see the usage or press `Ctrl+C` to stop a crawl.

## Project at a glance

```text
pom.xml                         Maven build
src/
├── main/java/crawler/
│   ├── cli/                    Command-line entry point and output
│   └── core/                   Crawl scheduling, fetching, and URL handling
└── test/java/crawler/
    ├── cli/                    Local HTTP integration tests
    └── core/                   Unit tests
```

## From discovery to completion

For a crawl starting at `crawlme.monzo.com`, a link to `community.monzo.com` can appear in the output. It never enters the fetch queue. The same hostname check applies to redirect targets before the crawler requests them.

```mermaid
flowchart TD
    A(["Start URL"]) --> B

    subgraph Coordinator["Crawler Coordinator - Single Owner of State"]
        B["Schedule work and process results"]
        Q[("Pending URLs - FIFO Queue")]
        S[("Seen URLs - HashSet")]
        I["In-flight task count"]

        B <-->|Enqueue / Dequeue| Q
        B <-->|Check / Mark Seen| S
        B <-->|Track Active Tasks| I
    end

    B -->|"Submit up to N tasks"| W

    subgraph Workers["Bounded Worker Execution"]
        W["Fixed Thread Pool"]
        W --> F["HTTP Page Fetcher"]
        F --> P["HTML Link Extractor"]
        P --> R["Page Result"]
    end

    R -->|"Next completed task"| B

    B -->|"Print URL and discovered links"| O["Console Output"]
    B -->|"Pending empty AND In-flight = 0"| D(["Crawl Complete"])
```

| Component | Responsibility |
|---|---|
| [CLI](src/main/java/crawler/cli/Main.java) | Validates the start URL, prints results as they arrive, and counts outcomes. |
| [Coordinator](src/main/java/crawler/core/Crawler.java) | Owns the waiting queue and the set of URLs already seen. It dispatches jobs and queues new same-host links as workers finish. |
| [HTTP fetcher](src/main/java/crawler/core/HttpPageFetcher.java) | Fetches one URL, checks the HTTP response, and gives HTML to Jsoup through the [link extractor](src/main/java/crawler/core/LinkExtractor.java). Automatic redirects are disabled. |
| [URL policy](src/main/java/crawler/core/UrlPolicy.java) | Defines URL identity and scope. It removes fragments and preserves queries, explicit ports, and non-root trailing slashes. |

1. The CLI validates and normalises the starting URL. The coordinator records it in the seen set and adds it to the queue.
2. The coordinator submits queued URLs up to the worker limit. Each worker fetches one URL and returns an immutable page result with its outcome and any links found.
3. As each job finishes, the coordinator passes its result to the CLI for printing.
4. The coordinator checks each discovered URL against the starting hostname and the seen set. It records new in-scope URLs before queueing them. Only the coordinator changes the queue and seen set.
5. The crawl finishes when the queue is empty and all in-flight results have been collected. If the page limit leaves URLs waiting, the CLI reports an incomplete crawl.

The queue is first-in, first-out, which gives the crawl **BFS-style traversal**. With concurrent workers, a deeper page can start while a shallower page is still fetching.

## Reading the console

A `Visited` line identifies the page the crawler fetched and parsed. The indented URLs are links found on that page.

```text
✓ Visited: https://example.test/
  ├─ https://example.test/about
  └─ https://other.test/contact
```

The summary counts all processed URLs under `Total pages`. `Successful` counts parsed HTML pages. Failed, redirected, and skipped responses have their own outcomes. A failed page can leave some of its links undiscovered, while the crawler continues with the other URLs it has found.

## Resource limits and scope

The starting URL is the only crawl argument. To change a resource limit, edit the source and rebuild the JAR.

| Limit | Where to change it | Default and effect |
|---|---|---|
| Worker count | `MAX_WORKERS` in [`Main.java`](src/main/java/crawler/cli/Main.java) | `10` page jobs in flight. This bounds concurrent work. Request frequency also depends on response time. |
| Page count | `MAX_PAGES` in `Main.java` | `Long.MAX_VALUE` gives an effectively uncapped run. A smaller positive value limits the number of submitted URLs, including redirects and failures. |
| HTTP timeout | `Duration.ofSeconds(10)` in the `Crawler` constructor call in `Main.java` | Ten seconds per request, including body download. A timed-out URL is reported as failed. |
| HTML body size | `MAX_HTML_BYTES` in [`HttpPageFetcher.java`](src/main/java/crawler/core/HttpPageFetcher.java) | 2 MiB per HTML or XHTML response. A larger limit lets the crawler parse bigger pages and increases memory use per worker. Update the error message and size-limit test if you change it. |

### Example limited crawl

In `Main.java`, set two workers and a limit of 25 submitted URLs.

```java
private static final int MAX_WORKERS = 2;
private static final long MAX_PAGES = 25;
```

Rebuild and run from the project root.

```sh
mvn package
java -jar target/monzo-crawler-1.0.0.jar https://crawlme.monzo.com/
```

The crawler submits at most 25 URLs and waits for jobs already started. If URLs remain queued, the summary reports that the crawl stopped at the page limit.

**Crawl scope.** The starting URL determines the exact hostname. The crawler discovers URLs through links in returned HTML and through eligible redirects. It does not run JavaScript or discover unlinked pages. The queue and seen set stay in memory. The app has no request-rate limiter, automatic retries, `robots.txt` handling, or saved progress. Jsoup detects encoding from the response body and falls back to UTF-8. A different encoding declared only in the HTTP header may be decoded incorrectly.

## Verify locally

```sh
mvn test
```

Unit tests in `src/test/java/crawler/core` use fake fetchers and responses to exercise scheduling, concurrency, cancellation, HTTP outcomes, and URL rules. The integration suite in `src/test/java/crawler/cli` uses a local HTTP server to check the complete request-to-output flow. The tests make no requests to public websites.

## Common issues

- **The start URL is rejected.** Pass a full URL such as `https://crawlme.monzo.com/`. A hostname on its own is missing the scheme.
- **Java reports `Unable to access jarfile`.** Run `mvn package` in the folder containing `pom.xml`, then run the JAR from that same folder.
- **A page returns `404` or times out.** The crawler reports that URL as failed and continues with other URLs it has already found. Links from the failed page may remain undiscovered.
