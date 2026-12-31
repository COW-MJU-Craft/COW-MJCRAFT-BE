package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.dto.response.AdminOrderTrackingInformationResponseDto;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillment;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderFulfillmentRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import com.example.cowmjucraft.domain.project.exception.ProjectErrorType;
import com.example.cowmjucraft.domain.project.exception.ProjectException;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@RequiredArgsConstructor
public class AdminOrderTrackingInformationService {

    private final ProjectRepository projectRepository;
    private final OrderRepository orderRepository;
    private final OrderFulfillmentRepository orderFulfillmentRepository;
    private final OrderDispatchMailService orderDispatchMailService;

    @Transactional
    public AdminOrderTrackingInformationResponseDto updateTrackingInformation(
            Long projectId,
            Long orderId,
            String trackingInformation
    ) {
        // 같은 주문의 상태 변경·운송장 업로드와 겹치면 발송 여부를 잘못 판단할 수 있어 주문을 잠근다.
        // MySQL은 첫 일반 조회 때 스냅샷이 정해지므로, 최신 값을 읽도록 다른 조회보다 먼저 잠근다.
        Order lockedOrder = orderRepository.findByIdForUpdate(orderId).orElse(null);
        validateProjectExists(projectId);
        Order order = requireOrderOfProject(lockedOrder, projectId, orderId);

        OrderFulfillment fulfillment = orderFulfillmentRepository.findById(orderId)
                .orElseThrow(() -> new OrderException(OrderErrorType.FULFILLMENT_NOT_FOUND, "orderId=" + orderId));
        String normalizedTrackingInformation = normalizeOptionalText(trackingInformation);
        boolean dispatchedBefore = OrderDispatchMailService.isDispatched(order, fulfillment);
        fulfillment.updateTrackingInformation(normalizedTrackingInformation);
        if (!dispatchedBefore) {
            orderDispatchMailService.enqueueNewlyDispatched(List.of(order));
        }

        return new AdminOrderTrackingInformationResponseDto(orderId, normalizedTrackingInformation);
    }

    private Order requireOrderOfProject(Order order, Long projectId, Long orderId) {
        if (order == null || !order.getRepresentativeProject().getId().equals(projectId)) {
            throw new OrderException(
                    OrderErrorType.ORDER_NOT_FOUND,
                    "projectId=" + projectId + ", orderId=" + orderId
            );
        }
        return order;
    }

    private void validateProjectExists(Long projectId) {
        if (!projectRepository.existsById(projectId)) {
            throw new ProjectException(ProjectErrorType.PROJECT_NOT_FOUND, "projectId=" + projectId);
        }
    }

    private String normalizeOptionalText(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }
}
