package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.dto.response.OrderDetailResponseDto;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderBuyer;
import com.example.cowmjucraft.domain.order.entity.OrderCompletePage;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillment;
import com.example.cowmjucraft.domain.order.entity.OrderItem;
import com.example.cowmjucraft.domain.order.entity.OrderItemOption;
import com.example.cowmjucraft.domain.order.entity.OrderViewToken;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderCompletePageRepository;
import com.example.cowmjucraft.domain.order.repository.OrderFulfillmentRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemOptionRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import com.example.cowmjucraft.domain.order.repository.OrderViewTokenRepository;

import java.time.LocalDateTime;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class OrderDetailQueryService {

    private final OrderViewTokenRepository orderViewTokenRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderItemOptionRepository orderItemOptionRepository;
    private final OrderBuyerRepository orderBuyerRepository;
    private final OrderFulfillmentRepository orderFulfillmentRepository;
    private final OrderRepository orderRepository;
    private final OrderViewTokenService orderViewTokenService;
    private final OrderCompletePageRepository orderCompletePageRepository;

    @Transactional(readOnly = true)
    public OrderDetailResponseDto getByViewToken(String plainToken) {
        if (plainToken == null || plainToken.isBlank()) {
            throw new OrderException(OrderErrorType.VIEW_TOKEN_REQUIRED);
        }

        OrderViewToken orderViewToken = orderViewTokenRepository.findByTokenHash(orderViewTokenService.hashToken(plainToken))
                .orElseThrow(() -> new OrderException(OrderErrorType.INVALID_VIEW_TOKEN));

        if (orderViewToken.getRevokedAt() != null || !orderViewToken.getExpiresAt().isAfter(LocalDateTime.now())) {
            throw new OrderException(OrderErrorType.EXPIRED_VIEW_TOKEN);
        }

        return buildOrderDetail(orderViewToken.getOrder());
    }

    @Transactional(readOnly = true)
    public OrderDetailResponseDto getByOrderId(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new OrderException(OrderErrorType.ORDER_NOT_FOUND, "orderId=" + orderId));
        return buildOrderDetail(order);
    }

    private OrderDetailResponseDto buildOrderDetail(Order order) {
        Long orderId = order.getId();

        OrderBuyer buyer = orderBuyerRepository.findById(orderId)
                .orElseThrow(() -> new OrderException(OrderErrorType.BUYER_NOT_FOUND));

        OrderFulfillment fulfillment = orderFulfillmentRepository.findById(orderId)
                .orElseThrow(() -> new OrderException(OrderErrorType.FULFILLMENT_NOT_FOUND));

        OrderCompletePage orderCompletePage = orderCompletePageRepository.findFirstByOrderByIdAsc()
                .orElseThrow(() -> new OrderException(OrderErrorType.ORDER_COMPLETE_PAGE_NOT_FOUND));

        String paymentInformation = orderCompletePage.getPaymentInformation();


        List<OrderItem> orderItems = orderItemRepository.findAllByOrderIdOrderByProjectItemIdAsc(orderId);
        Map<Long, List<OrderItemOption>> optionsByOrderItemId = orderItemOptionRepository
                .findByOrderItemIdIn(orderItems.stream().map(OrderItem::getId).toList()).stream()
                .collect(Collectors.groupingBy(option -> option.getOrderItem().getId()));

        List<OrderDetailResponseDto.ItemInfo> items = orderItems.stream()
                .map(item -> new OrderDetailResponseDto.ItemInfo(
                        item.getProjectItem().getId(),
                        item.getItemNameSnapshot(),
                        item.getQuantity(),
                        item.getUnitPrice(),
                        item.getLineAmount(),
                        optionsByOrderItemId.getOrDefault(item.getId(), Collections.emptyList()).stream()
                                .map(option -> new OrderDetailResponseDto.OptionInfo(
                                        option.getOptionGroupNameSnapshot(),
                                        option.getOptionValueNameSnapshot(),
                                        option.getAdditionalPriceSnapshot()
                                ))
                                .toList()
                ))
                .toList();

        return new OrderDetailResponseDto(
                new OrderDetailResponseDto.OrderInfo(
                        order.getOrderNo(),
                        order.getRepresentativeProject().getId(),
                        order.getProjectOrderNo(),
                        order.getStatus().name(),
                        order.getTotalAmount(),
                        order.getShippingFee(),
                        order.getFinalAmount(),
                        order.getDepositDeadline(),
                        order.getCreatedAt(),
                        order.getCanceledAt(),
                        order.getCancelReason(),
                        order.getRefundRequestedAt(),
                        order.getRefundedAt()
                ),
                new OrderDetailResponseDto.BuyerInfo(
                        buyer.getName(),
                        buyer.getPhone(),
                        buyer.getEmail(),
                        buyer.getBuyerType().name(),
                        buyer.getCampus(),
                        buyer.getDepartmentOrMajor(),
                        buyer.getStudentNo(),
                        buyer.getRefundBank(),
                        buyer.getRefundAccount(),
                        buyer.getReferralSource()
                ),
                new OrderDetailResponseDto.FulfillmentInfo(
                        fulfillment.getMethod().name(),
                        fulfillment.getReceiverName(),
                        fulfillment.getReceiverPhone(),
                        fulfillment.getAddressLine1(),
                        fulfillment.getAddressLine2(),
                        fulfillment.getPostalCode(),
                        fulfillment.getDeliveryMemo(),
                        fulfillment.getTrackingInformation()
                ),
                paymentInformation,
                items
        );
    }
}
