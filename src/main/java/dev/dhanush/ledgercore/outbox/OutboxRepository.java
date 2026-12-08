package dev.dhanush.ledgercore.outbox;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.util.List;
import java.util.UUID;

public interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * Claims the oldest unpublished events. {@code FOR UPDATE SKIP LOCKED} lets several relay instances
     * run side by side without publishing the same row twice at the same time.
     */
    @Query(value = "select * from outbox_events where published_at is null order by created_at, id limit :limit for update skip locked",
            nativeQuery = true)
    List<OutboxEvent> lockNextBatch(@Param("limit") int limit);

    long countByPublishedAtIsNull();
}
