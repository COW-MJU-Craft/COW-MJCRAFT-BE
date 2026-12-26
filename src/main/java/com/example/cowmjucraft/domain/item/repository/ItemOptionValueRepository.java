package com.example.cowmjucraft.domain.item.repository;

import com.example.cowmjucraft.domain.item.entity.ItemOptionValue;
import jakarta.persistence.LockModeType;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ItemOptionValueRepository extends JpaRepository<ItemOptionValue, Long> {

    List<ItemOptionValue> findByOptionGroupIdOrderBySortOrderAsc(Long optionGroupId);

    List<ItemOptionValue> findByOptionGroupIdInOrderBySortOrderAsc(List<Long> optionGroupIds);

    boolean existsByOptionGroupIdAndSortOrder(Long optionGroupId, int sortOrder);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from ItemOptionValue v where v.id = :id")
    Optional<ItemOptionValue> findByIdForUpdate(@Param("id") Long id);

    /** 여러 옵션값을 id 오름차순으로 한 번에 잠근다 — 상품을 먼저 잠근 뒤에 호출한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select v from ItemOptionValue v where v.id in :ids order by v.id asc")
    List<ItemOptionValue> findAllByIdInForUpdate(@Param("ids") Collection<Long> ids);
}
