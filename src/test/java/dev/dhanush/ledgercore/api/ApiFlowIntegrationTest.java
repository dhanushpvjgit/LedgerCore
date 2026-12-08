package dev.dhanush.ledgercore.api;

import dev.dhanush.ledgercore.support.PostgresIntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/** The whole public API over HTTP, with real security: accounts, journal, transfers, balances, statements, reconciliation. */
@Testcontainers(disabledWithoutDocker = true)
@AutoConfigureMockMvc
class ApiFlowIntegrationTest extends PostgresIntegrationTestBase {

    @Autowired MockMvc mockMvc;

    private static MockHttpServletRequestBuilder as(MockHttpServletRequestBuilder builder, String role) {
        return builder.with(jwt().authorities(new SimpleGrantedAuthority("ROLE_" + role)));
    }

    private MvcResult send(MockHttpServletRequestBuilder builder, int expectedStatus) throws Exception {
        return mockMvc.perform(builder).andExpect(status().is(expectedStatus)).andReturn();
    }

    private MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder builder, String key, String body) {
        return builder.header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON).content(body);
    }

    private static String firstId(String json) {
        Matcher m = Pattern.compile("\"id\":\"([0-9a-f-]{36})\"").matcher(json);
        assertThat(m.find()).as("id in " + json).isTrue();
        return m.group(1);
    }

    private static BigDecimal decimal(String json, String field) {
        Matcher m = Pattern.compile("\"" + field + "\":(-?[0-9.]+)").matcher(json);
        assertThat(m.find()).as(field + " in " + json).isTrue();
        return new BigDecimal(m.group(1));
    }

    private String createAccount(String prefix, String type) throws Exception {
        String code = prefix + "-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        String body = "{\"accountCode\":\"" + code + "\",\"name\":\"" + prefix + "\",\"currency\":\"EUR\",\"accountType\":\"" + type + "\"}";
        MvcResult result = send(as(json(post("/api/v1/accounts"), "acc-" + UUID.randomUUID(), body), "OPERATOR"), 201);
        return firstId(result.getResponse().getContentAsString());
    }

    @Test
    void endToEndFlowOverHttp() throws Exception {
        String wallet = createAccount("WALLET-A", "ASSET");
        String other = createAccount("WALLET-B", "ASSET");
        String equity = createAccount("EQUITY", "EQUITY");

        // funding entry, retried with the same key: executed once
        String fundKey = "fund-" + UUID.randomUUID();
        String fund = "{\"description\":\"Funding\",\"lines\":["
                + "{\"accountId\":\"" + wallet + "\",\"direction\":\"DEBIT\",\"amount\":100.00},"
                + "{\"accountId\":\"" + equity + "\",\"direction\":\"CREDIT\",\"amount\":100.00}]}";
        MvcResult first = send(as(json(post("/api/v1/journal-entries"), fundKey, fund), "OPERATOR"), 201);
        MvcResult replay = send(as(json(post("/api/v1/journal-entries"), fundKey, fund), "OPERATOR"), 200);
        assertThat(replay.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");
        assertThat(firstId(replay.getResponse().getContentAsString())).isEqualTo(firstId(first.getResponse().getContentAsString()));

        // transfer 40.00, retried
        String transferKey = "transfer-" + UUID.randomUUID();
        String transfer = "{\"sourceAccountId\":\"" + wallet + "\",\"destinationAccountId\":\"" + other + "\",\"amount\":40.00,\"reference\":\"rent\"}";
        MvcResult created = send(as(json(post("/api/v1/transfers"), transferKey, transfer), "CUSTOMER"), 201);
        assertThat(created.getResponse().getContentAsString()).contains("\"status\":\"COMPLETED\"");
        MvcResult again = send(as(json(post("/api/v1/transfers"), transferKey, transfer), "CUSTOMER"), 200);
        assertThat(again.getResponse().getHeader("Idempotent-Replayed")).isEqualTo("true");

        // a transfer that cannot be afforded fails with 422 and an explanation
        String tooMuch = "{\"sourceAccountId\":\"" + wallet + "\",\"destinationAccountId\":\"" + other + "\",\"amount\":1000.00}";
        MvcResult failed = send(as(json(post("/api/v1/transfers"), "big-" + UUID.randomUUID(), tooMuch), "CUSTOMER"), 422);
        assertThat(failed.getResponse().getContentAsString()).contains("\"status\":\"FAILED\"").contains("Insufficient funds");

        // balances
        String current = send(as(get("/api/v1/accounts/{id}/balance", wallet), "CUSTOMER"), 200).getResponse().getContentAsString();
        assertThat(decimal(current, "ledgerBalance")).isEqualByComparingTo("60");
        assertThat(decimal(current, "available")).isEqualByComparingTo("60");
        String past = send(as(get("/api/v1/accounts/{id}/balance?asOf={t}", wallet, "2000-01-01T00:00:00Z"), "CUSTOMER"), 200)
                .getResponse().getContentAsString();
        assertThat(decimal(past, "ledgerBalance")).isEqualByComparingTo("0");

        // statement
        String to = Instant.now().plusSeconds(3600).toString();
        String statement = send(as(get("/api/v1/accounts/{id}/statement?from={f}&to={t}", wallet, "2000-01-01T00:00:00Z", to), "CUSTOMER"), 200)
                .getResponse().getContentAsString();
        assertThat(decimal(statement, "openingBalance")).isEqualByComparingTo("0");
        assertThat(decimal(statement, "closingBalance")).isEqualByComparingTo("60");
        assertThat(statement.split("\"journalEntryId\"", -1).length - 1).isEqualTo(2);

        // reconciliation
        String run = send(as(post("/api/v1/reconciliation/runs"), "AUDITOR"), 201).getResponse().getContentAsString();
        assertThat(run).contains("discrepancyCount");
    }

    @Test
    void validationAndHeaderErrorsAreReportedAsBadRequests() throws Exception {
        send(as(post("/api/v1/accounts").contentType(MediaType.APPLICATION_JSON)
                .content("{\"accountCode\":\"X\",\"name\":\"X\",\"currency\":\"EUR\",\"accountType\":\"ASSET\"}"), "OPERATOR"), 400); // no Idempotency-Key
        send(as(json(post("/api/v1/accounts"), "bad-" + UUID.randomUUID(),
                "{\"accountCode\":\"X\",\"name\":\"X\",\"currency\":\"euro\",\"accountType\":\"ASSET\"}"), "OPERATOR"), 400); // bad currency
    }
}
