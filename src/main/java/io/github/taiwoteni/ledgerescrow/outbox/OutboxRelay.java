package io.github.taiwoteni.ledgerescrow.outbox;

import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Publishes outbox events in order. There is no message broker in this project, so "publishing" is a structured
 * log line; swapping in Kafka or a webhook sender changes only {@link #publish}. Delivery is at-least-once: if
 * the process dies after publishing but before marking, the batch is published again.
 */
@Component
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH_SIZE = 100;

    private final JdbcClient jdbc;

    OutboxRelay(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Scheduled(fixedDelayString = "${ledger.outbox.poll-interval-ms}")
    void poll() {
        relayBatch();
    }

    /** Publishes up to one batch and returns how many events were sent. Safe to run on several instances. */
    @Transactional
    public int relayBatch() {
        List<Event> batch = jdbc.sql("""
                        select id, aggregate_type, aggregate_id, event_type, payload::text as payload
                        from outbox_events
                        where published_at is null
                        order by id
                        limit :limit
                        for update skip locked
                        """)
                .param("limit", BATCH_SIZE)
                .query((rs, n) -> new Event(
                        rs.getLong("id"),
                        rs.getString("aggregate_type"),
                        rs.getString("aggregate_id"),
                        rs.getString("event_type"),
                        rs.getString("payload")))
                .list();
        if (batch.isEmpty()) {
            return 0;
        }
        batch.forEach(this::publish);
        jdbc.sql("update outbox_events set published_at = now() where id in (:ids)")
                .param("ids", batch.stream().map(Event::id).toList())
                .update();
        return batch.size();
    }

    private void publish(Event event) {
        log.info(
                "event id={} type={} aggregate={}:{} payload={}",
                event.id(),
                event.type(),
                event.aggregateType(),
                event.aggregateId(),
                event.payload());
    }

    private record Event(long id, String aggregateType, String aggregateId, String type, String payload) {}
}
