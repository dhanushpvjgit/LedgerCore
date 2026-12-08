package dev.dhanush.ledgercore.reconciliation;

import dev.dhanush.ledgercore.common.Actors;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import java.security.Principal;
import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/reconciliation/runs")
public class ReconciliationController {
    private final ReconciliationService service;

    public ReconciliationController(ReconciliationService service) {
        this.service = service;
    }

    /** Runs a reconciliation now and returns its result. */
    @PostMapping
    @ResponseStatus(HttpStatus.CREATED)
    public ReconciliationDtos.RunDetail run(Principal principal) {
        return service.run(Actors.name(principal));
    }

    @GetMapping
    public List<ReconciliationDtos.RunSummary> latest() {
        return service.latest();
    }

    @GetMapping("/{id}")
    public ReconciliationDtos.RunDetail get(@PathVariable UUID id) {
        return service.get(id);
    }
}
