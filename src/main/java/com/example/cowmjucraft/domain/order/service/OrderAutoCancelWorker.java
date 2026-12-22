package com.example.cowmjucraft.domain.order.service;

import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 입금 기한이 지난 주문을 하루 한 번 취소한다.
 *
 * <p>기한(다음 날 23:59:59) 직후가 아니라 아침에 돈다. 자정 직전에 입금한 주문을
 * 관리자가 확인할 시간을 두기 위해서다.
 *
 * <p>주문을 되돌릴 수 없게 바꾸는 작업이라 기본값은 꺼져 있다.
 * {@code app.order-auto-cancel.enabled=true}로 켠다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.order-auto-cancel.enabled", havingValue = "true")
public class OrderAutoCancelWorker {

    /** 하한을 설정하지 않았을 때 쓰는 값 — 사실상 "모든 주문". */
    private static final LocalDateTime NO_LOWER_BOUND = LocalDateTime.of(1970, 1, 1, 0, 0);

    private final OrderAutoCancelService orderAutoCancelService;

    /** 입금 기한이 이 시각 이후인 주문만 취소한다. 비워 두면 기한이 지난 주문 전부가 대상이다. */
    @Value("${app.order-auto-cancel.deadline-from:}")
    private String deadlineFrom;

    @Scheduled(cron = "${app.order-auto-cancel.cron:0 0 9 * * *}", zone = "Asia/Seoul")
    public void cancelExpiredOrders() {
        LocalDateTime now = LocalDateTime.now();
        List<Long> orderIds = orderAutoCancelService.findExpiredOrderIds(now, resolveDeadlineFrom());

        int canceled = 0;
        int failed = 0;
        for (Long orderId : orderIds) {
            try {
                if (orderAutoCancelService.cancelIfExpired(orderId, now)) {
                    canceled++;
                }
            } catch (RuntimeException exception) {
                failed++;
                log.error("입금 기한 초과 자동 취소 실패: orderId={}", orderId, exception);
            }
        }

        if (!orderIds.isEmpty()) {
            log.info("입금 기한 초과 자동 취소: 대상={}, 취소={}, 실패={}", orderIds.size(), canceled, failed);
        }
    }

    private LocalDateTime resolveDeadlineFrom() {
        if (deadlineFrom == null || deadlineFrom.isBlank()) {
            return NO_LOWER_BOUND;
        }
        return LocalDateTime.parse(deadlineFrom.trim());
    }
}
