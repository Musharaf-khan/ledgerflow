package dev.ledgerflow.ledger.transfer;

import dev.ledgerflow.ledger.transfer.TransferService.Result;
import io.micrometer.core.instrument.MeterRegistry;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;
import java.net.URI;
import java.time.Instant;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1")
class TransferController {
    record TransferRequest(@NotNull UUID sourceAccountId, @NotNull UUID destinationAccountId,
                           @NotNull @Positive Long amountMinor, @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency,
                           @Size(max = 200) String description) {}

    record DepositRequest(@NotNull UUID destinationAccountId, @NotNull @Positive Long amountMinor,
                          @NotBlank @Pattern(regexp = "[A-Z]{3}") String currency, @Size(max = 200) String description) {}

    record TransferResponse(UUID id, String type, UUID sourceAccountId, UUID destinationAccountId, long amountMinor,
                            String currency, String description, UUID reversesTransferId, Instant createdAt) {
        static TransferResponse of(Transfer t) {
            return new TransferResponse(t.getId(), t.getType().name(), t.getSourceAccountId(), t.getDestinationAccountId(),
                    t.getAmountMinor(), t.getCurrency(), t.getDescription(), t.getReversesTransferId(), t.getCreatedAt());
        }
    }

    private final TransferService transfers;
    private final MeterRegistry metrics;

    TransferController(TransferService transfers, MeterRegistry metrics) {
        this.transfers = transfers;
        this.metrics = metrics;
    }

    @PostMapping("/transfers")
    ResponseEntity<TransferResponse> transfer(@AuthenticationPrincipal Jwt caller,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String key,
            @Valid @RequestBody TransferRequest r) {
        return respond(transfers.transfer(caller.getSubject(), key, r.sourceAccountId(), r.destinationAccountId(),
                r.amountMinor(), r.currency(), r.description()));
    }

    @GetMapping("/transfers/{id}")
    TransferResponse get(@AuthenticationPrincipal Jwt caller, @PathVariable UUID id) {
        return TransferResponse.of(transfers.getVisibleTo(caller.getSubject(), id));
    }

    @PostMapping("/transfers/{id}/reversal")
    ResponseEntity<TransferResponse> reverse(@AuthenticationPrincipal Jwt caller,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String key, @PathVariable UUID id) {
        return respond(transfers.reverse(caller.getSubject(), key, id));
    }

    @PostMapping("/deposits")
    ResponseEntity<TransferResponse> deposit(@AuthenticationPrincipal Jwt caller,
            @RequestHeader("Idempotency-Key") @NotBlank @Size(max = 100) String key,
            @Valid @RequestBody DepositRequest r) {
        return respond(transfers.deposit(caller.getSubject(), key, r.destinationAccountId(), r.amountMinor(),
                r.currency(), r.description()));
    }

    /** 201 for a new transfer; 200 plus a header when the key was already used for it. */
    private ResponseEntity<TransferResponse> respond(Result result) {
        var transfer = result.transfer();
        metrics.counter("ledger.transfers", "type", transfer.getType().name(),
                "replayed", Boolean.toString(result.replayed())).increment();
        var response = result.replayed()
                ? ResponseEntity.ok().header("Idempotent-Replayed", "true")
                : ResponseEntity.created(URI.create("/api/v1/transfers/" + transfer.getId()));
        return response.body(TransferResponse.of(transfer));
    }
}
