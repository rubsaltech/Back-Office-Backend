package com.backoffice.pos.label;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.Pageable;
import org.springframework.data.jpa.repository.JpaRepository;

import java.util.Collection;
import java.util.List;
import java.util.Optional;

public interface LabelRepository extends JpaRepository<Label, Long> {

    Page<Label> findByStoreId(Long storeId, Pageable pageable);

    Page<Label> findByStoreIdAndNameContainingIgnoreCase(Long storeId, String name, Pageable pageable);

    List<Label> findByStoreIdOrderByNameAsc(Long storeId);

    Optional<Label> findByIdAndStoreId(Long id, Long storeId);

    boolean existsByStoreIdAndName(Long storeId, String name);

    List<Label> findByStoreIdAndIdInOrderByNameAsc(Long storeId, Collection<Long> ids);
}
