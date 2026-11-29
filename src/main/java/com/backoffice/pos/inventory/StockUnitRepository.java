package com.backoffice.pos.inventory;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.List;
import java.util.Optional;

public interface StockUnitRepository extends JpaRepository<StockUnit, Long> {

    List<StockUnit> findByVariantIdOrderByCreatedAtAsc(Long variantId);

    List<StockUnit> findByVariantIdAndStatus(Long variantId, UnitStatus status);

    List<StockUnit> findByOrderItemIdAndStatus(Long orderItemId, UnitStatus status);

    long countByVariantIdAndStatus(Long variantId, UnitStatus status);

    boolean existsByBusinessIdAndSerial(Long businessId, String serial);

    Optional<StockUnit> findByBusinessIdAndSerial(Long businessId, String serial);

    /**
     * Look a unit up by a scanned code: matches its serial OR ANY captured
     * per-unit value (IMEI1, IMEI2, …). Prefers an in-stock unit, then the most
     * recent. Trailing/leading whitespace on the code should be trimmed by the caller.
     */
    @Query(value = """
            SELECT * FROM stock_units u
            WHERE u.business_id = :bid
              AND ( u.serial = :code
                 OR EXISTS (SELECT 1 FROM jsonb_each_text(u.attributes) e WHERE e.value = :code) )
            ORDER BY CASE WHEN u.status = 'IN_STOCK' THEN 0 ELSE 1 END, u.id DESC
            LIMIT 1
            """, nativeQuery = true)
    Optional<StockUnit> findByBusinessIdAndCode(@Param("bid") Long businessId, @Param("code") String code);
}
