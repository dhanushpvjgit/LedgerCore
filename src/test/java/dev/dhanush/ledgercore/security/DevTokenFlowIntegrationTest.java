package dev.dhanush.ledgercore.security;

import dev.dhanush.ledgercore.support.PostgresIntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.junit.jupiter.Testcontainers;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/** Exercises the real JWT decoder: issue a token, use it, and check that bad tokens are refused. */
@Testcontainers(disabledWithoutDocker = true)
@AutoConfigureMockMvc
class DevTokenFlowIntegrationTest extends PostgresIntegrationTestBase {

    @Autowired MockMvc mockMvc;

    private String issue(String json) throws Exception {
        return mockMvc.perform(post("/api/v1/auth/dev-token").contentType(MediaType.APPLICATION_JSON).content(json))
                .andReturn().getResponse().getContentAsString();
    }

    private static String tokenFrom(String body) {
        return body.replaceAll(".*\"token\":\"([^\"]+)\".*", "$1");
    }

    private int statusWith(String path, String bearer) throws Exception {
        return mockMvc.perform(get(path).header("Authorization", "Bearer " + bearer)).andReturn().getResponse().getStatus();
    }

    @Test
    void issuedTokenCarriesItsRolesThroughTheRealDecoder() throws Exception {
        String token = tokenFrom(issue("{\"subject\":\"alice\",\"roles\":[\"CUSTOMER\"]}"));

        assertThat(statusWith("/api/v1/accounts", token)).isEqualTo(200);
        assertThat(statusWith("/api/v1/journal-entries/00000000-0000-0000-0000-000000000001", token)).isEqualTo(403);
    }

    @Test
    void tamperedAndGarbageTokensAreRejected() throws Exception {
        String token = tokenFrom(issue("{\"subject\":\"alice\",\"roles\":[\"OPERATOR\"]}"));

        assertThat(statusWith("/api/v1/accounts", token + "x")).isEqualTo(401);
        assertThat(statusWith("/api/v1/accounts", "not-a-jwt")).isEqualTo(401);
    }

    @Test
    void unknownRolesAreNotIssued() throws Exception {
        int status = mockMvc.perform(post("/api/v1/auth/dev-token").contentType(MediaType.APPLICATION_JSON)
                .content("{\"subject\":\"mallory\",\"roles\":[\"ADMIN\"]}")).andReturn().getResponse().getStatus();
        assertThat(status).isEqualTo(400);
    }
}
