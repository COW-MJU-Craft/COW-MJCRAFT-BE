package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderBuyer;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 입금 기한이 오늘인 입금 대기 주문에 입금 안내 메일을 한 번 적재한다.
 */
@Service
@RequiredArgsConstructor
public class OrderDepositReminderService {

    private final OrderRepository orderRepository;
    private final OrderBuyerRepository orderBuyerRepository;
    private final MailOutboxService mailOutboxService;
    private final OrderLookupLinkBuilder orderLookupLinkBuilder;

    /** 기한이 아직 지나지 않았고 오늘 안에 끝나는 입금 대기 주문 ID. */
    @Transactional(readOnly = true)
    public List<Long> findDueTodayOrderIds(LocalDateTime now) {
        return orderRepository.findIdsByStatusAndDepositDeadlineBetween(
                OrderStatus.PENDING_DEPOSIT, now, startOfTomorrow(now));
    }

    /**
     * 주문 하나의 안내 메일을 적재한다. 주문마다 트랜잭션을 따로 써서 한 건의 실패가 나머지를 막지 않게 한다.
     *
     * <p>대상 목록을 뽑은 뒤 입금 확인이나 취소가 됐을 수 있으므로, 행을 잠근 다음 상태와 기한을 다시 본다.
     *
     * @return 실제로 적재했으면 true
     */
    @Transactional
    public boolean remindIfDueToday(Long orderId, LocalDateTime now) {
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null
                || order.getStatus() != OrderStatus.PENDING_DEPOSIT
                || order.getDepositDeadline().isBefore(now)
                || !order.getDepositDeadline().isBefore(startOfTomorrow(now))
                || mailOutboxService.isEnqueued(MailOutboxEventType.DEPOSIT_REMINDER, orderId)) {
            return false;
        }
        OrderBuyer buyer = orderBuyerRepository.findById(orderId).orElse(null);
        if (buyer == null) {
            return false;
        }
        mailOutboxService.enqueueDepositReminder(
                orderId,
                buyer.getEmail(),
                buyer.getName(),
                order.getOrderNo(),
                orderLookupLinkBuilder.build(order.getOrderNo()),
                order.getDepositDeadline()
        );
        return true;
    }

    private LocalDateTime startOfTomorrow(LocalDateTime now) {
        return now.toLocalDate().plusDays(1).atStartOfDay();
    }
}
