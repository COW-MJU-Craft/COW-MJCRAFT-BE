package com.example.cowmjucraft.domain.payout.repository;

import com.example.cowmjucraft.domain.payout.entity.Payout;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Optional;

public interface PayoutRepository extends JpaRepository<Payout, Long> {

    Optional<Payout> findByProjectId(Long projectId);

    boolean existsByProjectId(Long projectId);

    /**
     * 정산서나 정산 항목을 바꾸기 전에 정산서 행을 잠근다. 합계가 정산서 행에 저장되므로, 잠그지 않으면
     * 동시에 들어온 변경이 서로의 합계를 옛값으로 덮어쓴다. 최신 항목을 읽으려면 트랜잭션의 첫 조회여야 한다.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select p from Payout p where p.id = :payoutId")
    Optional<Payout> findByIdForUpdate(@Param("payoutId") Long payoutId);
}
