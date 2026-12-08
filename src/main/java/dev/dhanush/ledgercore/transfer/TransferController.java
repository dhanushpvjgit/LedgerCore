package dev.dhanush.ledgercore.transfer;

import dev.dhanush.ledgercore.common.Actors;
import dev.dhanush.ledgercore.idempotency.IdempotentResponses;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.security.Principal;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/transfers")
public class TransferController {
    private final TransferService service;

    public TransferController(TransferService service) {
        this.service = service;
    }

    /**
     * 201 = new transfer completed, 422 = transfer failed (body explains why),
     * 200 + {@code Idempotent-Replayed: true} = repeated request, current state returned.
     */
    @PostMapping
    public ResponseEntity<TransferDtos.Response> create(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                                        @Valid @RequestBody TransferDtos.Request request,
                                                        Principal principal) {
        TransferService.Result result = service.initiate(request, Actors.name(principal), idempotencyKey);
        HttpStatus status = result.replayed() ? HttpStatus.OK
                : result.transfer().status() == TransferStatus.FAILED ? HttpStatus.UNPROCESSABLE_ENTITY
                : HttpStatus.CREATED;
        return ResponseEntity.status(status)
                .header(IdempotentResponses.REPLAYED_HEADER, String.valueOf(result.replayed()))
                .body(result.transfer());
    }

    @GetMapping("/{id}")
    public TransferDtos.Response get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PostMapping("/{id}/compensate")
    public TransferDtos.Response compensate(@PathVariable UUID id, Principal principal) {
        return service.compensate(id, Actors.name(principal));
    }
}
