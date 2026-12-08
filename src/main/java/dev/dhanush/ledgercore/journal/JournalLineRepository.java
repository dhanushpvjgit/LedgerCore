package dev.dhanush.ledgercore.journal;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public interface JournalLineRepository extends JpaRepository<JournalLine, UUID> {

    /** Sum of one direction for an account over entries posted at or before {@code asOf}; null when there are none. */
    @Query("select sum(l.amount) from JournalLine l where l.account.id = :accountId and l.direction = :direction and l.entry.postedAt <= :asOf")
    BigDecimal sumUpTo(@Param("accountId") UUID accountId, @Param("direction") PostingDirection direction, @Param("asOf") Instant asOf);

    /** Same as {@link #sumUpTo} but strictly before {@code before} (used for statement opening balances). */
    @Query("select sum(l.amount) from JournalLine l where l.account.id = :accountId and l.direction = :direction and l.entry.postedAt < :before")
    BigDecimal sumBefore(@Param("accountId") UUID accountId, @Param("direction") PostingDirection direction, @Param("before") Instant before);

    /** Lines of one account posted in the half-open window [from, to), oldest first. */
    @Query("select l from JournalLine l join fetch l.entry e where l.account.id = :accountId and e.postedAt >= :from and e.postedAt < :to order by e.postedAt, e.id, l.lineNumber")
    List<JournalLine> findStatementLines(@Param("accountId") UUID accountId, @Param("from") Instant from, @Param("to") Instant to);

    /** Rows of (accountId, direction, total) for every account: the journal-derived balances. */
    @Query("select l.account.id, l.direction, sum(l.amount) from JournalLine l group by l.account.id, l.direction")
    List<Object[]> totalsByAccountAndDirection();

    /** Rows of (direction, total) across the whole ledger: the trial balance. */
    @Query("select l.direction, sum(l.amount) from JournalLine l group by l.direction")
    List<Object[]> totalsByDirection();

    /** Ids of journal entries whose debits and credits differ. The database trigger should make this empty. */
    @Query("select l.entry.id from JournalLine l group by l.entry.id having sum(case when l.direction = :debit then l.amount else -l.amount end) <> 0")
    List<UUID> unbalancedEntryIds(@Param("debit") PostingDirection debit);
}
