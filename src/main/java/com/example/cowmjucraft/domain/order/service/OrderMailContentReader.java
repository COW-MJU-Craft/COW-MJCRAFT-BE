package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderCompletePage;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillment;
import com.example.cowmjucraft.domain.order.entity.OrderItem;
import com.example.cowmjucraft.domain.order.entity.OrderItemOption;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderCompletePageRepository;
import com.example.cowmjucraft.domain.order.repository.OrderFulfillmentRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemOptionRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 메일 본문에 넣을 주문 내용을 발송 시점에 읽는다.
 *
 * <p>대기열에 복사해 두지 않으므로, 적재와 발송 사이에 입금 확인이나 취소가 있었다면 그 상태가 반영된다.
 */
@Service
@RequiredArgsConstructor
public class OrderMailContentReader {

    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final OrderItemOptionRepository orderItemOptionRepository;
    private final OrderCompletePageRepository orderCompletePageRepository;
    private final OrderFulfillmentRepository orderFulfillmentRepository;

    @Transactional(readOnly = true)
    public OrderMailContent read(Long orderId) {
        Order order = orderRepository.findById(orderId)
                .orElseThrow(() -> new OrderException(OrderErrorType.ORDER_NOT_FOUND, "orderId=" + orderId));

        List<OrderItem> orderItems = orderItemRepository.findAllByOrderIdOrderByProjectItemIdAsc(orderId);
        Map<Long, String> optionsByOrderItemId = orderItemOptionRepository
                .findByOrderItemIdIn(orderItems.stream().map(OrderItem::getId).toList()).stream()
                .collect(Collectors.groupingBy(
                        option -> option.getOrderItem().getId(),
                        Collectors.mapping(this::formatOption, Collectors.joining(", "))
                ));

        return new OrderMailContent(
                order.getStatus(),
                orderItems.stream()
                        .map(item -> new OrderMailContent.Item(
                                item.getItemNameSnapshot(),
                                optionsByOrderItemId.getOrDefault(item.getId(), ""),
                                item.getQuantity()
                        ))
                        .toList(),
                order.getShippingFee(),
                order.getFinalAmount(),
                order.getDepositorName(),
                orderCompletePageRepository.findFirstByOrderByIdAsc()
                        .map(OrderCompletePage::getPaymentInformation)
                        .orElse(null),
                orderFulfillmentRepository.findById(orderId)
                        .map(OrderFulfillment::getTrackingInformation)
                        .orElse(null)
        );
    }

    private String formatOption(OrderItemOption option) {
        return option.getOptionGroupNameSnapshot() + ": " + option.getOptionValueNameSnapshot();
    }
}
