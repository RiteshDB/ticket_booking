package com.ticketing.platform.payment.repository;

import com.ticketing.platform.payment.domain.Payment;
import com.ticketing.platform.payment.domain.PaymentStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface PaymentRepository extends JpaRepository<Payment, UUID> {
    /** Amount and currency only. Reading these does not load the entity into the session. */
    record Terms(long amountMinor, String currency) {}

    @Query("select new com.ticketing.platform.payment.repository.PaymentRepository$Terms(p.amountMinor, p.currency) "
            + "from Payment p where p.id = :id")
    Optional<Terms> findTerms(@Param("id") UUID id);

    Optional<Payment> findByCustomerIdAndRequestId(UUID customerId, UUID requestId);

    Optional<Payment> findByIdAndCustomerId(UUID id, UUID customerId);

    List<Payment> findByHoldId(UUID holdId);

    @Query("select p.showId from Payment p where p.id = :id and p.customerId = :customerId")
    Optional<UUID> findOwnedShowId(@Param("id") UUID id, @Param("customerId") UUID customerId);

    @Query("select p.showId from Payment p where p.id = :id")
    Optional<UUID> findShowId(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.id = :id")
    Optional<Payment> lockById(@Param("id") UUID id);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payment p where p.id = :id and p.customerId = :customerId")
    Optional<Payment> lockOwned(@Param("id") UUID id, @Param("customerId") UUID customerId);

    boolean existsByHoldIdAndStatusAndAmountMinorAndCurrency(UUID holdId, PaymentStatus status,
                                                             long amountMinor, String currency);

    // One atomic statement. A concurrent success holds the row lock, so this re-checks the status.
    @Modifying(clearAutomatically = true, flushAutomatically = true)
    @Query("update Payment p set p.status = com.ticketing.platform.payment.domain.PaymentStatus.EXPIRED, "
            + "p.completedAt = p.expiresAt, p.updatedAt = :now, p.version = p.version + 1 "
            + "where p.status = com.ticketing.platform.payment.domain.PaymentStatus.PENDING and p.expiresAt <= :now")
    int expireOverdue(@Param("now") Instant now);
}

