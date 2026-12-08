package dev.dhanush.ledgercore.account;

import dev.dhanush.ledgercore.common.Actors;
import dev.dhanush.ledgercore.idempotency.IdempotencyService;
import dev.dhanush.ledgercore.idempotency.IdempotentResponses;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.security.Principal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/accounts")
public class AccountController {
    static final String CREATE_ENDPOINT = "POST /api/v1/accounts";

    private final AccountService service;
    private final IdempotencyService idempotency;

    public AccountController(AccountService service, IdempotencyService idempotency) {
        this.service = service;
        this.idempotency = idempotency;
    }

    @PostMapping
    public ResponseEntity<AccountDtos.Response> create(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                                       @Valid @RequestBody AccountDtos.CreateRequest request,
                                                       Principal principal) {
        var outcome = idempotency.execute(Actors.name(principal), CREATE_ENDPOINT, idempotencyKey, request,
                AccountDtos.Response.class, () -> service.create(request));
        return IdempotentResponses.created(outcome);
    }

    @GetMapping
    public List<AccountDtos.Response> list() {
        return service.list();
    }

    @GetMapping("/{id}")
    public AccountDtos.Response get(@PathVariable UUID id) {
        return service.get(id);
    }

    @PatchMapping("/{id}/deactivate")
    public AccountDtos.Response deactivate(@PathVariable UUID id) {
        return service.deactivate(id);
    }
}
