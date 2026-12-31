package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

@Slf4j
@Service
@RequiredArgsConstructor
public class MailOutboxDeliveryService {

    private final OrderMailContentReader orderMailContentReader;
    private final EmailService emailService;

    public void deliver(MailOutboxMessage message) {
        OrderMailContent content = orderMailContentReader.read(message.orderId());
        if (isOutdatedReminder(message, content)) {
            log.info("입금 안내 메일 생략: outboxId={}, orderStatus={}", message.id(), content.status());
            return;
        }
        emailService.sendOrderMail(message, content);
    }

    /**
     * 적재한 뒤 입금 확인·취소가 됐거나, 재시도하는 사이 기한이 지난 입금 안내인지.
     * 생략한 메일은 다시 시도할 필요가 없으므로 대기열에서는 발송 완료와 같이 처리된다.
     */
    private boolean isOutdatedReminder(MailOutboxMessage message, OrderMailContent content) {
        return message.eventType() == MailOutboxEventType.DEPOSIT_REMINDER
                && (content.status() != OrderStatus.PENDING_DEPOSIT
                || message.depositDeadline().isBefore(LocalDateTime.now()));
    }
}
