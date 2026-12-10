package com.pesabook.events;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.UUID;

public interface OutboxRepository extends JpaRepository<OutboxEvent, UUID> {

    /**
     * The oldest unsent events, locked for this transaction. SKIP LOCKED lets
     * several instances run the relay at once, each taking a different batch
     * instead of queueing behind one another or sending the same rows twice.
     */
    @Query(value = """
            select * from outbox_event
            where published_at is null
            order by created_at
            limit :batch
            for update skip locked
            """, nativeQuery = true)
    List<OutboxEvent> lockNextBatch(@Param("batch") int batch);

    List<OutboxEvent> findByAggregateIdOrderByCreatedAt(UUID aggregateId);
}
