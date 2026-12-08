package dev.dhanush.ledgercore.transfer;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;

public interface BalanceReservationRepository extends JpaRepository<BalanceReservation, UUID> {
    Optional<BalanceReservation> findByTransferId(UUID transferId);

    @Query("select sum(r.amount) from BalanceReservation r where r.accountId = :accountId and r.status = :status")
    BigDecimal sumByAccountAndStatus(@Param("accountId") UUID accountId, @Param("status") ReservationStatus status);
}
