package dev.dhanush.ledgercore.idempotency;

import dev.dhanush.ledgercore.account.AccountDtos;
import dev.dhanush.ledgercore.account.AccountService;
import dev.dhanush.ledgercore.account.AccountType;
import dev.dhanush.ledgercore.common.BusinessRuleException;
import dev.dhanush.ledgercore.common.ConflictException;
import dev.dhanush.ledgercore.support.PostgresIntegrationTestBase;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicInteger;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Testcontainers(disabledWithoutDocker = true)
class IdempotencyIntegrationTest extends PostgresIntegrationTestBase {

    public record Req(String name, int amount) {
    }

    public record Res(String id, String name) {
    }

    @Autowired IdempotencyService idempotency;
    @Autowired AccountService accountService;

    private static String key() {
        return "key-" + UUID.randomUUID();
    }

    @Test
    void sameKeyAndPayloadReplaysStoredResponseWithoutRunningTheActionAgain() {
        String key = key();
        AtomicInteger calls = new AtomicInteger();
        Req request = new Req("a", 1);

        var first = idempotency.execute("alice", "POST /t", key, request, Res.class,
                () -> new Res(UUID.randomUUID() + "-" + calls.incrementAndGet(), "a"));
        var second = idempotency.execute("alice", "POST /t", key, request, Res.class,
                () -> new Res(UUID.randomUUID() + "-" + calls.incrementAndGet(), "a"));

        assertThat(first.replayed()).isFalse();
        assertThat(second.replayed()).isTrue();
        assertThat(second.body().id()).isEqualTo(first.body().id());
        assertThat(calls.get()).isEqualTo(1);
    }

    @Test
    void sameKeyWithDifferentPayloadIsRejected() {
        String key = key();
        idempotency.execute("alice", "POST /t", key, new Req("a", 1), Res.class, () -> new Res("1", "a"));
        assertThrows(ConflictException.class, () ->
                idempotency.execute("alice", "POST /t", key, new Req("a", 2), Res.class, () -> new Res("2", "a")));
    }

    @Test
    void keysAreScopedPerActor() {
        String key = key();
        AtomicInteger calls = new AtomicInteger();
        var alice = idempotency.execute("alice", "POST /t", key, new Req("a", 1), Res.class,
                () -> new Res("x" + calls.incrementAndGet(), "a"));
        var bob = idempotency.execute("bob", "POST /t", key, new Req("a", 1), Res.class,
                () -> new Res("x" + calls.incrementAndGet(), "a"));

        assertThat(alice.replayed()).isFalse();
        assertThat(bob.replayed()).isFalse();
        assertThat(calls.get()).isEqualTo(2);
    }

    @Test
    void failedActionStoresNothingSoTheKeyCanBeRetried() {
        String key = key();
        assertThrows(BusinessRuleException.class, () ->
                idempotency.execute("alice", "POST /t", key, new Req("a", 1), Res.class,
                        () -> {
                            throw new BusinessRuleException("boom");
                        }));

        var retry = idempotency.execute("alice", "POST /t", key, new Req("a", 1), Res.class, () -> new Res("ok", "a"));
        assertThat(retry.replayed()).isFalse();
        assertThat(retry.body().id()).isEqualTo("ok");
    }

    @Test
    void blankOrOversizedKeysAreRejected() {
        assertThrows(IllegalArgumentException.class, () ->
                idempotency.execute("alice", "POST /t", " ", new Req("a", 1), Res.class, () -> new Res("1", "a")));
        assertThrows(IllegalArgumentException.class, () ->
                idempotency.execute("alice", "POST /t", "k".repeat(101), new Req("a", 1), Res.class, () -> new Res("1", "a")));
    }

    @Test
    void concurrentDuplicatesExecuteTheActionExactlyOnce() throws Exception {
        String key = key();
        int threads = 6;
        AtomicInteger calls = new AtomicInteger();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<IdempotencyService.Outcome<Res>>> futures = new ArrayList<>();

        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return idempotency.execute("alice", "POST /t", key, new Req("race", 1), Res.class, () -> {
                    int n = calls.incrementAndGet();
                    sleep(150);
                    return new Res("result-" + n, "race");
                });
            }));
        }
        start.countDown();

        int replays = 0;
        for (Future<IdempotencyService.Outcome<Res>> f : futures) {
            var outcome = f.get();
            assertThat(outcome.body().id()).isEqualTo("result-1");
            if (outcome.replayed()) {
                replays++;
            }
        }
        pool.shutdownNow();

        assertThat(calls.get()).isEqualTo(1);
        assertThat(replays).isEqualTo(threads - 1);
    }

    @Test
    void creatingAnAccountTwiceWithTheSameKeyCreatesOneAccount() {
        String key = key();
        String code = "IDEM-" + UUID.randomUUID().toString().substring(0, 8).toUpperCase();
        var request = new AccountDtos.CreateRequest(code, "Idempotent account", "EUR", AccountType.ASSET);

        var first = idempotency.execute("alice", "POST /api/v1/accounts", key, request,
                AccountDtos.Response.class, () -> accountService.create(request));
        var second = idempotency.execute("alice", "POST /api/v1/accounts", key, request,
                AccountDtos.Response.class, () -> accountService.create(request));

        assertThat(second.replayed()).isTrue();
        assertThat(second.body().id()).isEqualTo(first.body().id());
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
