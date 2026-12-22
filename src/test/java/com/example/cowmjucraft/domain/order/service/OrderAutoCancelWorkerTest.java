package com.example.cowmjucraft.domain.order.service;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;

import java.time.LocalDateTime;
import java.util.List;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

@ExtendWith(MockitoExtension.class)
class OrderAutoCancelWorkerTest {

    @Mock
    private OrderAutoCancelService orderAutoCancelService;

    private OrderAutoCancelWorker worker;

    @BeforeEach
    void setUp() {
        worker = new OrderAutoCancelWorker(orderAutoCancelService);
    }

    @Test
    void cancelExpiredOrders_한건이실패해도_나머지주문을계속처리한다() {
        // given
        ReflectionTestUtils.setField(worker, "deadlineFrom", "");
        given(orderAutoCancelService.findExpiredOrderIds(any(), any())).willReturn(List.of(1L, 2L, 3L));
        given(orderAutoCancelService.cancelIfExpired(eq(1L), any())).willReturn(true);
        given(orderAutoCancelService.cancelIfExpired(eq(2L), any())).willThrow(new IllegalStateException("잠금 대기 초과"));
        given(orderAutoCancelService.cancelIfExpired(eq(3L), any())).willReturn(true);

        // when
        worker.cancelExpiredOrders();

        // then
        then(orderAutoCancelService).should().cancelIfExpired(eq(3L), any());
    }

    @Test
    void cancelExpiredOrders_하한을설정하면_그시각이후기한인주문만찾는다() {
        // given — 기능을 켜기 전부터 기한이 지나 있던 주문은 대상에서 뺀다
        ReflectionTestUtils.setField(worker, "deadlineFrom", " 2026-12-24T00:00:00 ");
        given(orderAutoCancelService.findExpiredOrderIds(any(), any())).willReturn(List.of());

        // when
        worker.cancelExpiredOrders();

        // then
        then(orderAutoCancelService).should()
                .findExpiredOrderIds(any(), eq(LocalDateTime.of(2026, 12, 24, 0, 0)));
    }

    @Test
    void cancelExpiredOrders_하한을비워두면_기한지난주문전부를찾는다() {
        // given
        ReflectionTestUtils.setField(worker, "deadlineFrom", null);
        given(orderAutoCancelService.findExpiredOrderIds(any(), any())).willReturn(List.of());

        // when
        worker.cancelExpiredOrders();

        // then
        then(orderAutoCancelService).should()
                .findExpiredOrderIds(any(), eq(LocalDateTime.of(1970, 1, 1, 0, 0)));
    }
}
