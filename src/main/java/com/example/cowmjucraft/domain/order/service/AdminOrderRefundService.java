package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.dto.response.AdminOrderStatusResponseDto;
import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderBuyer;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import java.time.LocalDateTime;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminOrderRefundService {

    private final OrderRepository orderRepository;
    private final OrderBuyerRepository orderBuyerRepository;
    private final OrderLookupLinkBuilder orderLookupLinkBuilder;
    private final MailOutboxService mailOutboxService;
    private final OrderStockService orderStockService;

    @Transactional
    public AdminOrderStatusResponseDto confirmRefund(Long orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new OrderException(OrderErrorType.ORDER_NOT_FOUND, "orderId=" + orderId));

        OrderStatusTransitionPolicy.validate(order.getStatus(), OrderStatus.REFUNDED);

        // 환불 요청만으로는 되돌리지 않는다 — 실제로 환불이 끝났을 때 재고와 공동구매 달성 수량을 되돌린다.
        // 락 순서: 주문(위에서 잠금) → 상품 → 옵션값. 중복 복구는 주문 락과 한 번뿐인 상태 전이가 막는다.
        orderStockService.restoreOnRefunded(orderId, order.getStockDeductedAt() != null);

        LocalDateTime now = LocalDateTime.now();
        order.confirmRefund(now);

        OrderBuyer buyer = orderBuyerRepository.findById(orderId)
                .orElseThrow(() -> new OrderException(OrderErrorType.BUYER_NOT_FOUND, "orderId=" + orderId));

        mailOutboxService.enqueueStatusMail(
                MailOutboxEventType.REFUNDED,
                order.getId(),
                buyer.getEmail(),
                buyer.getName(),
                order.getOrderNo(),
                orderLookupLinkBuilder.build(order.getOrderNo()),
                null,
                now
        );

        return new AdminOrderStatusResponseDto(order.getId(), order.getStatus().name());
    }
}
