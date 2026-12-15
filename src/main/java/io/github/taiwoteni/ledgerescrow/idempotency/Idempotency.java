package io.github.taiwoteni.ledgerescrow.idempotency;

import io.github.taiwoteni.ledgerescrow.api.ApiException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.function.Supplier;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.json.JsonMapper;

/**
 * Makes a write safe to retry. The key is claimed in the same database transaction as the write itself, so
 * either both commit or neither does (see ADR 0004).
 *
 * <ul>
 *   <li>First request with a key: runs the operation and stores its response with the key.
 *   <li>Retry with the same key and body: returns the stored response, marked {@code Idempotent-Replayed:
 *       true}, without running the operation again.
 *   <li>Concurrent duplicate: Postgres makes the second insert wait for the first transaction, then replays
 *       its response; if the first rolled back, the second runs instead.
 *   <li>Same key with a different request: rejected with 422.
 * </ul>
 */
@Component
public class Idempotency {

    public static final String HEADER = "Idempotency-Key";
    public static final String REPLAYED_HEADER = "Idempotent-Replayed";

    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final TransactionTemplate tx;

    Idempotency(JdbcClient jdbc, JsonMapper json, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.json = json;
        this.tx = tx;
    }

    public record Result(HttpStatus status, Object body) {}

    public ResponseEntity<String> execute(String key, String operation, Object request, Supplier<Result> action) {
        if (key == null || key.isBlank() || key.length() > 200) {
            throw ApiException.badRequest("The " + HEADER + " header must be 1 to 200 characters.");
        }
        String requestHash = sha256(operation + "\n" + json.writeValueAsString(request));

        return tx.execute(status -> {
            int claimed =
                    jdbc.sql("""
                            insert into idempotency_keys (key, request_hash) values (:key, :hash)
                            on conflict (key) do nothing
                            """).param("key", key).param("hash", requestHash).update();

            if (claimed == 1) {
                Result result = action.get();
                String body = json.writeValueAsString(result.body());
                jdbc.sql(
                                "update idempotency_keys set response_status = :status, response_body = :body where key = :key")
                        .param("status", result.status().value())
                        .param("body", body)
                        .param("key", key)
                        .update();
                return respond(result.status().value(), body, false);
            }

            Stored stored = jdbc.sql(
                            "select request_hash, response_status, response_body from idempotency_keys where key = :key")
                    .param("key", key)
                    .query((rs, n) -> new Stored(
                            rs.getString("request_hash"), rs.getInt("response_status"), rs.getString("response_body")))
                    .single();
            if (!stored.requestHash().equals(requestHash)) {
                throw ApiException.unprocessable(
                        "Idempotency key reused",
                        "Key " + key + " was already used for a different request. Use a new key for a new request.");
            }
            return respond(stored.status(), stored.body(), true);
        });
    }

    private record Stored(String requestHash, int status, String body) {}

    private static ResponseEntity<String> respond(int status, String body, boolean replayed) {
        return ResponseEntity.status(status)
                .contentType(MediaType.APPLICATION_JSON)
                .header(REPLAYED_HEADER, Boolean.toString(replayed))
                .body(body);
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(digest);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is always available", e);
        }
    }
}
