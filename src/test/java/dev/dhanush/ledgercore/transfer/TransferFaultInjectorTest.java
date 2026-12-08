package dev.dhanush.ledgercore.transfer;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;

class TransferFaultInjectorTest {

    @Test
    void cannotBeArmedWhenDisabled() {
        TransferFaultInjector injector = new TransferFaultInjector(false);
        assertThrows(IllegalStateException.class, () -> injector.arm(TransferFaultInjector.Step.POST));
        assertDoesNotThrow(() -> injector.afterStep(TransferFaultInjector.Step.POST));
    }

    @Test
    void failsOnlyAfterTheArmedStep() {
        TransferFaultInjector injector = new TransferFaultInjector(true);
        injector.arm(TransferFaultInjector.Step.RESERVE);

        assertDoesNotThrow(() -> injector.afterStep(TransferFaultInjector.Step.POST));
        assertThrows(InjectedFailureException.class, () -> injector.afterStep(TransferFaultInjector.Step.RESERVE));

        injector.disarm();
        assertDoesNotThrow(() -> injector.afterStep(TransferFaultInjector.Step.RESERVE));
    }
}
