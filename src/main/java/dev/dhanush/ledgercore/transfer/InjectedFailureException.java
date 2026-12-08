package dev.dhanush.ledgercore.transfer;

/** Thrown on purpose by {@link TransferFaultInjector} to simulate a crash between saga steps. */
public class InjectedFailureException extends RuntimeException {
    public InjectedFailureException(TransferFaultInjector.Step after) {
        super("Injected failure after saga step " + after);
    }
}
