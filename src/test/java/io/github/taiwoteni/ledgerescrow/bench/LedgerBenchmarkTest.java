package io.github.taiwoteni.ledgerescrow.bench;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import io.github.taiwoteni.ledgerescrow.TestcontainersConfiguration;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * The number in the README: N transfers over HTTP from T client threads against A accounts, every tenth one
 * retried with the same idempotency key, then a full reconciliation. Run with {@code make bench}.
 *
 * <p>Sizes can be changed with -Dbench.transfers, -Dbench.threads and -Dbench.accounts.
 */
@Tag("bench")
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"ledger.api-key=" + LedgerBenchmarkTest.API_KEY, "ledger.outbox.poll-interval-ms=3600000"})
@Import(TestcontainersConfiguration.class)
class LedgerBenchmarkTest {

    static final String API_KEY = "bench-api-key";

    private static final int TRANSFERS = Integer.getInteger("bench.transfers", 10_000);
    private static final int THREADS = Integer.getInteger("bench.threads", 50);
    private static final int ACCOUNTS = Integer.getInteger("bench.accounts", 100);
    private static final int RETRY_EVERY = 10;
    private static final long OPENING_BALANCE = 1_000_000;
    private static final long SEED = 20261215L;

    @Autowired
    Environment environment;

    @Autowired
    JdbcClient jdbc;

    private final HttpClient http = HttpClient.newBuilder()
            .version(HttpClient.Version.HTTP_1_1)
            .connectTimeout(Duration.ofSeconds(5))
            .build();

    private String base;

    @Test
    void transfersUnderLoadKeepEveryInvariant() throws Exception {
        base = "http://localhost:" + environment.getProperty("local.server.port");

        List<String> accounts = new ArrayList<>();
        for (int i = 0; i < ACCOUNTS; i++) {
            String id = JsonPath.read(
                    send("/api/accounts", "{\"name\": \"Bench " + i + "\"}", newKey())
                            .body(),
                    "$.id");
            send("/api/deposits", "{\"accountId\": \"" + id + "\", \"amount\": " + OPENING_BALANCE + "}", newKey());
            accounts.add(id);
        }

        Random random = new Random(SEED);
        List<String> bodies = new ArrayList<>(TRANSFERS);
        for (int i = 0; i < TRANSFERS; i++) {
            int from = random.nextInt(ACCOUNTS);
            int to = (from + 1 + random.nextInt(ACCOUNTS - 1)) % ACCOUNTS;
            bodies.add("{\"fromAccountId\": \"" + accounts.get(from) + "\", \"toAccountId\": \"" + accounts.get(to)
                    + "\", \"amount\": " + (1 + random.nextInt(1_000)) + "}");
        }

        long[] latencies = new long[TRANSFERS];
        AtomicInteger created = new AtomicInteger();
        AtomicInteger replayed = new AtomicInteger();
        AtomicInteger failed = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        long began;
        long ended;
        try (ExecutorService pool = Executors.newFixedThreadPool(THREADS)) {
            List<Future<?>> futures = new ArrayList<>();
            for (int i = 0; i < TRANSFERS; i++) {
                int n = i;
                futures.add(pool.submit(() -> {
                    start.await();
                    String key = "bench-" + UUID.randomUUID();
                    long t0 = System.nanoTime();
                    HttpResponse<String> response = send("/api/transfers", bodies.get(n), key);
                    latencies[n] = System.nanoTime() - t0;
                    if (response.statusCode() == 201) {
                        created.incrementAndGet();
                    } else {
                        failed.incrementAndGet();
                    }
                    if (n % RETRY_EVERY == 0) {
                        HttpResponse<String> retry = send("/api/transfers", bodies.get(n), key);
                        if ("true"
                                        .equals(retry.headers()
                                                .firstValue("Idempotent-Replayed")
                                                .orElse(""))
                                && retry.body().equals(response.body())) {
                            replayed.incrementAndGet();
                        } else {
                            failed.incrementAndGet();
                        }
                    }
                    return null;
                }));
            }
            began = System.nanoTime();
            start.countDown();
            for (Future<?> future : futures) {
                future.get();
            }
            ended = System.nanoTime();
        }

        String report = send("/api/reconciliations", "{}", newKey()).body();
        boolean clean = ((List<?>) JsonPath.read(report, "$.drifts")).isEmpty()
                && ((Number) JsonPath.read(report, "$.balanceSum")).longValue() == 0
                && JsonPath.read(report, "$.totalDebits")
                        .toString()
                        .equals(JsonPath.read(report, "$.totalCredits").toString());

        long total = 0;
        for (String id : accounts) {
            total += jdbc.sql("select balance from accounts where id = :id")
                    .param("id", UUID.fromString(id))
                    .query(Long.class)
                    .single();
        }
        long transferTransactions = jdbc.sql("select count(*) from journal_transactions where kind = 'TRANSFER'")
                .query(Long.class)
                .single();

        double seconds = (ended - began) / 1e9;
        long[] sorted = latencies.clone();
        Arrays.sort(sorted);
        String result = String.format(
                Locale.ROOT,
                """
                | Measure | Result |
                | --- | --- |
                | Transfers | %,d from %d client threads across %d accounts |
                | Retries (same idempotency key) | %,d, all replayed without a second posting |
                | Succeeded / failed | %,d / %d |
                | Throughput | %,.0f transfers per second (%.1f s wall clock) |
                | Latency p50 / p95 / p99 | %.1f / %.1f / %.1f ms |
                | Journal transfer transactions | %,d (one per success) |
                | Money conserved | %s (%,d of %,d) |
                | Reconciliation | %s |
                """,
                TRANSFERS,
                THREADS,
                ACCOUNTS,
                replayed.get(),
                created.get(),
                failed.get(),
                TRANSFERS / seconds,
                seconds,
                percentile(sorted, 50),
                percentile(sorted, 95),
                percentile(sorted, 99),
                transferTransactions,
                total == ACCOUNTS * OPENING_BALANCE ? "yes" : "NO",
                total,
                ACCOUNTS * OPENING_BALANCE,
                clean ? "clean: zero drift" : "DRIFT FOUND");
        System.out.println("\n" + result);
        Files.writeString(Path.of("target", "bench-result.md"), result);

        assertThat(failed.get()).isZero();
        assertThat(created.get()).isEqualTo(TRANSFERS);
        assertThat(replayed.get()).isEqualTo((TRANSFERS + RETRY_EVERY - 1) / RETRY_EVERY);
        assertThat(transferTransactions).isEqualTo(TRANSFERS);
        assertThat(total).isEqualTo(ACCOUNTS * OPENING_BALANCE);
        assertThat(clean).isTrue();
    }

    private HttpResponse<String> send(String path, String json, String key) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder(URI.create(base + path))
                .header("Content-Type", "application/json")
                .header("X-Api-Key", API_KEY)
                .header("Idempotency-Key", key)
                .POST(HttpRequest.BodyPublishers.ofString(json))
                .build();
        return http.send(request, HttpResponse.BodyHandlers.ofString());
    }

    private static String newKey() {
        return UUID.randomUUID().toString();
    }

    private static double percentile(long[] sortedNanos, int p) {
        int index = (int) Math.ceil(p / 100.0 * sortedNanos.length) - 1;
        return sortedNanos[Math.max(0, index)] / 1e6;
    }
}
