package com.example.cowmjucraft.domain.order.service;

import com.example.cowmjucraft.domain.order.dto.response.AdminOrderListItemResponseDto;
import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.customer.entity.Customer;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.exception.OrderException;
import com.example.cowmjucraft.domain.order.entity.OrderBuyer;
import com.example.cowmjucraft.domain.order.entity.OrderBuyerType;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderFulfillmentRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemOptionRepository;
import com.example.cowmjucraft.domain.order.repository.OrderItemRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static com.example.cowmjucraft.domain.order.OrderTestFixtures.project;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class AdminOrderQueryServiceTest {

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderBuyerRepository orderBuyerRepository;
    @Mock
    private OrderFulfillmentRepository orderFulfillmentRepository;
    @Mock
    private OrderDetailQueryService orderDetailQueryService;
    @Mock
    private OrderLookupLinkBuilder orderLookupLinkBuilder;
    @Mock
    private MailOutboxService mailOutboxService;
    @Mock
    private OrderStockService orderStockService;

    private AdminOrderQueryService adminOrderQueryService;

    @BeforeEach
    void setUp() {
        adminOrderQueryService = new AdminOrderQueryService(
                orderRepository,
                orderBuyerRepository,
                new AdminOrderListAssembler(
                        orderBuyerRepository,
                        orderFulfillmentRepository,
                        mock(OrderItemRepository.class),
                        mock(OrderItemOptionRepository.class)
                ),
                orderDetailQueryService,
                orderLookupLinkBuilder,
                mailOutboxService,
                orderStockService
        );
    }

    @Test
    void getOrders_주문목록조회_shippingFee포함() {
        // given
        Order order = orderWithShippingFee(3500);
        when(orderRepository.findAllByFilters(null, null, OrderFulfillmentMethod.DELIVERY))
                .thenReturn(List.of(order));
        when(orderBuyerRepository.findAllByOrderIdIn(List.of(10L))).thenReturn(List.of());

        // when
        List<AdminOrderListItemResponseDto> result = adminOrderQueryService.getOrders(
                null,
                OrderFulfillmentMethod.DELIVERY
        );

        // then
        assertThat(result).hasSize(1);
        assertThat(result.get(0).shippingFee()).isEqualTo(3500);
        verify(orderRepository).findAllByFilters(null, null, OrderFulfillmentMethod.DELIVERY);
    }

    @Test
    void cancelOrder_입금대기주문_CANCELED메일적재() {
        // given
        Order order = order(OrderStatus.PENDING_DEPOSIT);
        prepare(order);

        // when
        adminOrderQueryService.cancelOrder(10L, " 단순 변심 ");

        // then
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELED);
        verify(mailOutboxService).enqueueStatusMail(
                eq(MailOutboxEventType.CANCELED),
                eq(10L),
                eq("buyer@example.com"),
                eq("홍길동"),
                eq("ORD-001"),
                eq("https://example.com/lookup#orderNo=test"),
                eq("단순 변심"),
                any()
        );
    }

    @Test
    void cancelOrder_재고를차감한입금대기주문_재고를되돌린다() {
        // given — 주문 생성 때 재고를 줄인 주문
        Order order = order(OrderStatus.PENDING_DEPOSIT);
        order.updateStockDeductedAt(LocalDateTime.now());
        prepare(order);

        // when
        adminOrderQueryService.cancelOrder(10L, "단순 변심");

        // then
        verify(orderStockService).restoreOnCanceled(10L);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELED);
    }

    @Test
    void cancelOrder_차감전에만들어진입금대기주문_되돌릴재고가없으므로복구하지않는다() {
        // given — stockDeductedAt이 비어 있다
        Order order = order(OrderStatus.PENDING_DEPOSIT);
        prepare(order);

        // when
        adminOrderQueryService.cancelOrder(10L, "단순 변심");

        // then
        verifyNoInteractions(orderStockService);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELED);
    }

    @Test
    void cancelOrder_결제완료주문의환불요청_아직환불전이라재고를되돌리지않는다() {
        // given
        Order order = order(OrderStatus.PAID);
        order.updateStockDeductedAt(LocalDateTime.now());
        prepare(order);

        // when
        adminOrderQueryService.cancelOrder(10L, "환불 요청");

        // then — 재고 복구는 환불 완료 때 한다
        verifyNoInteractions(orderStockService);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.REFUND_REQUESTED);
    }

    @Test
    void cancelOrder_이미취소된주문_OrderException발생하고재고를다시되돌리지않는다() {
        // given
        Order order = order(OrderStatus.CANCELED);
        order.updateStockDeductedAt(LocalDateTime.now());
        when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(order));
        when(orderBuyerRepository.findById(10L)).thenReturn(Optional.of(buyer(order)));

        // when & then
        assertThatThrownBy(() -> adminOrderQueryService.cancelOrder(10L, "다시 취소"))
                .isInstanceOf(OrderException.class);
        verifyNoInteractions(orderStockService);
    }

    @Test
    void cancelOrder_결제완료주문_REFUND_REQUESTED메일적재() {
        // given
        Order order = order(OrderStatus.PAID);
        prepare(order);

        // when
        adminOrderQueryService.cancelOrder(10L, "환불 요청");

        // then
        assertThat(order.getStatus()).isEqualTo(OrderStatus.REFUND_REQUESTED);
        verify(mailOutboxService).enqueueStatusMail(
                eq(MailOutboxEventType.REFUND_REQUESTED),
                eq(10L),
                eq("buyer@example.com"),
                eq("홍길동"),
                eq("ORD-001"),
                eq("https://example.com/lookup#orderNo=test"),
                eq("환불 요청"),
                any()
        );
    }

    private void prepare(Order order) {
        when(orderRepository.findByIdForUpdate(10L)).thenReturn(Optional.of(order));
        when(orderBuyerRepository.findById(10L)).thenReturn(Optional.of(buyer(order)));
        when(orderLookupLinkBuilder.build(any())).thenReturn("https://example.com/lookup#orderNo=test");
    }

    private Order order(OrderStatus status) {
        Order order = new Order(
                "ORD-001",
                testCustomer(),
                project(1L),
                1L,
                status,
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

    private Order orderWithShippingFee(int shippingFee) {
        Order order = new Order(
                "ORD-001",
                testCustomer(),
                project(1L),
                1L,
                OrderStatus.PENDING_DEPOSIT,
                10_000,
                shippingFee,
                10_000 + shippingFee,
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
