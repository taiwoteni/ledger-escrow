package io.github.taiwoteni.ledgerescrow;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.io.UnsupportedEncodingException;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.web.servlet.assertj.MockMvcTester;
import org.springframework.test.web.servlet.assertj.MvcTestResult;

/**
 * Base for integration tests: the whole app against a real PostgreSQL in a container. All subclasses share
 * one Spring context and one database. Tests never clean up (the journal is append-only by design), so each
 * test creates its own accounts and asserts only on those, plus global invariants that must always hold.
 */
@SpringBootTest(properties = {"ledger.api-key=" + IntegrationTest.API_KEY, "ledger.outbox.poll-interval-ms=3600000"})
@AutoConfigureMockMvc
@Import(TestcontainersConfiguration.class)
public abstract class IntegrationTest {

    public static final String API_KEY = "test-api-key";

    @Autowired
    protected MockMvcTester mvc;

    @Autowired
    protected JdbcClient jdbc;

    protected MvcTestResult post(String uri, String json) {
        return post(uri, json, UUID.randomUUID().toString());
    }

    protected MvcTestResult post(String uri, String json, String idempotencyKey) {
        return mvc.post()
                .uri(uri)
                .header("X-Api-Key", API_KEY)
                .header("Idempotency-Key", idempotencyKey)
                .contentType(MediaType.APPLICATION_JSON)
                .content(json)
                .exchange();
    }

    protected MvcTestResult get(String uri, Object... vars) {
        return mvc.get().uri(uri, vars).header("X-Api-Key", API_KEY).exchange();
    }

    protected static String body(MvcTestResult result) {
        try {
            return result.getResponse().getContentAsString();
        } catch (UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    protected static <T> T read(MvcTestResult result, String path) {
        return JsonPath.read(body(result), path);
    }

    protected String createAccount(String name) {
        MvcTestResult result = post("/api/accounts", "{\"name\": \"" + name + "\"}");
        assertThat(result).hasStatus(HttpStatus.CREATED);
        return read(result, "$.id");
    }

    protected void deposit(String accountId, long amount) {
        assertThat(post("/api/deposits", "{\"accountId\": \"" + accountId + "\", \"amount\": " + amount + "}"))
                .hasStatus(HttpStatus.CREATED);
    }

    protected MvcTestResult transfer(String from, String to, long amount) {
        return post(
                "/api/transfers",
                "{\"fromAccountId\": \"" + from + "\", \"toAccountId\": \"" + to + "\", \"amount\": " + amount + "}");
    }

    protected long balance(String accountId) {
        return jdbc.sql("select balance from accounts where id = :id")
                .param("id", UUID.fromString(accountId))
                .query(Long.class)
                .single();
    }

    protected long ledgerBalance(String accountId) {
        return jdbc.sql("""
                        select coalesce(sum(case direction when 'CREDIT' then amount else -amount end), 0)
                        from journal_entries where account_id = :id
                        """)
                .param("id", UUID.fromString(accountId))
                .query(Long.class)
                .single();
    }

    protected long entryCount(String accountId) {
        return jdbc.sql("select count(*) from journal_entries where account_id = :id")
                .param("id", UUID.fromString(accountId))
                .query(Long.class)
                .single();
    }
}
