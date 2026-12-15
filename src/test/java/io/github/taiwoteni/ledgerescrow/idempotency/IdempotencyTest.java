package io.github.taiwoteni.ledgerescrow.idempotency;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.taiwoteni.ledgerescrow.IntegrationTest;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

class IdempotencyTest extends IntegrationTest {

    @Test
    void aRetryReturnsTheSameResponseAndPostsOnce() {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 1_000);
        String key = UUID.randomUUID().toString();
        String json = transferJson(alice, bob, 400);

        MvcTestResult first = post("/api/transfers", json, key);
        MvcTestResult retry = post("/api/transfers", json, key);

        assertThat(first).hasStatus(HttpStatus.CREATED).hasHeader(Idempotency.REPLAYED_HEADER, "false");
        assertThat(retry).hasStatus(HttpStatus.CREATED).hasHeader(Idempotency.REPLAYED_HEADER, "true");
        assertThat(body(retry)).isEqualTo(body(first));
        assertThat(balance(alice)).isEqualTo(600);
        assertThat(balance(bob)).isEqualTo(400);
        assertThat(entryCount(bob)).isEqualTo(1);
    }

    @Test
    void reusingAKeyForADifferentRequestIsRejected() {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 1_000);
        String key = UUID.randomUUID().toString();

        assertThat(post("/api/transfers", transferJson(alice, bob, 100), key)).hasStatus(HttpStatus.CREATED);
        MvcTestResult reused = post("/api/transfers", transferJson(alice, bob, 200), key);

        assertThat(reused).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        assertThat(reused).bodyJson().extractingPath("$.title").isEqualTo("Idempotency key reused");
        assertThat(balance(bob)).isEqualTo(100);
    }

    @Test
    void aFailedRequestDoesNotBurnItsKey() {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        String key = UUID.randomUUID().toString();
        String json = transferJson(alice, bob, 500);

        assertThat(post("/api/transfers", json, key)).hasStatus(HttpStatus.UNPROCESSABLE_CONTENT);
        deposit(alice, 500);
        MvcTestResult retry = post("/api/transfers", json, key);

        assertThat(retry).hasStatus(HttpStatus.CREATED).hasHeader(Idempotency.REPLAYED_HEADER, "false");
        assertThat(balance(bob)).isEqualTo(500);
    }

    @Test
    void writesWithoutAKeyAreRejected() {
        MvcTestResult result = mvc.post()
                .uri("/api/accounts")
                .header("X-Api-Key", API_KEY)
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"name\": \"No key\"}")
                .exchange();

        assertThat(result).hasStatus(HttpStatus.BAD_REQUEST);
    }

    @Test
    void concurrentDuplicatesPostExactlyOnce() throws Exception {
        String alice = createAccount("Alice");
        String bob = createAccount("Bob");
        deposit(alice, 1_000);
        String key = UUID.randomUUID().toString();
        String json = transferJson(alice, bob, 250);
        int copies = 20;

        CountDownLatch start = new CountDownLatch(1);
        List<Callable<MvcTestResult>> calls = new ArrayList<>();
        for (int i = 0; i < copies; i++) {
            calls.add(() -> {
                start.await();
                return post("/api/transfers", json, key);
            });
        }
        List<MvcTestResult> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(copies)) {
            List<Future<MvcTestResult>> futures = new ArrayList<>();
            for (Callable<MvcTestResult> call : calls) {
                futures.add(pool.submit(call));
            }
            start.countDown();
            for (Future<MvcTestResult> future : futures) {
                results.add(future.get());
            }
        }

        assertThat(results).allSatisfy(r -> assertThat(r).hasStatus(HttpStatus.CREATED));
        assertThat(results.stream().map(IntegrationTest::body).distinct()).hasSize(1);
        assertThat(results.stream().filter(r -> "false".equals(r.getResponse().getHeader(Idempotency.REPLAYED_HEADER))))
                .hasSize(1);
        assertThat(balance(alice)).isEqualTo(750);
        assertThat(balance(bob)).isEqualTo(250);
        assertThat(entryCount(bob)).isEqualTo(1);
    }

    private static String transferJson(String from, String to, long amount) {
        return "{\"fromAccountId\": \"" + from + "\", \"toAccountId\": \"" + to + "\", \"amount\": " + amount + "}";
    }
}
