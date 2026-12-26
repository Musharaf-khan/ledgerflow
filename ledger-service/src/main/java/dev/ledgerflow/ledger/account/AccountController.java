package dev.ledgerflow.ledger.account;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/accounts")
class AccountController {
    record OpenAccountRequest(@NotBlank @Size(max = 100) String name,
                              @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency) {}

    record AccountResponse(UUID id, String name, String currency, long balanceMinor, Instant createdAt) {
        static AccountResponse of(Account a) {
            return new AccountResponse(a.getId(), a.getName(), a.getCurrency(), a.getBalanceMinor(), a.getCreatedAt());
        }
    }

    record EntryResponse(long id, UUID transferId, String direction, long amountMinor, long balanceAfterMinor,
                         Instant createdAt) {}

    private final AccountService accounts;
    private final JdbcClient jdbc;

    AccountController(AccountService accounts, JdbcClient jdbc) {
        this.accounts = accounts;
        this.jdbc = jdbc;
    }

    @PostMapping
    ResponseEntity<AccountResponse> open(@AuthenticationPrincipal Jwt caller, @Valid @RequestBody OpenAccountRequest request) {
        var account = accounts.open(caller.getSubject(), request.name(), request.currency());
        return ResponseEntity.created(URI.create("/api/v1/accounts/" + account.getId())).body(AccountResponse.of(account));
    }

    @GetMapping
    List<AccountResponse> list(@AuthenticationPrincipal Jwt caller) {
        return accounts.ownedBy(caller.getSubject()).stream().map(AccountResponse::of).toList();
    }

    @GetMapping("/{id}")
    AccountResponse get(@AuthenticationPrincipal Jwt caller, @PathVariable UUID id) {
        return AccountResponse.of(accounts.getOwned(caller.getSubject(), id));
    }

    /** Newest first. Pass the last id you received as {@code before} to get the next page. */
    @GetMapping("/{id}/entries")
    List<EntryResponse> entries(@AuthenticationPrincipal Jwt caller, @PathVariable UUID id,
                                @RequestParam(defaultValue = "9223372036854775807") long before,
                                @RequestParam(defaultValue = "50") @Min(1) @Max(200) int limit) {
        accounts.getOwned(caller.getSubject(), id);
        return jdbc.sql("""
                SELECT id, transfer_id, direction, amount_minor, balance_after_minor, created_at
                  FROM ledger_entries WHERE account_id = ? AND id < ? ORDER BY id DESC LIMIT ?""")
                .params(id, before, limit)
                .query((rs, n) -> new EntryResponse(rs.getLong(1), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getLong(4), rs.getLong(5), rs.getTimestamp(6).toInstant()))
                .list();
    }
}
