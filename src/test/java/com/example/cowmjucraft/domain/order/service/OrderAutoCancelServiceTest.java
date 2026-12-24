package com.example.cowmjucraft.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.never;

import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderBuyer;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import java.time.LocalDateTime;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderAutoCancelServiceTest {

    private static final Long ORDER_ID = 7L;
    private static final String ORDER_NO = "20261222a7k3q9";
    private static final LocalDateTime DEADLINE = LocalDateTime.of(2026, 12, 23, 23, 59, 59);
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 24, 9, 0);
    private static final String LOOKUP_URL = "https://example.com/lookup#orderNo=" + ORDER_NO;

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderBuyerRepository orderBuyerRepository;
    @Mock
    private MailOutboxService mailOutboxService;
    @Mock
    private OrderLookupLinkBuilder orderLookupLinkBuilder;
    @Mock
    private OrderStockService orderStockService;

    @InjectMocks
    private OrderAutoCancelService orderAutoCancelService;

    private Order order(OrderStatus status, LocalDateTime depositDeadline) {
        return new Order(
                ORDER_NO, null, null, 1L, status, 1000, 0, 1000, depositDeadline, "홍길동",
                true, NOW, true, NOW, true, NOW
        );
    }

    @Test
    void cancelIfExpired_입금기한지난입금대기주문_취소하고사유를남기고메일을보낸다() {
        // given
        Order order = order(OrderStatus.PENDING_DEPOSIT, DEADLINE);
        OrderBuyer buyer = org.mockito.Mockito.mock(OrderBuyer.class);
        given(buyer.getEmail()).willReturn("hong@example.com");
        given(buyer.getName()).willReturn("홍길동");
        given(orderRepository.findByIdForUpdate(ORDER_ID)).willReturn(Optional.of(order));
        given(orderBuyerRepository.findById(ORDER_ID)).willReturn(Optional.of(buyer));
        given(orderLookupLinkBuilder.build(ORDER_NO)).willReturn(LOOKUP_URL);

        // when
        boolean canceled = orderAutoCancelService.cancelIfExpired(ORDER_ID, NOW);

        // then — 주문은 지워지지 않고 취소 상태·시각·사유가 남는다
        assertThat(canceled).isTrue();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELED);
        assertThat(order.getCanceledAt()).isEqualTo(NOW);
        assertThat(order.getCancelReason()).isEqualTo("입금 기한 초과 (자동 취소)");
        // 차감 전에 만들어진 주문(stockDeductedAt 없음)은 되돌릴 재고가 없다
        then(orderStockService).shouldHaveNoInteractions();
        then(mailOutboxService).should().enqueueStatusMail(
                eq(MailOutboxEventType.CANCELED), any(), eq("hong@example.com"), eq("홍길동"),
                eq(ORDER_NO), eq(LOOKUP_URL), eq("입금 기한 초과 (자동 취소)"), eq(NOW)
        );
    }

    @Test
    void cancelIfExpired_재고를차감한주문_취소하면서재고를되돌린다() {
        // given — 주문 생성 때 재고를 줄인 주문
        Order order = order(OrderStatus.PENDING_DEPOSIT, DEADLINE);
        order.updateStockDeductedAt(DEADLINE.minusDays(1));
        given(orderRepository.findByIdForUpdate(ORDER_ID)).willReturn(Optional.of(order));
        given(orderBuyerRepository.findById(ORDER_ID)).willReturn(Optional.empty());

        // when
        boolean canceled = orderAutoCancelService.cancelIfExpired(ORDER_ID, NOW);

        // then
        assertThat(canceled).isTrue();
        then(orderStockService).should().restoreOnCanceled(ORDER_ID);
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELED);
    }

    @Test
    void cancelIfExpired_그사이입금확인된주문_건드리지않는다() {
        // given — 대상 목록을 뽑은 뒤 관리자가 입금 확인을 했다
        Order order = order(OrderStatus.PAID, DEADLINE);
        given(orderRepository.findByIdForUpdate(ORDER_ID)).willReturn(Optional.of(order));

        // when
        boolean canceled = orderAutoCancelService.cancelIfExpired(ORDER_ID, NOW);

        // then
        assertThat(canceled).isFalse();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PAID);
        then(mailOutboxService).should(never()).enqueueStatusMail(any(), any(), any(), any(), any(), any(), any(), any());
        then(orderStockService).shouldHaveNoInteractions();
    }

    @Test
    void cancelIfExpired_입금기한이아직남은주문_건드리지않는다() {
        // given — 기한이 정확히 지금이면 아직 지난 것이 아니다
        Order order = order(OrderStatus.PENDING_DEPOSIT, NOW);
        given(orderRepository.findByIdForUpdate(ORDER_ID)).willReturn(Optional.of(order));

        // when
        boolean canceled = orderAutoCancelService.cancelIfExpired(ORDER_ID, NOW);

        // then
        assertThat(canceled).isFalse();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.PENDING_DEPOSIT);
        assertThat(order.getCanceledAt()).isNull();
    }

    @Test
    void cancelIfExpired_주문이없음_false() {
        // given
        given(orderRepository.findByIdForUpdate(ORDER_ID)).willReturn(Optional.empty());

        // when & then
        assertThat(orderAutoCancelService.cancelIfExpired(ORDER_ID, NOW)).isFalse();
    }

    @Test
    void cancelIfExpired_주문자정보가없어도_주문은취소한다() {
        // given
        Order order = order(OrderStatus.PENDING_DEPOSIT, DEADLINE);
        given(orderRepository.findByIdForUpdate(ORDER_ID)).willReturn(Optional.of(order));
        given(orderBuyerRepository.findById(ORDER_ID)).willReturn(Optional.empty());

        // when
        boolean canceled = orderAutoCancelService.cancelIfExpired(ORDER_ID, NOW);

        // then — 메일만 건너뛴다
        assertThat(canceled).isTrue();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELED);
        then(mailOutboxService).shouldHaveNoInteractions();
    }
}
