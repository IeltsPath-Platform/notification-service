package com.ieltspath.notification.infrastructure.client;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.ieltspath.commonresilience.ResilientCall;
import com.ieltspath.commonsecurity.config.InternalJwtProperties;
import com.ieltspath.commonsecurity.jwt.ServiceTokenIssuer;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withServerError;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

class UserExaminerRosterClientTest {
    private static final Instant NOW = Instant.parse("2026-12-10T03:05:00Z");
    private final InternalJwtProperties properties = new InternalJwtProperties("urn:test:gateway",
            Base64.getEncoder().encodeToString("test-only-internal-jwt-signing-key-32b".getBytes(StandardCharsets.UTF_8)));

    @Test
    void readsTheIdsWithAShortLivedServiceTokenOfTheLeastRole() throws Exception {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://user-service");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        UUID first = UUID.randomUUID(), second = UUID.randomUUID();
        server.expect(requestTo("http://user-service/internal/users/examiner-ids")).andExpect(method(HttpMethod.GET))
                .andExpect(request -> {
                    String header = request.getHeaders().getFirst(HttpHeaders.AUTHORIZATION);
                    assertTrue(header != null && header.startsWith("Bearer "));
                    JsonNode claims = new ObjectMapper().readTree(Base64.getUrlDecoder().decode(header.split("\\.")[1]));
                    assertEquals("urn:test:gateway", claims.get("iss").asText());
                    assertEquals(List.of("CUSTOMER"), List.of(claims.get("roles").get(0).asText()));
                    assertEquals(300, claims.get("exp").asLong() - claims.get("iat").asLong());
                })
                .andRespond(withSuccess("[\"" + first + "\",\"" + second + "\"]", MediaType.APPLICATION_JSON));
        var client = new UserExaminerRosterClient(builder.build(), ResilientCall.isolatedDefault(),
                new ServiceTokenIssuer(properties, Clock.fixed(NOW, ZoneOffset.UTC)));

        assertEquals(List.of(first, second), client.activeExaminerIds());
        server.verify();
    }

    @Test
    void aFailureOfUserServiceReachesTheJob() {
        RestClient.Builder builder = RestClient.builder().baseUrl("http://user-service");
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).ignoreExpectOrder(true).build();
        server.expect(org.springframework.test.web.client.ExpectedCount.manyTimes(),
                requestTo("http://user-service/internal/users/examiner-ids")).andRespond(withServerError());
        var client = new UserExaminerRosterClient(builder.build(), ResilientCall.isolatedDefault(),
                new ServiceTokenIssuer(properties, Clock.fixed(NOW, ZoneOffset.UTC)));

        assertThrows(RuntimeException.class, client::activeExaminerIds);
    }
}
