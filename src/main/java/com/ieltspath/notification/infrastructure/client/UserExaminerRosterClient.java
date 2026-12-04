package com.ieltspath.notification.infrastructure.client;

import com.ieltspath.commonresilience.CallKind;
import com.ieltspath.commonresilience.ResilientCall;
import com.ieltspath.commonsecurity.config.InternalJwtProperties;
import com.ieltspath.commonsecurity.jwt.HmacKeyFactory;
import com.ieltspath.notification.application.ExaminerRoster;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.jwk.JWKSet;
import com.nimbusds.jose.jwk.OctetSequenceKey;
import com.nimbusds.jose.jwk.source.ImmutableJWKSet;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Reads the active examiners from user-service for the digest job. A job has no caller whose token could be passed on,
 * so the call carries a short-lived internal token in Notification's own name with the least role, as Assessment's
 * scheduled workers do. A failure is thrown to the job, which then skips its run.
 */
@Component
public class UserExaminerRosterClient implements ExaminerRoster {
    private static final ParameterizedTypeReference<List<UUID>> IDS = new ParameterizedTypeReference<>() { };
    private static final String SERVICE_SUBJECT =
            UUID.nameUUIDFromBytes("notification-service".getBytes(StandardCharsets.UTF_8)).toString();

    private final RestClient restClient;
    private final ResilientCall resilientCall;
    private final InternalJwtProperties properties;
    private final JwtEncoder encoder;
    private final Clock clock;

    @Autowired
    public UserExaminerRosterClient(RestClient.Builder builder,
                                    @Value("${notification.user.base-url:http://localhost:8085}") String userBaseUrl,
                                    ResilientCall resilientCall, InternalJwtProperties properties) {
        this(client(builder, userBaseUrl), resilientCall, properties, Clock.systemUTC());
    }

    UserExaminerRosterClient(RestClient restClient, ResilientCall resilientCall, InternalJwtProperties properties,
                             Clock clock) {
        this.restClient = restClient;
        this.resilientCall = resilientCall;
        this.properties = properties;
        this.clock = clock;
        OctetSequenceKey key = new OctetSequenceKey.Builder(
                HmacKeyFactory.secretKey(properties.internalJwtSecret(), "app.auth.internal-jwt-secret"))
                .algorithm(JWSAlgorithm.HS256).build();
        this.encoder = new NimbusJwtEncoder(new ImmutableJWKSet<>(new JWKSet(key)));
    }

    private static RestClient client(RestClient.Builder builder, String userBaseUrl) {
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout(Duration.ofSeconds(2));
        requestFactory.setReadTimeout(Duration.ofSeconds(5));
        return builder.requestFactory(requestFactory).baseUrl(userBaseUrl).build();
    }

    @Override
    public List<UUID> activeExaminerIds() {
        List<UUID> ids = resilientCall.call("user", CallKind.READ, () -> restClient.get()
                .uri("/internal/users/examiner-ids")
                .header(HttpHeaders.AUTHORIZATION, serviceToken())
                .retrieve()
                .body(IDS));
        return ids == null ? List.of() : ids;
    }

    private String serviceToken() {
        Instant now = clock.instant();
        JwtClaimsSet claims = JwtClaimsSet.builder().issuer(properties.internalJwtIssuer()).subject(SERVICE_SUBJECT)
                .issuedAt(now).expiresAt(now.plus(Duration.ofMinutes(5))).claim("roles", List.of("CUSTOMER")).build();
        return "Bearer " + encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }
}
