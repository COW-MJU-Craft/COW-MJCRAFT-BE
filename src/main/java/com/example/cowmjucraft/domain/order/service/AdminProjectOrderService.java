package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.dto.response.AdminOrderBulkAdvanceResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderListItemResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.AdminOrderStatusResponseDto;
import com.example.cowmjucraft.domain.order.dto.response.AdminProjectOrderStatisticsResponseDto;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import com.example.cowmjucraft.domain.order.repository.ProjectOrderStatisticsProjection;
import com.example.cowmjucraft.domain.project.exception.ProjectErrorType;
import com.example.cowmjucraft.domain.project.exception.ProjectException;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import java.util.Collection;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminProjectOrderService {

    private static final Set<OrderStatus> STATISTICS_INCLUDED_STATUSES = EnumSet.of(
            OrderStatus.PAID,
            OrderStatus.IN_PRODUCTION,
            OrderStatus.READY_TO_SHIP,
            OrderStatus.DELIVERED,
            OrderStatus.REFUND_REQUESTED
    );

    private final ProjectRepository projectRepository;
    private final OrderRepository orderRepository;
    private final OrderItemRepository orderItemRepository;
    private final AdminOrderListAssembler adminOrderListAssembler;
    private final AdminOrderPaymentService adminOrderPaymentService;
    private final OrderStockService orderStockService;
    private final OrderDispatchMailService orderDispatchMailService;

    @Transactional(readOnly = true)
    public List<AdminOrderListItemResponseDto> getOrders(
            Long projectId,
            OrderStatus status,
            OrderFulfillmentMethod fulfillmentMethod
    ) {
        validateProjectExists(projectId);
        return adminOrderListAssembler.assemble(
                orderRepository.findAllByFilters(projectId, status, fulfillmentMethod)
        );
    }

    @Transactional(readOnly = true)
    public AdminProjectOrderStatisticsResponseDto getStatistics(Long projectId) {
        validateProjectExists(projectId);
        ProjectOrderStatisticsProjection statistics = orderItemRepository.calculateProjectOrderStatistics(
                projectId,
                STATISTICS_INCLUDED_STATUSES
        );
        long totalOrderAmount = statistics.getTotalOrderAmount() == null
                ? 0L
                : statistics.getTotalOrderAmount();
        return new AdminProjectOrderStatisticsResponseDto(statistics.getOrderCount(), totalOrderAmount);
    }

    @Transactional
    public AdminOrderStatusResponseDto advanceOrderStatus(Long projectId, Long orderId) {
        AdminOrderBulkAdvanceResponseDto result = advanceOrderStatuses(projectId, List.of(orderId));
        return new AdminOrderStatusResponseDto(orderId, result.newStatus());
    }

    @Transactional
    public AdminOrderBulkAdvanceResponseDto advanceOrderStatuses(Long projectId, Collection<Long> requestedOrderIds) {
        validateProjectExists(projectId);
        List<Long> orderIds = normalizeOrderIds(requestedOrderIds);
        List<Order> orders = orderRepository.findAllByIdInForUpdate(orderIds);

        if (orders.size() != orderIds.size()) {
            throw new OrderException(OrderErrorType.ORDER_NOT_FOUND, "orderIds=" + orderIds);
        }

        validateOrdersBelongToProject(projectId, orders);
        OrderStatus currentStatus = orders.getFirst().getStatus();
        boolean sameStatus = orders.stream().allMatch(order -> order.getStatus() == currentStatus);
        if (!sameStatus) {
            throw new OrderException(OrderErrorType.ORDER_STATUS_MISMATCH, "orderIds=" + orderIds);
        }

        OrderStatus nextStatus = OrderStatusTransitionPolicy.nextNormalStatus(currentStatus);
        OrderStatusTransitionPolicy.validate(currentStatus, nextStatus);

        if (currentStatus == OrderStatus.PENDING_DEPOSIT) {
            // 주문마다 따로 잠그면 주문 간 락 순서가 어긋나 교착이 생길 수 있다 — 대상 전체를 먼저 정렬해 잠근다.
            orderStockService.lockStockRows(orderIds);
            for (Order order : orders) {
                adminOrderPaymentService.confirmPaid(order.getId());
            }
        } else {
            orders.forEach(order -> order.updateStatus(nextStatus));
            if (nextStatus == OrderStatus.DELIVERED) {
                orderDispatchMailService.enqueueNewlyDispatched(orders);
            }
        }

        return new AdminOrderBulkAdvanceResponseDto(
                currentStatus.name(),
                nextStatus.name(),
                orderIds
        );
    }

    private List<Long> normalizeOrderIds(Collection<Long> requestedOrderIds) {
        if (requestedOrderIds == null || requestedOrderIds.isEmpty()) {
            throw new OrderException(OrderErrorType.ORDER_IDS_REQUIRED);
        }
        return requestedOrderIds.stream()
                .distinct()
                .sorted()
                .toList();
    }

    private void validateOrdersBelongToProject(Long projectId, List<Order> orders) {
        boolean allBelongToProject = orders.stream()
                .allMatch(order -> order.getRepresentativeProject().getId().equals(projectId));
        if (!allBelongToProject) {
            throw new OrderException(
                    OrderErrorType.ORDER_NOT_FOUND,
                    "projectId=" + projectId + ", orderIds=" + orders.stream().map(Order::getId).toList()
            );
        }
    }

    private void validateProjectExists(Long projectId) {
        if (!projectRepository.existsById(projectId)) {
            throw new ProjectException(ProjectErrorType.PROJECT_NOT_FOUND, "projectId=" + projectId);
        }
    }

}
