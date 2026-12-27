package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderBuyer;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillment;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderFulfillmentRepository;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.util.StringUtils;

/**
 * 배송 주문이 처음으로 "발송된 상태"가 됐을 때 발송 안내 메일을 한 번 적재한다.
 *
 * <p>발송된 상태는 배송 주문이 발송 완료(DELIVERED)이면서 운송장까지 있는 상태다. 상태와 운송장은
 * 서로 다른 화면에서 어느 쪽이든 먼저 들어올 수 있어, 둘 중 하나를 바꾸는 모든 곳에서 이 서비스를 부른다.
 */
@Service
@RequiredArgsConstructor
public class OrderDispatchMailService {

    private final OrderFulfillmentRepository orderFulfillmentRepository;
    private final OrderBuyerRepository orderBuyerRepository;
    private final MailOutboxService mailOutboxService;
    private final OrderLookupLinkBuilder orderLookupLinkBuilder;

    public static boolean isDispatched(Order order, OrderFulfillment fulfillment) {
        return fulfillment.getMethod() == OrderFulfillmentMethod.DELIVERY
                && order.getStatus() == OrderStatus.DELIVERED
                && StringUtils.hasText(fulfillment.getTrackingInformation());
    }

    /**
     * 주문 상태·운송장을 바꾼 뒤, 바꾼 것과 같은 트랜잭션에서 부른다. 이미 적재한 적이 있는 주문은 건너뛴다.
     *
     * @param orders 행을 잠근 주문 중 <b>바꾸기 전에는 발송된 상태가 아니던</b> 주문.
     *               이 기능이 생기기 전에 발송된 주문은 적재 기록이 없으므로 부르는 쪽에서 걸러야 한다.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void enqueueNewlyDispatched(Collection<Order> orders) {
        if (orders.isEmpty()) {
            return;
        }
        Map<Long, OrderFulfillment> fulfillments = orderFulfillmentRepository
                .findAllByOrderIdIn(orders.stream().map(Order::getId).toList()).stream()
                .collect(Collectors.toMap(OrderFulfillment::getOrderId, Function.identity()));
        List<Order> dispatched = orders.stream()
                .filter(order -> fulfillments.containsKey(order.getId())
                        && isDispatched(order, fulfillments.get(order.getId())))
                .toList();
        if (dispatched.isEmpty()) {
            return;
        }

        // 운송장 엑셀은 한 번에 수천 건이라 주문마다 조회하지 않고 한꺼번에 읽는다.
        List<Long> orderIds = dispatched.stream().map(Order::getId).toList();
        Set<Long> alreadyEnqueued = mailOutboxService.findEnqueuedOrderIds(MailOutboxEventType.DISPATCHED, orderIds);
        Map<Long, OrderBuyer> buyers = orderBuyerRepository.findAllByOrderIdIn(orderIds).stream()
                .collect(Collectors.toMap(OrderBuyer::getOrderId, Function.identity()));

        for (Order order : dispatched) {
            OrderBuyer buyer = buyers.get(order.getId());
            if (buyer == null || alreadyEnqueued.contains(order.getId())) {
                continue;
            }
            mailOutboxService.enqueueFirstDispatched(
                    order.getId(),
                    buyer.getEmail(),
                    buyer.getName(),
                    order.getOrderNo(),
                    orderLookupLinkBuilder.build(order.getOrderNo())
            );
        }
    }
}
