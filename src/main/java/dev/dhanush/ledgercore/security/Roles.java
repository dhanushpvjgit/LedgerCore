package dev.dhanush.ledgercore.security;

import java.util.Set;

/** Role names as carried in the JWT {@code roles} claim. Spring maps them to authorities ROLE_*. */
public final class Roles {
    public static final String CUSTOMER = "CUSTOMER";
    public static final String AUDITOR = "AUDITOR";
    public static final String OPERATOR = "OPERATOR";
    public static final Set<String> ALL = Set.of(CUSTOMER, AUDITOR, OPERATOR);

    private Roles() {
    }
}
