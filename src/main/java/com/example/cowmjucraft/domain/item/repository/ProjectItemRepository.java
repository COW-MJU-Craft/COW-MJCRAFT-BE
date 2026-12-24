package com.example.cowmjucraft.domain.item.repository;

import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ProjectItemRepository extends JpaRepository<ProjectItem, Long> {

    // soft delete된 상품은 client·admin 목록 모두에서 제외한다(deleted_at IS NULL).
    @Query("""
    select pi from ProjectItem pi
    where pi.project.id = :projectId and pi.deletedAt is null
    order by pi.createdAt desc, pi.id desc
""")
    List<ProjectItem> findByProjectIdOrderByCreatedAtDescIdDesc(@Param("projectId") Long projectId);

    boolean existsByProjectId(Long projectId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select pi from ProjectItem pi where pi.id = :id")
    Optional<ProjectItem> findByIdForUpdate(@Param("id") Long id);

    /** 여러 상품을 id 오름차순으로 한 번에 잠근다 — 재고를 쓰는 모든 경로가 같은 순서를 지켜 교착을 피한다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select pi from ProjectItem pi where pi.id in :ids order by pi.id asc")
    List<ProjectItem> findAllByIdInForUpdate(@Param("ids") Collection<Long> ids);

    /** 프로젝트 소속 상품(삭제된 항목 포함)을 id 오름차순으로 잠근다 — 프로젝트 삭제 시 상품 행을 덮어쓰기 전에 쓴다. */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select pi from ProjectItem pi where pi.project.id = :projectId order by pi.id asc")
    List<ProjectItem> findAllByProjectIdForUpdate(@Param("projectId") Long projectId);
}
