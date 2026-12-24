package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.customer.entity.Customer;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderBuyer;
import com.example.cowmjucraft.domain.order.entity.OrderBuyerType;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.exception.OrderErrorType;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InOrder;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static com.example.cowmjucraft.domain.order.OrderTestFixtures.project;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminOrderRefundServiceTest {

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderBuyerRepository orderBuyerRepository;
    @Mock
    private OrderLookupLinkBuilder orderLookupLinkBuilder;
    @Mock
    private MailOutboxService mailOutboxService;
    @Mock
    private OrderStockService orderStockService;

    private AdminOrderRefundService adminOrderRefundService;

    @BeforeEach
    void setUp() {
        adminOrderRefundService = new AdminOrderRefundService(
                orderRepository,
                orderBuyerRepository,
                orderLookupLinkBuilder,
                mailOutboxService,
                orderStockService
        );
    }

    @Test
    void confirmRefund_환불요청주문_REFUNDED메일적재() {
        // given
        Order order = order();
        when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(order));
        when(orderBuyerRepository.findById(10L)).thenReturn(Optional.of(buyer(order)));
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        // when
        adminOrderRefundService.confirmRefund(10L);

        // then
        assertThat(order.getStatus()).isEqualTo(OrderStatus.REFUNDED);
        verify(mailOutboxService).enqueueStatusMail(
                eq(MailOutboxEventType.REFUNDED),
                eq(10L),
                eq("buyer@example.com"),
                eq("홍길동"),
                eq("ORD-001"),
                eq("https://example.com/lookup#orderNo=test"),
                isNull(),
                any()
        );
    }

    @Test
    void confirmRefund_재고를차감한주문_주문을잠근뒤재고와달성수량을되돌린다() {
        // given
        Order order = order();
        order.updateStockDeductedAt(LocalDateTime.now().minusDays(1));
        when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(order));
        when(orderBuyerRepository.findById(10L)).thenReturn(Optional.of(buyer(order)));
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        // when
        adminOrderRefundService.confirmRefund(10L);

        // then — 락 순서: 주문 → 상품·옵션값
        InOrder inOrder = inOrder(orderRepository, orderStockService);
        inOrder.verify(orderRepository).findByIdForUpdate(10L);
        inOrder.verify(orderStockService).restoreOnRefunded(10L, true);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.REFUNDED);
    }

    @Test
    void confirmRefund_재고차감기록이없는주문_일반재고는되돌리지않도록알린다() {
        // given — stockDeductedAt이 비어 있다
        Order order = order();
        when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(order));
        when(orderBuyerRepository.findById(10L)).thenReturn(Optional.of(buyer(order)));
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        // when
        adminOrderRefundService.confirmRefund(10L);

        // then
        verify(orderStockService).restoreOnRefunded(10L, false);
    }

    @Test
    void confirmRefund_환불요청상태가아닌주문_OrderException발생하고재고를되돌리지않는다() {
        // given — 이미 환불 완료된 주문
        Order order = order();
        ReflectionTestUtils.setField(order, "status", OrderStatus.REFUNDED);
        when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(order));

        // when & then
        assertThatThrownBy(() -> adminOrderRefundService.confirmRefund(10L))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.INVALID_STATUS_TRANSITION);
        verifyNoInteractions(orderStockService, mailOutboxService);
    }

    private Order order() {
        Order order = new Order(
                "ORD-001",
                testCustomer(),
                project(1L),
                1L,
                OrderStatus.REFUND_REQUESTED,
                10_000,
                0,
                10_000,
                LocalDateTime.now().plusDays(1),
                "홍길동",
                true,
                LocalDateTime.now(),
                true,
                LocalDateTime.now(),
                true,
                LocalDateTime.now()
        );
        ReflectionTestUtils.setField(order, "id", 10L);
        return order;
    }

    private OrderBuyer buyer(Order order) {
        return new OrderBuyer(
                order,
                OrderBuyerType.STUDENT,
                "SEOUL",
                "홍길동",
                "컴퓨터공학과",
                "60123456",
                "010-1234-5678",
                "국민은행",
                "123456-78-901234",
                "instagram",
                "buyer@example.com"
        );
    }

    private Customer testCustomer() {
        return new Customer("buyer@mju.ac.kr");
    }
}
