package dev.dhanush.ledgercore.transfer;

import dev.dhanush.ledgercore.account.Account;
import dev.dhanush.ledgercore.account.AccountBalanceService;
import dev.dhanush.ledgercore.account.AccountRepository;
import dev.dhanush.ledgercore.account.AccountType;
import dev.dhanush.ledgercore.common.ConflictException;
import dev.dhanush.ledgercore.idempotency.IdempotencyKeys;
import dev.dhanush.ledgercore.journal.JournalPostingService;
import dev.dhanush.ledgercore.support.PostgresIntegrationTestBase;
import dev.dhanush.ledgercore.support.TestData;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.testcontainers.junit.jupiter.Testcontainers;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assertions.assertThrows;

/** Saga behaviour: happy path, business failure, retries, crash between steps, recovery, reversal. */
@Testcontainers(disabledWithoutDocker = true)
class TransferSagaIntegrationTest extends PostgresIntegrationTestBase {

    private static final String ACTOR = "tester";

    @Autowired AccountRepository accounts;
    @Autowired JournalPostingService posting;
    @Autowired AccountBalanceService balances;
    @Autowired TransferService service;
    @Autowired TransferWorkflowSteps steps;
    @Autowired TransferRecoveryService recovery;
    @Autowired TransferFaultInjector faults;
    @Autowired TransferRepository transfers;
    @Autowired BalanceReservationRepository reservations;
    @Autowired JdbcTemplate jdbc;

    @AfterEach
    void disarm() {
        faults.disarm();
    }

    private Account funded(String amount) {
        Account wallet = TestData.account(accounts, "WALLET", AccountType.ASSET, "EUR");
        Account equity = TestData.account(accounts, "EQ", AccountType.EQUITY, "EUR");
        TestData.fund(posting, wallet, equity, amount);
        return wallet;
    }

    private Account empty() {
        return TestData.account(accounts, "WALLET", AccountType.ASSET, "EUR");
    }

    private TransferDtos.Request request(Account from, Account to, String amount) {
        return new TransferDtos.Request(from.getId(), to.getId(), new BigDecimal(amount), "test");
    }

    private static String newKey() {
        return "key-" + UUID.randomUUID();
    }

    private BigDecimal balance(Account account) {
        return balances.ledgerBalance(account.getId(), Instant.now());
    }

    private Transfer byKey(String rawKey) {
        return transfers.findByIdempotencyKey(IdempotencyKeys.scope(ACTOR, TransferService.ENDPOINT, rawKey)).orElseThrow();
    }

    @Test
    void successfulTransferMovesFundsOnceAndConsumesTheReservation() {
        Account a = funded("100.00");
        Account b = empty();

        TransferService.Result result = service.initiate(request(a, b, "40.00"), ACTOR, newKey());

        assertThat(result.replayed()).isFalse();
        assertThat(result.transfer().status()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(result.transfer().journalEntryId()).isNotNull();
        assertThat(balance(a)).isEqualByComparingTo("60.00");
        assertThat(balance(b)).isEqualByComparingTo("40.00");
        assertThat(balances.reservedAmount(a.getId())).isEqualByComparingTo("0");
        assertThat(reservations.findByTransferId(result.transfer().id()).orElseThrow().getStatus())
                .isEqualTo(ReservationStatus.CONSUMED);
        assertThat(jdbc.queryForObject("select count(*) from outbox_events where aggregate_id = ? and event_type = 'TransferCompleted'",
                Integer.class, result.transfer().id())).isEqualTo(1);
    }

    @Test
    void insufficientFundsFailsTheTransferWithoutMovingMoney() {
        Account a = funded("10.00");
        Account b = empty();

        TransferService.Result result = service.initiate(request(a, b, "50.00"), ACTOR, newKey());

        assertThat(result.transfer().status()).isEqualTo(TransferStatus.FAILED);
        assertThat(result.transfer().failureReason()).contains("Insufficient funds");
        assertThat(balance(a)).isEqualByComparingTo("10.00");
        assertThat(balance(b)).isEqualByComparingTo("0");
        assertThat(reservations.findByTransferId(result.transfer().id()).isPresent()).isFalse();
    }

    @Test
    void repeatedRequestReturnsTheSameTransferAndMovesMoneyOnce() {
        Account a = funded("100.00");
        Account b = empty();
        String key = newKey();
        TransferDtos.Request request = request(a, b, "25.00");

        TransferService.Result first = service.initiate(request, ACTOR, key);
        TransferService.Result second = service.initiate(request, ACTOR, key);

        assertThat(second.replayed()).isTrue();
        assertThat(second.transfer().id()).isEqualTo(first.transfer().id());
        assertThat(balance(a)).isEqualByComparingTo("75.00");
        assertThrows(ConflictException.class, () -> service.initiate(request(a, b, "26.00"), ACTOR, key));
    }

    @Test
    void concurrentDuplicateRequestsCreateExactlyOneTransfer() throws Exception {
        Account a = funded("100.00");
        Account b = empty();
        String key = newKey();
        TransferDtos.Request request = request(a, b, "30.00");
        int threads = 5;
        CountDownLatch start = new CountDownLatch(1);
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Future<TransferService.Result>> futures = new ArrayList<>();
        for (int i = 0; i < threads; i++) {
            futures.add(pool.submit(() -> {
                start.await();
                return service.initiate(request, ACTOR, key);
            }));
        }
        start.countDown();

        UUID id = null;
        for (Future<TransferService.Result> f : futures) {
            UUID current = f.get().transfer().id();
            if (id == null) {
                id = current;
            }
            assertThat(current).isEqualTo(id);
        }
        pool.shutdownNow();

        assertThat(balance(a)).isEqualByComparingTo("70.00");
        assertThat(balance(b)).isEqualByComparingTo("30.00");
    }

    @Test
    void crashAfterReserveIsCompensatedAndFundsAreReleased() {
        Account a = funded("100.00");
        Account b = empty();
        String key = newKey();
        faults.arm(TransferFaultInjector.Step.RESERVE);

        assertThrows(InjectedFailureException.class, () -> service.initiate(request(a, b, "40.00"), ACTOR, key));

        Transfer transfer = byKey(key);
        assertThat(transfer.getStatus()).isEqualTo(TransferStatus.FAILED);
        assertThat(reservations.findByTransferId(transfer.getId()).orElseThrow().getStatus()).isEqualTo(ReservationStatus.RELEASED);
        assertThat(balance(a)).isEqualByComparingTo("100.00");
        assertThat(balances.availableBalance(a.getId())).isEqualByComparingTo("100.00");
    }

    @Test
    void crashAfterPostIsCompletedForwardByRecoveryWithoutMovingMoneyTwice() {
        Account a = funded("100.00");
        Account b = empty();
        String key = newKey();
        faults.arm(TransferFaultInjector.Step.POST);

        assertThrows(InjectedFailureException.class, () -> service.initiate(request(a, b, "40.00"), ACTOR, key));

        Transfer stuck = byKey(key);
        assertThat(stuck.getStatus()).isEqualTo(TransferStatus.POSTED);
        assertThat(balance(a)).isEqualByComparingTo("60.00");

        faults.disarm();
        recovery.recover(Instant.now().plusSeconds(5));

        assertThat(byKey(key).getStatus()).isEqualTo(TransferStatus.COMPLETED);
        assertThat(balance(a)).isEqualByComparingTo("60.00");
        assertThat(balance(b)).isEqualByComparingTo("40.00");
    }

    @Test
    void abandonedReservationIsAbortedByRecoveryOnceItIsStale() {
        Account a = funded("100.00");
        Account b = empty();
        String key = newKey();
        TransferDtos.Request request = request(a, b, "40.00");
        // Simulate a process that died right after reserving: run only the first two steps by hand.
        UUID id = steps.createPending(request, ACTOR, IdempotencyKeys.scope(ACTOR, TransferService.ENDPOINT, key), "hash");
        steps.reserve(id);
        assertThat(balances.availableBalance(a.getId())).isEqualByComparingTo("60.00");

        recovery.recover(Instant.now().minusSeconds(3600)); // too fresh to be considered stale
        assertThat(transfers.findById(id).orElseThrow().getStatus()).isEqualTo(TransferStatus.RESERVED);

        recovery.recover(Instant.now().plusSeconds(5));
        assertThat(transfers.findById(id).orElseThrow().getStatus()).isEqualTo(TransferStatus.FAILED);
        assertThat(balances.availableBalance(a.getId())).isEqualByComparingTo("100.00");
    }

    @Test
    void operatorCanReverseACompletedTransferExactlyOnce() {
        Account a = funded("100.00");
        Account b = empty();
        UUID id = service.initiate(request(a, b, "40.00"), ACTOR, newKey()).transfer().id();

        TransferDtos.Response reversed = service.compensate(id, "operator");
        TransferDtos.Response again = service.compensate(id, "operator");

        assertThat(reversed.status()).isEqualTo(TransferStatus.COMPENSATED);
        assertThat(reversed.reversalEntryId()).isNotNull();
        assertThat(again.reversalEntryId()).isEqualTo(reversed.reversalEntryId());
        assertThat(balance(a)).isEqualByComparingTo("100.00");
        assertThat(balance(b)).isEqualByComparingTo("0");
    }

    @Test
    void reservationsPreventSpendingTheSameFundsTwice() {
        Account a = funded("100.00");
        Account b = empty();
        UUID first = steps.createPending(request(a, b, "70.00"), ACTOR, IdempotencyKeys.scope(ACTOR, TransferService.ENDPOINT, newKey()), "h1");
        steps.reserve(first); // 70 held, 30 available

        TransferService.Result second = service.initiate(request(a, b, "50.00"), ACTOR, newKey());

        assertThat(second.transfer().status()).isEqualTo(TransferStatus.FAILED);
        assertThat(second.transfer().failureReason()).contains("Insufficient funds");
        steps.abort(first, "cleanup");
    }
}
