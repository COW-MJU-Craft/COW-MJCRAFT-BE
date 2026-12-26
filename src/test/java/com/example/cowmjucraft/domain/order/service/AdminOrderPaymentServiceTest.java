package com.example.cowmjucraft.domain.order.service;

import static com.example.cowmjucraft.domain.order.OrderTestFixtures.project;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.example.cowmjucraft.domain.customer.entity.Customer;
import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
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

/**
 * 결제확정의 상태 전이·메일 적재를 검증한다. 재고·달성 수량 반영 규칙은 {@link OrderStockServiceTest}가 다룬다.
 */
@ExtendWith(MockitoExtension.class)
class AdminOrderPaymentServiceTest {

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderStockService orderStockService;
    @Mock
    private OrderBuyerRepository orderBuyerRepository;
    @Mock
    private OrderLookupLinkBuilder orderLookupLinkBuilder;
    @Mock
    private MailOutboxService mailOutboxService;

    private static final LocalDateTime CREATED_AT = LocalDateTime.of(2026, 12, 1, 10, 0);

    private AdminOrderPaymentService adminOrderPaymentService;

    @BeforeEach
    void setUp() {
        adminOrderPaymentService = new AdminOrderPaymentService(
                orderRepository,
                orderStockService,
                orderBuyerRepository,
                orderLookupLinkBuilder,
                mailOutboxService
        );
    }

    @Test
    void confirmPaid_입금대기주문_주문을잠근뒤수량을반영하고PAID로바꾼다() {
        // given — 주문 생성 때 재고를 이미 줄인 주문
        Order order = order();
        order.updateStockDeductedAt(CREATED_AT);
        when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(order));
        when(orderBuyerRepository.findById(10L)).thenReturn(Optional.of(buyer(order)));
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        // when
        adminOrderPaymentService.confirmPaid(10L);

        // then — 락 순서: 주문 → 상품·옵션값
        InOrder inOrder = inOrder(orderRepository, orderStockService);
        inOrder.verify(orderRepository).findByIdForUpdate(10L);
        inOrder.verify(orderStockService).applyOnPaymentConfirmed(10L, true);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(order.getPaidAt()).isNotNull();
        // 재고 차감 시각은 주문 생성 때의 값이 그대로 남는다
        assertThat(order.getStockDeductedAt()).isEqualTo(CREATED_AT);
        verify(mailOutboxService).enqueueStatusMail(
                eq(MailOutboxEventType.PAID_CONFIRMED), eq(10L), any(), any(), any(), any(), isNull(), any());
    }

    @Test
    void confirmPaid_차감전에만들어진주문_입금확인때재고를줄이고차감시각을남긴다() {
        // given — 재고 차감이 입금 확인 시점이던 때 만들어져 stockDeductedAt이 비어 있다
        Order order = order();
        when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(order));
        when(orderBuyerRepository.findById(10L)).thenReturn(Optional.of(buyer(order)));
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");

        // when
        adminOrderPaymentService.confirmPaid(10L);

        // then
        verify(orderStockService).applyOnPaymentConfirmed(10L, false);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        assertThat(order.getStockDeductedAt()).isEqualTo(order.getPaidAt());
    }

    @Test
    void confirmPaid_재고부족_OrderException발생하고주문상태는그대로다() {
        // given
        Order order = order();
        when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(order));
        doThrow(new OrderException(OrderErrorType.INSUFFICIENT_STOCK))
                .when(orderStockService).applyOnPaymentConfirmed(10L, false);

        // when & then
        assertThatThrownBy(() -> adminOrderPaymentService.confirmPaid(10L))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.INSUFFICIENT_STOCK);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING_DEPOSIT);
        verifyNoInteractions(mailOutboxService);
    }

    @Test
    void confirmPaid_이미입금확인된주문_OrderException발생하고수량을다시반영하지않는다() {
        // given
        Order order = order();
        ReflectionTestUtils.setField(order, "status", OrderStatus.PAID);
        when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(order));

        // when & then
        assertThatThrownBy(() -> adminOrderPaymentService.confirmPaid(10L))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.INVALID_STATUS_TRANSITION);
        verifyNoInteractions(orderStockService);
    }

    @Test
    void confirmPaid_주문없음_ORDER_NOT_FOUND() {
        // given
        when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.empty());

        // when & then
        assertThatThrownBy(() -> adminOrderPaymentService.confirmPaid(10L))
                .isInstanceOf(OrderException.class)
                .extracting(exception -> ((OrderException) exception).getErrorCode())
                .isEqualTo(OrderErrorType.ORDER_NOT_FOUND);
        verifyNoInteractions(orderStockService);
    }

    private Order order() {
        Order order = new Order(
                "ORD-20260505120000-123456",
                testCustomer(),
                project(1L),
                1L,
                OrderStatus.PENDING_DEPOSIT,
                30_000,
                0,
                30_000,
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
                "hong@example.com"
        );
    }

    private Customer testCustomer() {
        return new Customer("buyer@mju.ac.kr");
    }
}
