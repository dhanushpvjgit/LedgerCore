package dev.dhanush.ledgercore.journal;

import dev.dhanush.ledgercore.common.Actors;
import dev.dhanush.ledgercore.idempotency.IdempotencyService;
import dev.dhanush.ledgercore.idempotency.IdempotentResponses;
import jakarta.validation.Valid;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
import java.security.Principal;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/journal-entries")
public class JournalController {
    static final String POST_ENDPOINT = "POST /api/v1/journal-entries";

    private final JournalPostingService service;
    private final IdempotencyService idempotency;

    public JournalController(JournalPostingService service, IdempotencyService idempotency) {
        this.service = service;
        this.idempotency = idempotency;
    }

    @PostMapping
    public ResponseEntity<JournalDtos.EntryResponse> post(@RequestHeader("Idempotency-Key") String idempotencyKey,
                                                          @Valid @RequestBody JournalDtos.PostRequest request,
                                                          Principal principal) {
        String actor = Actors.name(principal);
        var outcome = idempotency.execute(actor, POST_ENDPOINT, idempotencyKey, request,
                JournalDtos.EntryResponse.class, () -> service.post(request, actor));
        return IdempotentResponses.created(outcome);
    }

    @GetMapping("/{id}")
    public JournalDtos.EntryResponse get(@PathVariable UUID id) {
        return service.get(id);
    }
}
