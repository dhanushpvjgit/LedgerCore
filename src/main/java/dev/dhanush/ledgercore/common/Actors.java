package dev.dhanush.ledgercore.common;

import java.security.Principal;

/** Resolves the acting user's name for audit fields and idempotency scoping. */
public final class Actors {
    private Actors() {
    }

    public static String name(Principal principal) {
        return principal == null ? "anonymous" : principal.getName();
    }
}
