package io.github.taiwoteni.ledgerescrow.outbox;

import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Records an event in the same transaction as the change it describes. */
@Component
public class Outbox {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    Outbox(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void append(String aggregateType, UUID aggregateId, String eventType, Map<String, Object> payload) {
        jdbc.sql("""
                        insert into outbox_events (aggregate_type, aggregate_id, event_type, payload)
                        values (:type, :id, :event, cast(:payload as jsonb))
                        """)
                .param("type", aggregateType)
                .param("id", aggregateId)
                .param("event", eventType)
                .param("payload", json.writeValueAsString(payload))
                .update();
    }
}
