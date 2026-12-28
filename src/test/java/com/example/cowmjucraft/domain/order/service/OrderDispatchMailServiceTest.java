package com.example.cowmjucraft.domain.order.service;

import static com.example.cowmjucraft.domain.order.OrderTestFixtures.project;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;

import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderBuyer;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillment;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderFulfillmentRepository;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class OrderDispatchMailServiceTest {

    @Mock
    private OrderFulfillmentRepository orderFulfillmentRepository;
    @Mock
    private OrderBuyerRepository orderBuyerRepository;
    @Mock
    private MailOutboxService mailOutboxService;
    @Mock
    private OrderLookupLinkBuilder orderLookupLinkBuilder;
    @InjectMocks
    private OrderDispatchMailService service;

    @Test
    void enqueueNewlyDispatched_이미적재한주문이섞임_처음발송된주문만적재() {
        // given
        Order first = order(10L, OrderStatus.DELIVERED);
        Order second = order(20L, OrderStatus.DELIVERED);
        OrderFulfillment firstFulfillment = fulfillment(first, OrderFulfillmentMethod.DELIVERY, "CJ 1");
        OrderFulfillment secondFulfillment = fulfillment(second, OrderFulfillmentMethod.DELIVERY, "CJ 2");
        OrderBuyer firstBuyer = buyer(10L);
        OrderBuyer secondBuyer = buyer(20L);
        given(orderFulfillmentRepository.findAllByOrderIdIn(List.of(10L, 20L)))
                .willReturn(List.of(firstFulfillment, secondFulfillment));
        given(orderBuyerRepository.findAllByOrderIdIn(List.of(10L, 20L)))
                .willReturn(List.of(firstBuyer, secondBuyer));
        given(mailOutboxService.findEnqueuedOrderIds(MailOutboxEventType.DISPATCHED, List.of(10L, 20L)))
                .willReturn(Set.of(20L));
        given(orderLookupLinkBuilder.build("ord-10")).willReturn("https://example.com/lookup");

        // when
        service.enqueueNewlyDispatched(List.of(first, second));

        // then
        then(mailOutboxService).should().enqueueFirstDispatched(
                10L, "buyer10@example.com", "홍길동", "ord-10", "https://example.com/lookup");
        then(mailOutboxService).shouldHaveNoMoreInteractions();
    }

    @ParameterizedTest
    @CsvSource({
            "DELIVERY, DELIVERED,",
            "DELIVERY, DELIVERED, '  '",
            "DELIVERY, READY_TO_SHIP, CJ 1",
            "PICKUP, DELIVERED, CJ 1"
    })
    void enqueueNewlyDispatched_발송된상태가아님_적재하지않음(
            OrderFulfillmentMethod method, OrderStatus status, String tracking) {
        // given
        Order order = order(10L, status);
        OrderFulfillment fulfillment = fulfillment(order, method, tracking);
        given(orderFulfillmentRepository.findAllByOrderIdIn(List.of(10L))).willReturn(List.of(fulfillment));

        // when
        service.enqueueNewlyDispatched(List.of(order));

        // then
        then(mailOutboxService).shouldHaveNoInteractions();
    }

    @Test
    void enqueueNewlyDispatched_주문자정보없음_메일만건너뛴다() {
        // given
        Order order = order(10L, OrderStatus.DELIVERED);
        OrderFulfillment fulfillment = fulfillment(order, OrderFulfillmentMethod.DELIVERY, "CJ 1");
        given(orderFulfillmentRepository.findAllByOrderIdIn(List.of(10L))).willReturn(List.of(fulfillment));
        given(orderBuyerRepository.findAllByOrderIdIn(List.of(10L))).willReturn(List.of());

        // when
        service.enqueueNewlyDispatched(List.of(order));

        // then
        then(mailOutboxService).should(never()).enqueueFirstDispatched(any(), any(), any(), any(), any());
    }

    private Order order(Long id, OrderStatus status) {
        LocalDateTime now = LocalDateTime.now();
        Order order = new Order(
                "ord-" + id, null, project(1L), id, status, 1000, 0, 1000, now, "홍길동",
                true, now, true, now, true, now
        );
        ReflectionTestUtils.setField(order, "id", id);
        return order;
    }

    private OrderFulfillment fulfillment(Order order, OrderFulfillmentMethod method, String tracking) {
        OrderFulfillment fulfillment = new OrderFulfillment(
                order, method, "수령인", "010-1234-5678", true, "12345", "서울시", null, null);
        ReflectionTestUtils.setField(fulfillment, "orderId", order.getId());
        fulfillment.updateTrackingInformation(tracking);
        return fulfillment;
    }

    private OrderBuyer buyer(Long orderId) {
        OrderBuyer buyer = mock(OrderBuyer.class);
        given(buyer.getOrderId()).willReturn(orderId);
        lenient().when(buyer.getEmail()).thenReturn("buyer" + orderId + "@example.com");
        lenient().when(buyer.getName()).thenReturn("홍길동");
        return buyer;
    }
}
