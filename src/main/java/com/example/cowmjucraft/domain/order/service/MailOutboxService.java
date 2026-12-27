package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.entity.MailOutbox;
import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.repository.MailOutboxRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 메일 대기열 적재와 발송 상태 관리.
 *
 * <p>적재 버전은 "같은 주문·같은 종류의 현재 최대 버전 + 1"로 매긴다. 두 요청이 동시에 계산하면
 * 같은 값이 나와 유니크 제약에 걸리므로, 적재하는 쪽은 반드시 해당 주문 행을 잠근
 * ({@code OrderRepository.findByIdForUpdate}) 트랜잭션 안에서 호출해야 한다.
 * 주문 생성은 아직 다른 트랜잭션이 볼 수 없는 새 주문이라 예외다.
 */
@Service
@RequiredArgsConstructor
public class MailOutboxService {

    private static final int MAX_ERROR_LENGTH = 1000;

    private final MailOutboxRepository mailOutboxRepository;

    @Transactional
    public void enqueueOrderViewLink(
            Long orderId,
            String recipient,
            String buyerName,
            String orderNo,
            String viewUrl,
            LocalDateTime depositDeadline
    ) {
        enqueue(MailOutboxEventType.ORDER_VIEW_LINK, orderId, recipient, buyerName, orderNo, viewUrl, null, null, depositDeadline);
    }

    @Transactional
    public void enqueueDepositReminder(
            Long orderId,
            String recipient,
            String buyerName,
            String orderNo,
            String viewUrl,
            LocalDateTime depositDeadline
    ) {
        enqueue(MailOutboxEventType.DEPOSIT_REMINDER, orderId, recipient, buyerName, orderNo, viewUrl, null, null, depositDeadline);
    }

    /** 이 주문에 이 종류의 메일을 적재한 적이 있는지. 발송 성공 여부는 보지 않는다. */
    @Transactional(readOnly = true)
    public boolean isEnqueued(MailOutboxEventType eventType, Long orderId) {
        return mailOutboxRepository.findMaxAggregateVersion(eventType, orderId).isPresent();
    }

    @Transactional
    public void enqueueStatusMail(
            MailOutboxEventType eventType,
            Long orderId,
            String recipient,
            String buyerName,
            String orderNo,
            String viewUrl,
            String reason,
            LocalDateTime eventAt
    ) {
        enqueue(eventType, orderId, recipient, buyerName, orderNo, viewUrl, reason, eventAt, null);
    }

    @Transactional
    public List<MailOutboxMessage> claimBatch(LocalDateTime now, LocalDateTime staleBefore, int batchSize) {
        return mailOutboxRepository.findReadyForUpdate(now, staleBefore, batchSize).stream()
                .map(outbox -> {
                    outbox.claim(now, UUID.randomUUID().toString());
                    return new MailOutboxMessage(outbox);
                })
                .toList();
    }

    @Transactional
    public void markSent(Long id, String claimToken, LocalDateTime now) {
        mailOutboxRepository.findById(id)
                .filter(outbox -> outbox.isClaimedBy(claimToken))
                .ifPresent(outbox -> outbox.markSent(now));
    }

    @Transactional
    public void markDeliveryFailed(
            Long id,
            String claimToken,
            String error,
            LocalDateTime nextAttemptAt,
            int maxAttempts
    ) {
        mailOutboxRepository.findById(id)
                .filter(outbox -> outbox.isClaimedBy(claimToken))
                .ifPresent(outbox -> outbox.markDeliveryFailed(truncate(error), nextAttemptAt, maxAttempts));
    }

    private void enqueue(
            MailOutboxEventType eventType,
            Long orderId,
            String recipient,
            String buyerName,
            String orderNo,
            String viewUrl,
            String reason,
            LocalDateTime eventAt,
            LocalDateTime depositDeadline
    ) {
        LocalDateTime now = LocalDateTime.now();
        long nextVersion = mailOutboxRepository.findMaxAggregateVersion(eventType, orderId).orElse(0L) + 1;
        mailOutboxRepository.save(new MailOutbox(
                eventType,
                orderId,
                nextVersion,
                recipient,
                buyerName,
                orderNo,
                viewUrl,
                reason,
                eventAt,
                depositDeadline,
                now
        ));
    }

    private String truncate(String error) {
        String value = error == null ? "Unknown mail delivery error" : error;
        return value.length() <= MAX_ERROR_LENGTH ? value : value.substring(0, MAX_ERROR_LENGTH);
    }
}
