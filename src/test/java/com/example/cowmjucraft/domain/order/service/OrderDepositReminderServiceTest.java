package com.example.cowmjucraft.domain.order.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;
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
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderDepositReminderServiceTest {

    private static final Long ORDER_ID = 7L;
    private static final String ORDER_NO = "20261222a7k3q9";
    private static final LocalDateTime NOW = LocalDateTime.of(2026, 12, 23, 10, 0);
    private static final LocalDateTime DEADLINE = LocalDateTime.of(2026, 12, 23, 23, 59, 59);

    @Mock
    private OrderRepository orderRepository;
    @Mock
    private OrderBuyerRepository orderBuyerRepository;
    @Mock
    private MailOutboxService mailOutboxService;
    @Mock
    private OrderLookupLinkBuilder orderLookupLinkBuilder;
    @InjectMocks
    private OrderDepositReminderService service;

    @Test
    void remindIfDueToday_기한이오늘인입금대기주문_메일적재() {
        // given
        OrderBuyer buyer = mock(OrderBuyer.class);
        given(buyer.getEmail()).willReturn("hong@example.com");
        given(buyer.getName()).willReturn("홍길동");
        givenOrder(OrderStatus.PENDING_DEPOSIT, DEADLINE);
        given(orderBuyerRepository.findById(ORDER_ID)).willReturn(Optional.of(buyer));
        given(orderLookupLinkBuilder.build(ORDER_NO)).willReturn("https://example.com/lookup");

        // when
        boolean enqueued = service.remindIfDueToday(ORDER_ID, NOW);

        // then
        assertThat(enqueued).isTrue();
        then(mailOutboxService).should().enqueueDepositReminder(
                ORDER_ID, "hong@example.com", "홍길동", ORDER_NO, "https://example.com/lookup", DEADLINE);
    }

    @ParameterizedTest
    @CsvSource({
            "PAID, 2026-12-23T23:59:59",
            "CANCELED, 2026-12-23T23:59:59",
            "PENDING_DEPOSIT, 2026-12-23T09:59:59",
            "PENDING_DEPOSIT, 2026-12-24T00:00:00"
    })
    void remindIfDueToday_입금대기가아니거나오늘기한이아님_적재하지않음(OrderStatus status, LocalDateTime deadline) {
        // given
        givenOrder(status, deadline);

        // when & then
        assertThat(service.remindIfDueToday(ORDER_ID, NOW)).isFalse();
        thenNothingEnqueued();
    }

    @Test
    void remindIfDueToday_이미적재한주문_다시적재하지않음() {
        // given
        givenOrder(OrderStatus.PENDING_DEPOSIT, DEADLINE);
        given(mailOutboxService.isEnqueued(MailOutboxEventType.DEPOSIT_REMINDER, ORDER_ID)).willReturn(true);

        // when & then
        assertThat(service.remindIfDueToday(ORDER_ID, NOW)).isFalse();
        thenNothingEnqueued();
    }

    @Test
    void remindIfDueToday_주문이나주문자가없음_적재하지않음() {
        // given
        given(orderRepository.findByIdForUpdate(1L)).willReturn(Optional.empty());
        givenOrder(OrderStatus.PENDING_DEPOSIT, DEADLINE);
        given(orderBuyerRepository.findById(ORDER_ID)).willReturn(Optional.empty());

        // when & then
        assertThat(service.remindIfDueToday(1L, NOW)).isFalse();
        assertThat(service.remindIfDueToday(ORDER_ID, NOW)).isFalse();
        thenNothingEnqueued();
    }

    private void thenNothingEnqueued() {
        then(mailOutboxService).should(never()).enqueueDepositReminder(any(), any(), any(), any(), any(), any());
    }

    private void givenOrder(OrderStatus status, LocalDateTime deadline) {
        given(orderRepository.findByIdForUpdate(ORDER_ID)).willReturn(Optional.of(new Order(
                ORDER_NO, null, null, 1L, status, 1000, 0, 1000, deadline, "홍길동",
                true, NOW, true, NOW, true, NOW
        )));
    }
}
