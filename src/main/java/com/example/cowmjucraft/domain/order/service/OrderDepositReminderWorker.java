package com.example.cowmjucraft.domain.order.service;

import java.time.LocalDateTime;
import java.util.List;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * 입금 기한이 오늘인 주문에 매일 오전 한 번 입금 안내 메일을 적재한다.
 *
 * <p>{@code app.deposit-reminder.enabled=false}로 끌 수 있다.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.deposit-reminder.enabled", havingValue = "true", matchIfMissing = true)
public class OrderDepositReminderWorker {

    private final OrderDepositReminderService orderDepositReminderService;

    @Scheduled(cron = "${app.deposit-reminder.cron:0 0 10 * * *}", zone = "Asia/Seoul")
    public void remindOrdersDueToday() {
        LocalDateTime now = LocalDateTime.now();
        List<Long> orderIds = orderDepositReminderService.findDueTodayOrderIds(now);

        int enqueued = 0;
        int failed = 0;
        for (Long orderId : orderIds) {
            try {
                if (orderDepositReminderService.remindIfDueToday(orderId, now)) {
                    enqueued++;
                }
            } catch (RuntimeException exception) {
                failed++;
                log.error("입금 안내 메일 적재 실패: orderId={}", orderId, exception);
            }
        }

        if (!orderIds.isEmpty()) {
            log.info("입금 안내 메일 적재: 대상={}, 적재={}, 실패={}", orderIds.size(), enqueued, failed);
        }
    }
}
