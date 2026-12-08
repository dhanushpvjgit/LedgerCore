package dev.dhanush.ledgercore.idempotency;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IdempotencyKeysTest {

    @Test
    void sameInputsGiveTheSameScopedKey() {
        assertEquals(IdempotencyKeys.scope("alice", "POST /x", "k1"), IdempotencyKeys.scope("alice", "POST /x", "k1"));
    }

    @Test
    void keyIsScopedByActorAndEndpoint() {
        String base = IdempotencyKeys.scope("alice", "POST /x", "k1");
        assertNotEquals(base, IdempotencyKeys.scope("bob", "POST /x", "k1"));
        assertNotEquals(base, IdempotencyKeys.scope("alice", "POST /y", "k1"));
        assertEquals(64, base.length());
    }

    @Test
    void rejectsBlankAndOversizedKeys() {
        assertThrows(IllegalArgumentException.class, () -> IdempotencyKeys.scope("alice", "POST /x", null));
        assertThrows(IllegalArgumentException.class, () -> IdempotencyKeys.scope("alice", "POST /x", "  "));
        assertThrows(IllegalArgumentException.class, () -> IdempotencyKeys.scope("alice", "POST /x", "k".repeat(101)));
    }
}
