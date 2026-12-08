package dev.dhanush.ledgercore.concurrency;

import dev.dhanush.ledgercore.account.Account;
import dev.dhanush.ledgercore.account.AccountRepository;
import dev.dhanush.ledgercore.account.AccountType;
import dev.dhanush.ledgercore.journal.JournalDtos;
import dev.dhanush.ledgercore.journal.JournalPostingService;
import dev.dhanush.ledgercore.journal.PostingDirection;
import dev.dhanush.ledgercore.support.PostgresIntegrationTestBase;
import dev.dhanush.ledgercore.support.TestData;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.LongAdder;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

@Testcontainers(disabledWithoutDocker = true)
class ConcurrentPostingIntegrationTest extends PostgresIntegrationTestBase {

    @Autowired AccountRepository accounts;
    @Autowired JournalPostingService posting;
    @Autowired JdbcTemplate jdbc;
    @Autowired PlatformTransactionManager txManager;

    private BigDecimal signedBalance(UUID accountId) {
        return jdbc.queryForObject(
                "select coalesce(sum(case direction when 'DEBIT' then amount else -amount end), 0) from journal_lines where account_id = ?",
                BigDecimal.class, accountId);
    }

    /**
     * 16 threads post opposite-direction entries between the same two accounts, listing the lines in
     * different orders. Ordered pessimistic locking must prevent deadlocks, lost updates and drift.
     */
    @Test
    void concurrentPostingsOnTheSameAccountsNeverDeadlockOrDrift() throws Exception {
        Account cash = TestData.account(accounts, "CASH", AccountType.ASSET, "EUR");
        Account equity = TestData.account(accounts, "EQ", AccountType.EQUITY, "EUR");
        TestData.fund(posting, cash, equity, "1000.00");

        int threads = 16;
        int perThread = 25;
        LongAdder cashNetCents = new LongAdder();
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<?>> futures = new ArrayList<>();

        for (int t = 0; t < threads; t++) {
            final int thread = t;
            futures.add(pool.submit(() -> {
                start.await();
                for (int i = 0; i < perThread; i++) {
                    long cents = 100 + (i % 5) * 50L;
                    BigDecimal amount = BigDecimal.valueOf(cents, 2);
                    boolean cashIncreases = i % 2 == 0;
                    var cashLine = new JournalDtos.LineRequest(cash.getId(),
                            cashIncreases ? PostingDirection.DEBIT : PostingDirection.CREDIT, amount, "cash");
                    var equityLine = new JournalDtos.LineRequest(equity.getId(),
                            cashIncreases ? PostingDirection.CREDIT : PostingDirection.DEBIT, amount, "equity");
                    List<JournalDtos.LineRequest> lines = thread % 2 == 0
                            ? List.of(cashLine, equityLine) : List.of(equityLine, cashLine);
                    posting.post(new JournalDtos.PostRequest("concurrent", null, lines), "thread-" + thread);
                    cashNetCents.add(cashIncreases ? cents : -cents);
                }
                return null;
            }));
        }
        start.countDown();
        for (Future<?> f : futures) {
            f.get(); // rethrows any deadlock / lock failure
        }
        pool.shutdownNow();

        BigDecimal expectedCash = BigDecimal.valueOf(100_000 + cashNetCents.sum(), 2);
        assertThat(signedBalance(cash.getId())).isEqualByComparingTo(expectedCash);
        assertThat(signedBalance(cash.getId()).add(signedBalance(equity.getId()))).isEqualByComparingTo("0");
    }

    @Test
    void optimisticLockRejectsAStaleAccountUpdate() {
        Account created = TestData.account(accounts, "OPT", AccountType.ASSET, "EUR");
        Account first = accounts.findById(created.getId()).orElseThrow();
        Account second = accounts.findById(created.getId()).orElseThrow();

        first.deactivate();
        accounts.saveAndFlush(first);

        second.deactivate();
        assertThrows(ObjectOptimisticLockingFailureException.class, () -> accounts.saveAndFlush(second));
    }

    @Test
    void pessimisticLockMakesASecondWriterWait() throws Exception {
        Account account = TestData.account(accounts, "LOCK", AccountType.ASSET, "EUR");
        TransactionTemplate tx = new TransactionTemplate(txManager);
        CountDownLatch locked = new CountDownLatch(1);

        CompletableFuture<Void> holder = CompletableFuture.runAsync(() -> tx.executeWithoutResult(status -> {
            accounts.findByIdForUpdate(account.getId());
            locked.countDown();
            try {
                Thread.sleep(800);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }));

        locked.await();
        long begin = System.nanoTime();
        tx.executeWithoutResult(status -> accounts.findByIdForUpdate(account.getId()));
        long waitedMs = (System.nanoTime() - begin) / 1_000_000;
        holder.get();

        assertThat(waitedMs).isGreaterThanOrEqualTo(500L);
    }
}
