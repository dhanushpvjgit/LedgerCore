package dev.dhanush.ledgercore.transfer;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Failure-injection hook used by tests to simulate a crash between two saga steps.
 * It is inert unless {@code app.transfer.fault-injection.enabled=true}, which only the test profile sets;
 * no endpoint exposes it.
 */
@Component
public class TransferFaultInjector {

    public enum Step { RESERVE, POST }

    private final boolean enabled;
    private volatile Step failAfter;

    public TransferFaultInjector(@Value("${app.transfer.fault-injection.enabled:false}") boolean enabled) {
        this.enabled = enabled;
    }

    public void arm(Step step) {
        if (!enabled) {
            throw new IllegalStateException("Fault injection is disabled (app.transfer.fault-injection.enabled=false)");
        }
        this.failAfter = step;
    }

    public void disarm() {
        this.failAfter = null;
    }

    void afterStep(Step step) {
        if (failAfter == step) {
            throw new InjectedFailureException(step);
        }
    }
}
