package io.github.taiwoteni.ledgerescrow.api;

import static org.assertj.core.api.Assertions.assertThat;

import io.github.taiwoteni.ledgerescrow.IntegrationTest;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;

class ApiTest extends IntegrationTest {

    @Test
    void apiRequestsNeedTheApiKey() {
        assertThat(mvc.get().uri("/api/reconciliations/latest")).hasStatus(HttpStatus.UNAUTHORIZED);
        assertThat(mvc.get().uri("/api/reconciliations/latest").header("X-Api-Key", "wrong"))
                .hasStatus(HttpStatus.UNAUTHORIZED)
                .hasContentType(MediaType.APPLICATION_PROBLEM_JSON);
    }

    @Test
    void healthAndDocsAreOpen() {
        assertThat(mvc.get().uri("/actuator/health"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.status")
                .isEqualTo("UP");
        assertThat(mvc.get().uri("/v3/api-docs"))
                .hasStatusOk()
                .bodyJson()
                .extractingPath("$.paths")
                .asMap()
                .containsKeys("/api/transfers", "/api/escrows/{id}/{action}", "/api/reconciliations");
    }
}
