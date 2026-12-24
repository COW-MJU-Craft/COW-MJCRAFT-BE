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
 * 입금 기한이 지난 입금 대기 주문의 자동 취소.
 *
 * <p>주문은 지우지 않는다. {@code CANCELED} 상태와 취소 시각·사유({@link #AUTO_CANCEL_REASON})가
 * 남아 관리자 화면에서 그대로 보인다. 주문 생성 때 줄인 재고는 취소하면서 되돌린다.
 */
@Service
@RequiredArgsConstructor
public class OrderAutoCancelService {

    public static final String AUTO_CANCEL_REASON = "입금 기한 초과 (자동 취소)";

    private final OrderRepository orderRepository;
    private final OrderBuyerRepository orderBuyerRepository;
    private final MailOutboxService mailOutboxService;
    private final OrderLookupLinkBuilder orderLookupLinkBuilder;
    private final OrderStockService orderStockService;

    /**
     * 취소 대상 주문 ID.
     *
     * @param deadlineFrom 입금 기한이 이 시각 이후인 주문만 고른다. 기능을 켜기 전부터
     *                     기한이 지나 있던 주문을 한꺼번에 취소하지 않기 위한 하한이다.
     */
    @Transactional(readOnly = true)
    public List<Long> findExpiredOrderIds(LocalDateTime now, LocalDateTime deadlineFrom) {
        return orderRepository.findExpiredPendingDepositIds(OrderStatus.PENDING_DEPOSIT, now, deadlineFrom);
    }

    /**
     * 주문 하나를 취소한다. 주문마다 트랜잭션을 따로 써서 한 건의 실패가 나머지를 막지 않게 한다.
     *
     * <p>대상 목록을 뽑은 뒤 관리자가 입금 확인을 했을 수 있으므로, 행을 잠근 다음 상태와 기한을 다시 본다.
     *
     * @return 실제로 취소했으면 true
     */
    @Transactional
    public boolean cancelIfExpired(Long orderId, LocalDateTime now) {
        Order order = orderRepository.findByIdForUpdate(orderId).orElse(null);
        if (order == null
                || order.getStatus() != OrderStatus.PENDING_DEPOSIT
                || order.getDepositDeadline() == null
                || !order.getDepositDeadline().isBefore(now)) {
            return false;
        }

        OrderStatusTransitionPolicy.validate(order.getStatus(), OrderStatus.CANCELED);
        // 재고 차감이 입금 확인 시점이던 때 만들어진 주문은 줄인 재고가 없으므로 되돌리지 않는다.
        if (order.getStockDeductedAt() != null) {
            orderStockService.restoreOnCanceled(orderId);
        }
        order.cancelPendingDeposit(now, AUTO_CANCEL_REASON);

        OrderBuyer buyer = orderBuyerRepository.findById(orderId).orElse(null);
        if (buyer != null) {
            mailOutboxService.enqueueStatusMail(
                    MailOutboxEventType.CANCELED,
                    order.getId(),
                    buyer.getEmail(),
                    buyer.getName(),
                    order.getOrderNo(),
                    orderLookupLinkBuilder.build(order.getOrderNo()),
                    AUTO_CANCEL_REASON,
                    now
            );
        }
        return true;
    }
}
