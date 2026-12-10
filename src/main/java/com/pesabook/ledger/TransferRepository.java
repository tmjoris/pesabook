package com.pesabook.ledger;

import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface TransferRepository extends JpaRepository<Transfer, UUID> {

    Optional<Transfer> findByReverses(UUID reverses);

    boolean existsByReverses(UUID reverses);

    /**
     * One page of a status, newest first, ordered by (created_at, id) so two
     * transfers created in the same microsecond still have a fixed order.
     */
    @Query("""
            select t from Transfer t
            where t.status = :status
            order by t.createdAt desc, t.id desc
            """)
    List<Transfer> firstPage(@Param("status") TransferStatus status, Pageable page);

    /**
     * The page after a cursor. Seeking past the last row seen rather than
     * skipping an offset keeps every page as cheap as the first, and a transfer
     * leaving the queue between pages cannot shift a row onto the wrong page.
     */
    @Query("""
            select t from Transfer t
            where t.status = :status
              and (t.createdAt < :createdAt or (t.createdAt = :createdAt and t.id < :id))
            order by t.createdAt desc, t.id desc
            """)
    List<Transfer> pageAfter(@Param("status") TransferStatus status,
                             @Param("createdAt") Instant createdAt,
                             @Param("id") UUID id,
                             Pageable page);

    /**
     * Counts every attempt, not only the ones that were posted.
     *
     * A sender who keeps trying after being held or blocked is a stronger
     * signal than one who stops, so counting only successes would let a
     * determined attacker sit just under the threshold forever.
     */
    @Query("""
            select count(t) from Transfer t
            where t.sourceAccount = :accountId
              and t.createdAt >= :since
              and t.reverses is null
            """)
    long countAttemptsFromAccountSince(@Param("accountId") UUID accountId,
                                       @Param("since") Instant since);

    @Query("""
            select count(t) from Transfer t
            where t.sourceAccount = :accountId
              and t.createdAt >= :since
              and t.status = com.pesabook.ledger.TransferStatus.POSTED
            """)
    long countPostedFromAccountSince(@Param("accountId") UUID accountId,
                                     @Param("since") Instant since);

    @Query("""
            select t.amountMinor from Transfer t
            where t.sourceAccount = :accountId
              and t.status = com.pesabook.ledger.TransferStatus.POSTED
            order by t.createdAt desc
            limit :sampleSize
            """)
    List<Long> recentAmountsFromAccount(@Param("accountId") UUID accountId,
                                        @Param("sampleSize") int sampleSize);

    @Query("""
            select count(t) from Transfer t
            where t.sourceAccount = :sourceAccount
              and t.targetAccount = :targetAccount
              and t.status = com.pesabook.ledger.TransferStatus.POSTED
            """)
    long countPostedBetween(@Param("sourceAccount") UUID sourceAccount,
                            @Param("targetAccount") UUID targetAccount);
}
