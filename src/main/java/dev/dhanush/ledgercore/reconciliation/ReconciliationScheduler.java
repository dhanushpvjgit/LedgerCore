package dev.dhanush.ledgercore.reconciliation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/** Nightly run. Kept separate from the service so the call goes through the transactional proxy. */
@Component
public class ReconciliationScheduler {
    private static final Logger log = LoggerFactory.getLogger(ReconciliationScheduler.class);

    private final ReconciliationService service;

    public ReconciliationScheduler(ReconciliationService service) {
        this.service = service;
    }

    @Scheduled(cron = "${app.reconciliation.cron:0 0 2 * * *}")
    public void nightlyRun() {
        try {
            service.run("scheduler");
        } catch (RuntimeException e) {
            log.error("Scheduled reconciliation failed", e);
        }
    }
}
