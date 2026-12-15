package io.github.taiwoteni.ledgerescrow.escrow;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.taiwoteni.ledgerescrow.IntegrationTest;
import io.github.taiwoteni.ledgerescrow.outbox.OutboxRelay;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

class EscrowTest extends IntegrationTest {

    @Autowired
    OutboxRelay relay;

    @Test
    void happyPathMovesMoneyBuyerToHoldingToSeller() {
        String buyer = createAccount("Buyer");
        String seller = createAccount("Seller");
        deposit(buyer, 10_000);
        String escrow = createEscrow(buyer, seller, 4_000);
        String holding = read(get("/api/escrows/{id}", escrow), "$.holdingAccountId");

        act(escrow, "fund", HttpStatus.OK);
        assertThat(balance(buyer)).isEqualTo(6_000);
        assertThat(balance(holding)).isEqualTo(4_000);

        act(escrow, "ship", HttpStatus.OK);
        act(escrow, "deliver", HttpStatus.OK);
        MvcTestResult released = act(escrow, "release", HttpStatus.OK);

        assertThat(released).bodyJson().extractingPath("$.state").isEqualTo("RELEASED");
        List<String> states = read(released, "$.history[*].toState");
        assertThat(states).containsExactly("CREATED", "FUNDED", "IN_TRANSIT", "DELIVERED", "RELEASED");
        assertThat(balance(buyer)).isEqualTo(6_000);
        assertThat(balance(holding)).isZero();
        assertThat(balance(seller)).isEqualTo(4_000);
    }

    @Test
    void aDisputeCanEndInARefund() {
        String buyer = createAccount("Buyer");
        String seller = createAccount("Seller");
        deposit(buyer, 1_000);
        String escrow = createEscrow(buyer, seller, 1_000);

        act(escrow, "fund", HttpStatus.OK);
        act(escrow, "ship", HttpStatus.OK);
        act(escrow, "dispute", HttpStatus.OK);
        act(escrow, "refund", HttpStatus.OK);

        assertThat(balance(buyer)).isEqualTo(1_000);
        assertThat(balance(seller)).isZero();
    }

    @Test
    void anIllegalActionIsRejectedWithTheAllowedOnes() {
        String buyer = createAccount("Buyer");
        String seller = createAccount("Seller");
        deposit(buyer, 1_000);
        String escrow = createEscrow(buyer, seller, 500);

        MvcTestResult result = act(escrow, "release", HttpStatus.CONFLICT);

        assertThat(result).bodyJson().extractingPath("$.state").isEqualTo("CREATED");
        assertThat(result)
                .bodyJson()
                .extractingPath("$.allowedActions")
                .asArray()
                .containsExactly("fund");
        assertThat(balance(buyer)).isEqualTo(1_000);
        assertThat(balance(seller)).isZero();
    }

    @Test
    void fundingWithoutEnoughMoneyLeavesTheEscrowUntouched() {
        String buyer = createAccount("Buyer");
        String seller = createAccount("Seller");
        deposit(buyer, 100);
        String escrow = createEscrow(buyer, seller, 500);

        act(escrow, "fund", HttpStatus.UNPROCESSABLE_CONTENT);

        assertThat(get("/api/escrows/{id}", escrow))
                .bodyJson()
                .extractingPath("$.state")
                .isEqualTo("CREATED");
        assertThat(balance(buyer)).isEqualTo(100);
    }

    @Test
    void unknownActionsAndEscrowsAreNotFound() {
        assertThat(post("/api/escrows/" + UUID.randomUUID() + "/fund", "{}")).hasStatus(HttpStatus.NOT_FOUND);
        String buyer = createAccount("Buyer");
        String seller = createAccount("Seller");
        String escrow = createEscrow(buyer, seller, 10);
        assertThat(post("/api/escrows/" + escrow + "/teleport", "{}")).hasStatus(HttpStatus.NOT_FOUND);
    }

    @Test
    void racingReleaseAndRefundSettleExactlyOnce() throws Exception {
        String buyer = createAccount("Buyer");
        String seller = createAccount("Seller");
        deposit(buyer, 1_000);
        String escrow = createEscrow(buyer, seller, 1_000);
        act(escrow, "fund", HttpStatus.OK);
        act(escrow, "ship", HttpStatus.OK);
        act(escrow, "dispute", HttpStatus.OK);

        int attempts = 20;
        CountDownLatch start = new CountDownLatch(1);
        List<MvcTestResult> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(attempts)) {
            List<Future<MvcTestResult>> futures = new ArrayList<>();
            for (int i = 0; i < attempts; i++) {
                String action = i % 2 == 0 ? "release" : "refund";
                futures.add(pool.submit(() -> {
                    start.await();
                    return post("/api/escrows/" + escrow + "/" + action, "{}");
                }));
            }
            start.countDown();
            for (Future<MvcTestResult> future : futures) {
                results.add(future.get());
            }
        }

        long succeeded =
                results.stream().filter(r -> r.getResponse().getStatus() == 200).count();
        long conflicts =
                results.stream().filter(r -> r.getResponse().getStatus() == 409).count();
        assertThat(succeeded).isEqualTo(1);
        assertThat(conflicts).isEqualTo(attempts - 1);
        assertThat(balance(buyer) + balance(seller)).isEqualTo(1_000);
        assertThat(balance(read(get("/api/escrows/{id}", escrow), "$.holdingAccountId")))
                .isZero();
    }

    @Test
    void everyTransitionWritesAnOutboxEventThatGetsRelayed() {
        String buyer = createAccount("Buyer");
        String seller = createAccount("Seller");
        deposit(buyer, 300);
        String escrow = createEscrow(buyer, seller, 300);
        act(escrow, "fund", HttpStatus.OK);

        List<String> events = jdbc.sql("select event_type from outbox_events where aggregate_id = :id order by id")
                .param("id", UUID.fromString(escrow))
                .query(String.class)
                .list();
        assertThat(events).containsExactly("EscrowCreated", "EscrowFunded");

        while (relay.relayBatch() > 0) {
            // drain everything waiting, including events from other tests
        }
        long unpublished = jdbc.sql(
                        "select count(*) from outbox_events where aggregate_id = :id and published_at is null")
                .param("id", UUID.fromString(escrow))
                .query(Long.class)
                .single();
        assertThat(unpublished).isZero();
    }

    private String createEscrow(String buyer, String seller, long amount) {
        MvcTestResult result = post(
                "/api/escrows",
                "{\"buyerAccountId\": \"" + buyer + "\", \"sellerAccountId\": \"" + seller + "\", \"amount\": " + amount
                        + "}");
        assertThat(result).hasStatus(HttpStatus.CREATED);
        assertThat(result).bodyJson().extractingPath("$.state").isEqualTo("CREATED");
        return read(result, "$.id");
    }

    private MvcTestResult act(String escrow, String action, HttpStatus expected) {
        MvcTestResult result = post("/api/escrows/" + escrow + "/" + action, "{}");
        assertThat(result).hasStatus(expected);
        return result;
    }
}
