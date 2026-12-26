package com.example.cowmjucraft.domain.item.repository;

import org.springframework.data.repository.query.Param;
import org.springframework.data.jpa.repository.Query;
import java.util.Set;
import java.util.Collection;
import com.example.cowmjucraft.domain.item.entity.ItemOptionGroup;
import java.util.List;
import org.springframework.data.jpa.repository.JpaRepository;

public interface ItemOptionGroupRepository extends JpaRepository<ItemOptionGroup, Long> {

    List<ItemOptionGroup> findByItemIdOrderBySortOrderAsc(Long itemId);

    List<ItemOptionGroup> findByItemIdInOrderBySortOrderAsc(List<Long> itemIds);

    boolean existsByItemId(Long itemId);

    boolean existsByItemIdAndRequiredTrue(Long itemId);

    boolean existsByItemIdAndSortOrder(Long itemId, int sortOrder);

    /** 주어진 상품 중 필수 옵션 그룹이 있는 상품의 id — 그런 상품은 재고를 옵션값 단위로만 관리한다. */
    @Query("select distinct g.item.id from ItemOptionGroup g where g.item.id in :itemIds and g.required = true")
    Set<Long> findItemIdsWithRequiredGroup(@Param("itemIds") Collection<Long> itemIds);
}
