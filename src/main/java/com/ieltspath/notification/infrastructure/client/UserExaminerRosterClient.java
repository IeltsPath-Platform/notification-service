package com.ieltspath.notification.infrastructure.client;

import com.ieltspath.commonresilience.CallKind;
import com.ieltspath.commonresilience.ResilientCall;
import com.ieltspath.commonsecurity.jwt.ServiceTokenIssuer;
import com.ieltspath.notification.application.ExaminerRoster;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpHeaders;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClient;

import java.time.Duration;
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
    private static final String SERVICE = "notification-service";

    private final RestClient restClient;
    private final ResilientCall resilientCall;
    private final ServiceTokenIssuer serviceTokens;

    @Autowired
    public UserExaminerRosterClient(RestClient.Builder builder,
                                    @Value("${notification.user.base-url:http://localhost:8085}") String userBaseUrl,
                                    ResilientCall resilientCall, ServiceTokenIssuer serviceTokens) {
        this(client(builder, userBaseUrl), resilientCall, serviceTokens);
    }

    UserExaminerRosterClient(RestClient restClient, ResilientCall resilientCall, ServiceTokenIssuer serviceTokens) {
        this.restClient = restClient;
        this.resilientCall = resilientCall;
        this.serviceTokens = serviceTokens;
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
                .header(HttpHeaders.AUTHORIZATION, serviceTokens.authorizationHeader(SERVICE))
                .retrieve()
                .body(IDS));
        return ids == null ? List.of() : ids;
    }
}
