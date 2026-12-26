package dev.ledgerflow.ledger;

import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

class ApiSecurityTest extends IntegrationTest {
    @Autowired MockMvc mvc;

    @Test
    void refusesBadTokens() throws Exception {
        var later = Instant.now().plusSeconds(300);
        var roles = List.of("CUSTOMER");
        mvc.perform(get("/api/v1/accounts")).andExpect(status().isUnauthorized());
        for (String token : List.of(
                TestTokens.sign(TestTokens.UNTRUSTED, "eve", roles, "ledgerflow", later),
                TestTokens.sign(TestTokens.TRUSTED, "eve", roles, "another-app", later),
                TestTokens.sign(TestTokens.TRUSTED, "eve", roles, "ledgerflow", Instant.now().minusSeconds(300)))) {
            mvc.perform(as(token, get("/api/v1/accounts"))).andExpect(status().isUnauthorized());
        }
    }

    @Test
    void customersCannotUseOperatorEndpoints() throws Exception {
        String alice = newOwner();
        var account = fundedAccount(alice, 0);
        String token = TestTokens.customer(alice);
        mvc.perform(as(token, post("/api/v1/deposits")).header("Idempotency-Key", newKey())
                .contentType(MediaType.APPLICATION_JSON)
                .content("{\"destinationAccountId\":\"%s\",\"amountMinor\":100,\"currency\":\"USD\"}".formatted(account.getId())))
                .andExpect(status().isForbidden());
        mvc.perform(as(token, post("/api/v1/transfers/{id}/reversal", UUID.randomUUID())).header("Idempotency-Key", newKey()))
                .andExpect(status().isForbidden());
        mvc.perform(as(token, get("/api/v1/admin/reconciliation"))).andExpect(status().isForbidden());
        mvc.perform(as(TestTokens.operator(), get("/api/v1/admin/reconciliation")))
                .andExpect(status().isOk()).andExpect(jsonPath("$.healthy").value(true));
    }

    @Test
    void customersCannotSeeOrSpendFromOtherPeoplesAccounts() throws Exception {
        String alice = newOwner();
        String eve = newOwner();
        var victim = fundedAccount(alice, 1_000);
        var bob = fundedAccount(newOwner(), 0);
        var mine = fundedAccount(eve, 0);
        var transfer = transfers.transfer(alice, newKey(), victim.getId(), bob.getId(), 10, "USD", null).transfer();
        String token = TestTokens.customer(eve);

        mvc.perform(as(token, get("/api/v1/accounts/{id}", victim.getId()))).andExpect(status().isNotFound());
        mvc.perform(as(token, get("/api/v1/accounts/{id}/entries", victim.getId()))).andExpect(status().isNotFound());
        mvc.perform(as(token, get("/api/v1/transfers/{id}", transfer.getId()))).andExpect(status().isNotFound());
        mvc.perform(transferRequest(token, newKey(), victim.getId(), mine.getId(), "500")).andExpect(status().isNotFound())
                .andExpect(jsonPath("$.code").value("account_not_found"));
    }

    @Test
    void createsThenReplaysATransferOverHttp() throws Exception {
        String alice = newOwner();
        var source = fundedAccount(alice, 1_000);
        var destination = fundedAccount(newOwner(), 0);
        String token = TestTokens.customer(alice);
        String key = newKey();

        mvc.perform(transferRequest(token, key, source.getId(), destination.getId(), "250"))
                .andExpect(status().isCreated()).andExpect(header().exists("Location"))
                .andExpect(jsonPath("$.amountMinor").value(250));
        mvc.perform(transferRequest(token, key, source.getId(), destination.getId(), "250"))
                .andExpect(status().isOk()).andExpect(header().string("Idempotent-Replayed", "true"));
        mvc.perform(as(token, get("/api/v1/accounts/{id}/entries", source.getId())))
                .andExpect(status().isOk()).andExpect(jsonPath("$.length()").value(2))
                .andExpect(jsonPath("$[0].balanceAfterMinor").value(750));
    }

    @Test
    void refusesMalformedRequests() throws Exception {
        String alice = newOwner();
        var source = fundedAccount(alice, 1_000);
        var destination = fundedAccount(newOwner(), 0);
        String token = TestTokens.customer(alice);
        for (String amount : List.of("0", "-1", "null", "\"abc\"", "99999999999999999999", "10.5")) {
            mvc.perform(transferRequest(token, newKey(), source.getId(), destination.getId(), amount))
                    .andExpect(status().isBadRequest());
        }
        mvc.perform(transferRequest(token, "k".repeat(101), source.getId(), destination.getId(), "5")).andExpect(status().isBadRequest());
        mvc.perform(as(token, post("/api/v1/transfers")).contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());
        mvc.perform(as(token, get("/api/v1/accounts/{id}/entries", source.getId())).param("limit", "100000"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void publishesApiDocs() throws Exception {
        mvc.perform(get("/v3/api-docs")).andExpect(status().isOk())
                .andExpect(jsonPath("$.paths['/api/v1/transfers'].post").exists());
    }

    private static MockHttpServletRequestBuilder as(String token, MockHttpServletRequestBuilder request) {
        return request.header("Authorization", "Bearer " + token);
    }

    private static MockHttpServletRequestBuilder transferRequest(String token, String key, UUID from, UUID to, String amount) {
        return as(token, post("/api/v1/transfers")).header("Idempotency-Key", key).contentType(MediaType.APPLICATION_JSON)
                .content("{\"sourceAccountId\":\"%s\",\"destinationAccountId\":\"%s\",\"amountMinor\":%s,\"currency\":\"USD\"}"
                        .formatted(from, to, amount));
    }
}
