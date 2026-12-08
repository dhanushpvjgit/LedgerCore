package dev.dhanush.ledgercore.security;

import dev.dhanush.ledgercore.support.PostgresIntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.util.UUID;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

/** The documented role matrix, checked endpoint by endpoint. */
@Testcontainers(disabledWithoutDocker = true)
@AutoConfigureMockMvc
class SecurityRoleMatrixTest extends PostgresIntegrationTestBase {

    @Autowired MockMvc mockMvc;

    private final String someId = UUID.randomUUID().toString();

    private int status(String role, HttpMethod method, String path) throws Exception {
        MockHttpServletRequestBuilder builder = request(method, path)
                .header("Idempotency-Key", "k-" + UUID.randomUUID())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{}");
        if (role != null) {
            RequestPostProcessor token = jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role));
            builder = builder.with(token);
        }
        return mockMvc.perform(builder).andReturn().getResponse().getStatus();
    }

    private void forbidden(String role, HttpMethod method, String path) throws Exception {
        assertThat(status(role, method, path)).as(role + " " + method + " " + path).isEqualTo(403);
    }

    private void allowed(String role, HttpMethod method, String path) throws Exception {
        int status = status(role, method, path);
        assertThat(status == 401 || status == 403).as(role + " " + method + " " + path + " -> " + status).isFalse();
    }

    @Test
    void anonymousCallersAreRejected() throws Exception {
        assertThat(status(null, HttpMethod.GET, "/api/v1/accounts")).isEqualTo(401);
        assertThat(status(null, HttpMethod.POST, "/api/v1/transfers")).isEqualTo(401);
    }

    @Test
    void customerCanReadAccountsAndTransferButNothingElse() throws Exception {
        allowed("CUSTOMER", HttpMethod.GET, "/api/v1/accounts");
        allowed("CUSTOMER", HttpMethod.GET, "/api/v1/accounts/" + someId + "/balance");
        allowed("CUSTOMER", HttpMethod.GET, "/api/v1/transfers/" + someId);
        allowed("CUSTOMER", HttpMethod.POST, "/api/v1/transfers");

        forbidden("CUSTOMER", HttpMethod.GET, "/api/v1/journal-entries/" + someId);
        forbidden("CUSTOMER", HttpMethod.GET, "/api/v1/reconciliation/runs");
        forbidden("CUSTOMER", HttpMethod.POST, "/api/v1/reconciliation/runs");
        forbidden("CUSTOMER", HttpMethod.POST, "/api/v1/accounts");
        forbidden("CUSTOMER", HttpMethod.POST, "/api/v1/journal-entries");
        forbidden("CUSTOMER", HttpMethod.PATCH, "/api/v1/accounts/" + someId + "/deactivate");
        forbidden("CUSTOMER", HttpMethod.POST, "/api/v1/transfers/" + someId + "/compensate");
    }

    @Test
    void auditorCanReadAndReconcileButCannotChangeMoney() throws Exception {
        allowed("AUDITOR", HttpMethod.GET, "/api/v1/accounts");
        allowed("AUDITOR", HttpMethod.GET, "/api/v1/journal-entries/" + someId);
        allowed("AUDITOR", HttpMethod.GET, "/api/v1/reconciliation/runs");
        allowed("AUDITOR", HttpMethod.POST, "/api/v1/reconciliation/runs");

        forbidden("AUDITOR", HttpMethod.POST, "/api/v1/accounts");
        forbidden("AUDITOR", HttpMethod.POST, "/api/v1/journal-entries");
        forbidden("AUDITOR", HttpMethod.POST, "/api/v1/transfers");
        forbidden("AUDITOR", HttpMethod.POST, "/api/v1/transfers/" + someId + "/compensate");
        forbidden("AUDITOR", HttpMethod.PATCH, "/api/v1/accounts/" + someId + "/deactivate");
    }

    @Test
    void operatorCanDoEverythingTheApiOffers() throws Exception {
        allowed("OPERATOR", HttpMethod.GET, "/api/v1/accounts");
        allowed("OPERATOR", HttpMethod.GET, "/api/v1/journal-entries/" + someId);
        allowed("OPERATOR", HttpMethod.POST, "/api/v1/accounts");
        allowed("OPERATOR", HttpMethod.POST, "/api/v1/journal-entries");
        allowed("OPERATOR", HttpMethod.POST, "/api/v1/transfers");
        allowed("OPERATOR", HttpMethod.POST, "/api/v1/transfers/" + someId + "/compensate");
        allowed("OPERATOR", HttpMethod.PATCH, "/api/v1/accounts/" + someId + "/deactivate");
        allowed("OPERATOR", HttpMethod.POST, "/api/v1/reconciliation/runs");
    }

    @Test
    void anythingNotExplicitlyAllowedIsDenied() throws Exception {
        forbidden("OPERATOR", HttpMethod.DELETE, "/api/v1/accounts/" + someId);
        forbidden("OPERATOR", HttpMethod.GET, "/somewhere/else");
    }
}
