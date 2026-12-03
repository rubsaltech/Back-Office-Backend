package com.backoffice.pos.order;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.Optional;

public interface OrderRepository extends JpaRepository<Order, Long> {

    Page<Order> findByBusinessId(Long businessId, Pageable pageable);

    Page<Order> findByBusinessIdAndStatus(Long businessId, OrderStatus status, Pageable pageable);

    Optional<Order> findByIdAndBusinessId(Long id, Long businessId);

    long countByBusinessId(Long businessId);

    // --- store-scoped ---
    Page<Order> findByStoreId(Long storeId, Pageable pageable);

    Page<Order> findByStoreIdAndStatus(Long storeId, OrderStatus status, Pageable pageable);

    Optional<Order> findByIdAndStoreId(Long id, Long storeId);

    // --- dashboard aggregates (exclude non-revenue statuses: VOID + EXCHANGED) ---
    @Query("""
            select coalesce(sum(o.total), 0) from Order o
            where o.storeId = :storeId and o.status not in :excluded""")
    BigDecimal sumTotalByStore(@Param("storeId") Long storeId, @Param("excluded") java.util.Collection<OrderStatus> excluded);

    @Query("""
            select coalesce(sum(o.total), 0) from Order o
            where o.storeId = :storeId and o.status not in :excluded
              and o.createdAt >= :from and o.createdAt < :to""")
    BigDecimal sumTotalByStoreBetween(@Param("storeId") Long storeId, @Param("excluded") java.util.Collection<OrderStatus> excluded,
                                      @Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            select count(o) from Order o
            where o.storeId = :storeId and o.status not in :excluded
              and o.createdAt >= :from and o.createdAt < :to""")
    long countByStoreBetween(@Param("storeId") Long storeId, @Param("excluded") java.util.Collection<OrderStatus> excluded,
                             @Param("from") Instant from, @Param("to") Instant to);

    @Query("""
            select count(o) from Order o
            where o.storeId = :storeId and o.status not in :excluded""")
    long countByStoreExcluding(@Param("storeId") Long storeId, @Param("excluded") java.util.Collection<OrderStatus> excluded);

    /** Highest order number issued for a business (for the next running number). */
    Optional<Order> findTopByBusinessIdOrderByOrderNumberDesc(Long businessId);

    boolean existsByBusinessIdAndReceiptCode(Long businessId, String receiptCode);

    /** The active (not superseded) order in a receipt chain — the latest one whose
     *  status is not EXCHANGED. Used when a cashier scans a receipt barcode. */
    Optional<Order> findTopByStoreIdAndReceiptCodeAndStatusNotOrderByOrderNumberDesc(
            Long storeId, String receiptCode, OrderStatus status);
}
