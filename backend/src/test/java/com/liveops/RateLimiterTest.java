package com.liveops;

import com.liveops.modules.shared.InMemoryRateLimiter;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.web.client.HttpClientErrorException;
import org.springframework.web.client.RestClient;

import static org.junit.jupiter.api.Assertions.*;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@TestPropertySource(properties = {
        "liveops.health-check-enabled=false",
        "liveops.outbox-relay-enabled=false",
        "liveops.sla-scheduler-enabled=false",
        "liveops.rate-limit.enabled=true",
        "liveops.rate-limit.requests-per-minute=2",
        "spring.datasource.url=jdbc:h2:mem:liveops_ratelimit_test;MODE=PostgreSQL;DATABASE_TO_LOWER=TRUE;DEFAULT_NULL_ORDERING=HIGH"
})
class RateLimiterTest {

    @LocalServerPort
    private int port;

    @Test
    void inMemoryRateLimiterEnforcesPerMinuteThreshold() {
        InMemoryRateLimiter limiter = new InMemoryRateLimiter();
        assertTrue(limiter.tryConsume("unit:key", 2).allowed());
        assertTrue(limiter.tryConsume("unit:key", 2).allowed());
        var third = limiter.tryConsume("unit:key", 2);
        assertFalse(third.allowed());
        assertEquals(0, third.remaining());
        assertTrue(third.retryAfterSeconds() >= 1);
    }

    @Test
    void authEndpointReturns429WhenRateLimitExceeded() {
        RestClient http = RestClient.builder().baseUrl("http://localhost:" + port).build();

        // First 2 requests consume the 2 req/min bucket (400 bad credentials is fine; filter runs before auth)
        for (int i = 0; i < 2; i++) {
            assertThrows(HttpClientErrorException.BadRequest.class, () ->
                    http.post().uri("/api/auth/login")
                            .contentType(MediaType.APPLICATION_JSON)
                            .body("{\"email\":\"nobody@acme.io\",\"password\":\"wrong\"}")
                            .retrieve()
                            .toBodilessEntity()
            );
        }

        // 3rd request within the same minute must be rejected with 429 Too Many Requests
        HttpClientErrorException tooMany = assertThrows(HttpClientErrorException.TooManyRequests.class, () ->
                http.post().uri("/api/auth/login")
                        .contentType(MediaType.APPLICATION_JSON)
                        .body("{\"email\":\"nobody@acme.io\",\"password\":\"wrong\"}")
                        .retrieve()
                        .toBodilessEntity()
        );
        assertEquals(HttpStatus.TOO_MANY_REQUESTS, tooMany.getStatusCode());
        assertNotNull(tooMany.getResponseHeaders().getFirst("Retry-After"));
    }
}
