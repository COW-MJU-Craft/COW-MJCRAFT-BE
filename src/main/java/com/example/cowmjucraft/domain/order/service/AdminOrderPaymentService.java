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
public class AdminOrderPaymentService {

    private final OrderRepository orderRepository;
    private final OrderStockService orderStockService;
    private final OrderBuyerRepository orderBuyerRepository;
    private final OrderLookupLinkBuilder orderLookupLinkBuilder;
    private final MailOutboxService mailOutboxService;

    @Transactional
    public AdminOrderStatusResponseDto confirmPaid(Long orderId) {
        Order order = orderRepository.findByIdForUpdate(orderId)
                .orElseThrow(() -> new OrderException(OrderErrorType.ORDER_NOT_FOUND, "orderId=" + orderId));

        OrderStatusTransitionPolicy.validate(order.getStatus(), OrderStatus.PAID);

        if (order.getStockDeductedAt() != null) {
            throw new OrderException(OrderErrorType.ALREADY_STOCK_DEDUCTED, "orderId=" + orderId);
        }

        // 락 순서: 주문 → 상품 → 옵션값 (OrderStockService 참고)
        orderStockService.deductOnPaymentConfirmed(orderId);

        LocalDateTime now = LocalDateTime.now();
        order.confirmPaid(now, now);

        OrderBuyer buyer = orderBuyerRepository.findById(orderId)
                .orElseThrow(() -> new OrderException(OrderErrorType.BUYER_NOT_FOUND, "orderId=" + orderId));

        String viewUrl = orderLookupLinkBuilder.build(order.getOrderNo());
        mailOutboxService.enqueueStatusMail(
                MailOutboxEventType.PAID_CONFIRMED,
                order.getId(),
                buyer.getEmail(),
                buyer.getName(),
                order.getOrderNo(),
                viewUrl,
                null,
                now
        );

        return new AdminOrderStatusResponseDto(order.getId(), order.getStatus().name());
    }
}
