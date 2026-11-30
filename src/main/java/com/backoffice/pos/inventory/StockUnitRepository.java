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

    boolean existsByBusinessIdAndBarcode(Long businessId, String barcode);

    /**
     * Look a unit up by its scanned barcode (prefers an in-stock piece, then the
     * most recent). Trailing/leading whitespace should be trimmed by the caller.
     */
    @Query(value = """
            SELECT * FROM stock_units u
            WHERE u.business_id = :bid AND u.barcode = :code
            ORDER BY CASE WHEN u.status = 'IN_STOCK' THEN 0 ELSE 1 END, u.id DESC
            LIMIT 1
            """, nativeQuery = true)
    Optional<StockUnit> findByBusinessIdAndBarcode(@Param("bid") Long businessId, @Param("code") String code);
}
