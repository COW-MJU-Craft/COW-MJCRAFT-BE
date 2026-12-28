package com.example.cowmjucraft.domain.order.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class OrderDepositReminderWorkerTest {

    @Mock
    private OrderDepositReminderService orderDepositReminderService;
    @InjectMocks
    private OrderDepositReminderWorker worker;

    @Test
    void remindOrdersDueToday_한건이실패해도_나머지주문을계속처리한다() {
        // given
        given(orderDepositReminderService.findDueTodayOrderIds(any())).willReturn(List.of(1L, 2L));
        given(orderDepositReminderService.remindIfDueToday(eq(1L), any()))
                .willThrow(new IllegalStateException("잠금 대기 초과"));
        given(orderDepositReminderService.remindIfDueToday(eq(2L), any())).willReturn(true);

        // when
        worker.remindOrdersDueToday();

        // then
        then(orderDepositReminderService).should().remindIfDueToday(eq(2L), any());
    }
}
