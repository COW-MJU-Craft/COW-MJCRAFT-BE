package com.example.cowmjucraft.domain.order.repository;

import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import jakarta.persistence.LockModeType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface OrderRepository extends JpaRepository<Order, Long> {

    boolean existsByIdAndRepresentativeProjectId(Long orderId, Long projectId);

    boolean existsByOrderNo(String orderNo);

    /** 대소문자만 다른 후보들로 주문번호를 찾는다. */
    List<Order> findAllByOrderNoIn(Collection<String> orderNos);

    /** 입금 기한이 지난 입금 대기 주문. 기한이 {@code deadlineFrom} 이전인 주문은 제외한다. */
    @Query("""
            select o.id
            from Order o
            where o.status = :status
              and o.depositDeadline < :now
              and o.depositDeadline >= :deadlineFrom
            order by o.id asc
            """)
    List<Long> findExpiredPendingDepositIds(
            @Param("status") OrderStatus status,
            @Param("now") LocalDateTime now,
            @Param("deadlineFrom") LocalDateTime deadlineFrom
    );

    /** 입금 기한이 {@code from} 이상 {@code until} 미만인 주문. */
    @Query("""
            select o.id
            from Order o
            where o.status = :status
              and o.depositDeadline >= :from
              and o.depositDeadline < :until
            order by o.id asc
            """)
    List<Long> findIdsByStatusAndDepositDeadlineBetween(
            @Param("status") OrderStatus status,
            @Param("from") LocalDateTime from,
            @Param("until") LocalDateTime until
    );

    /** 고객의 주문 목록. 최신 주문이 먼저 온다. */
    List<Order> findAllByCustomerIdOrderByCreatedAtDescIdDesc(Long customerId);

    /** 불러오기가 참조하는 "가장 최근 주문". */
    Optional<Order> findFirstByCustomerIdOrderByCreatedAtDescIdDesc(Long customerId);

    /** 소유권 검증을 포함한 단건 조회. 남의 주문이면 비어 있는 결과가 온다. */
    Optional<Order> findByIdAndCustomerId(Long orderId, Long customerId);


    @Query("""
            select o
            from Order o
            where (:projectId is null or o.representativeProject.id = :projectId)
              and (:startAt is null or o.createdAt >= :startAt)
              and (:endAtExclusive is null or o.createdAt < :endAtExclusive)
              and (:status is null or o.status = :status)
              and (:fulfillmentMethod is null or exists (
                    select f.orderId
                    from OrderFulfillment f
                    where f.order = o
                      and f.method = :fulfillmentMethod
              ))
            order by o.createdAt desc, o.id desc
            """)
    List<Order> findAllByFilters(
            @Param("projectId") Long projectId,
            @Param("startAt") LocalDateTime startAt,
            @Param("endAtExclusive") LocalDateTime endAtExclusive,
            @Param("status") OrderStatus status,
            @Param("fulfillmentMethod") OrderFulfillmentMethod fulfillmentMethod
    );

    /**
     * 기간 조건이 없는 목록 조회. 목록과 내보내기가 같은 필터 규칙을 쓰도록
     * JPQL은 위 메서드 한 벌만 유지한다.
     */
    default List<Order> findAllByFilters(
            Long projectId,
            OrderStatus status,
            OrderFulfillmentMethod fulfillmentMethod
    ) {
        return findAllByFilters(projectId, null, null, status, fulfillmentMethod);
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id = :orderId")
    Optional<Order> findByIdForUpdate(@Param("orderId") Long orderId);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select o from Order o where o.id in :orderIds order by o.id asc")
    List<Order> findAllByIdInForUpdate(@Param("orderIds") List<Long> orderIds);
}
