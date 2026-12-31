package com.example.cowmjucraft.domain.order.repository;

import com.example.cowmjucraft.domain.order.entity.MailOutbox;
import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import java.time.LocalDateTime;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface MailOutboxRepository extends JpaRepository<MailOutbox, Long> {

    /** 같은 주문·같은 종류로 적재된 메일의 가장 큰 버전. 적재된 적이 없으면 비어 있다. */
    @Query("""
            select max(o.aggregateVersion)
            from MailOutbox o
            where o.eventType = :eventType and o.aggregateId = :aggregateId
            """)
    Optional<Long> findMaxAggregateVersion(
            @Param("eventType") MailOutboxEventType eventType,
            @Param("aggregateId") Long aggregateId
    );

    @Query("""
            select distinct o.aggregateId
            from MailOutbox o
            where o.eventType = :eventType and o.aggregateId in :aggregateIds
            """)
    Set<Long> findEnqueuedAggregateIds(
            @Param("eventType") MailOutboxEventType eventType,
            @Param("aggregateIds") Collection<Long> aggregateIds
    );

    @Query(value = """
            SELECT *
            FROM mail_outboxes
            WHERE (status = 'PENDING' AND next_attempt_at <= :now)
               OR (status = 'PROCESSING' AND claimed_at <= :staleBefore)
            ORDER BY id
            LIMIT :batchSize
            FOR UPDATE SKIP LOCKED
            """, nativeQuery = true)
    List<MailOutbox> findReadyForUpdate(
            @Param("now") LocalDateTime now,
            @Param("staleBefore") LocalDateTime staleBefore,
            @Param("batchSize") int batchSize
    );
}
