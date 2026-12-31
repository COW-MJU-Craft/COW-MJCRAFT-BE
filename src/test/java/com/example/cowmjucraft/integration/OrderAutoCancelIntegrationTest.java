package com.example.cowmjucraft.integration;

import static org.assertj.core.api.Assertions.assertThat;

import com.example.cowmjucraft.domain.item.entity.ItemSaleType;
import com.example.cowmjucraft.domain.item.entity.ItemStatus;
import com.example.cowmjucraft.domain.item.entity.ItemType;
import com.example.cowmjucraft.domain.item.entity.ProjectItem;
import com.example.cowmjucraft.domain.item.repository.ProjectItemRepository;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateBuyerRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateFulfillmentRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateItemRequestDto;
import com.example.cowmjucraft.domain.order.dto.request.OrderCreateRequestDto;
import com.example.cowmjucraft.domain.order.entity.MailOutbox;
import com.example.cowmjucraft.domain.order.entity.MailOutboxEventType;
import com.example.cowmjucraft.domain.order.entity.Order;
import com.example.cowmjucraft.domain.order.entity.OrderBuyerType;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderPolicy;
import com.example.cowmjucraft.domain.order.entity.OrderStatus;
import com.example.cowmjucraft.domain.order.repository.MailOutboxRepository;
import com.example.cowmjucraft.domain.order.repository.OrderPolicyRepository;
import com.example.cowmjucraft.domain.order.repository.OrderRepository;
import com.example.cowmjucraft.domain.order.service.AdminOrderPaymentService;
import com.example.cowmjucraft.domain.order.service.OrderAutoCancelService;
import com.example.cowmjucraft.domain.order.service.OrderCreateService;
import com.example.cowmjucraft.domain.order.service.OrderDepositReminderService;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.domain.project.entity.ProjectCategory;
import com.example.cowmjucraft.domain.project.entity.ProjectStatus;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 이슈 #232 — 입금 기한이 지난 주문만 골라 취소하는지 실제 DB에서 확인한다.
 */
@SpringBootTest
class OrderAutoCancelIntegrationTest {

    @Autowired
    private OrderAutoCancelService orderAutoCancelService;
    @Autowired
    private OrderDepositReminderService orderDepositReminderService;
    @Autowired
    private OrderCreateService orderCreateService;
    @Autowired
    private AdminOrderPaymentService adminOrderPaymentService;
    @Autowired
    private OrderRepository orderRepository;
    @Autowired
    private OrderPolicyRepository orderPolicyRepository;
    @Autowired
    private MailOutboxRepository mailOutboxRepository;
    @Autowired
    private ProjectRepository projectRepository;
    @Autowired
    private ProjectItemRepository projectItemRepository;

    @BeforeEach
    void ensureOrderPolicy() {
        if (orderPolicyRepository.findFirstByOrderByIdAsc().isEmpty()) {
            orderPolicyRepository.save(new OrderPolicy(3000));
        }
    }

    @Test
    void 기한지난입금대기주문만_취소되고_입금확인된주문과기한남은주문은그대로다() {
        // given — 주문 세 건. 입금 기한은 모두 내일 23:59:59
        Long pendingId = createOrder();
        Long paidId = createOrder();
        Long anotherPendingId = createOrder();
        adminOrderPaymentService.confirmPaid(paidId);
        LocalDateTime deadline = orderRepository.findById(pendingId).orElseThrow().getDepositDeadline();
        LocalDateTime noLowerBound = LocalDateTime.of(1970, 1, 1, 0, 0);

        // when — 기한 전에는 아무것도 대상이 아니다
        List<Long> beforeDeadline = orderAutoCancelService.findExpiredOrderIds(deadline.minusSeconds(1), noLowerBound);

        // then
        assertThat(beforeDeadline).doesNotContain(pendingId, paidId, anotherPendingId);

        // when — 기한 다음 날 아침
        LocalDateTime morningAfter = deadline.plusHours(9);
        List<Long> expired = orderAutoCancelService.findExpiredOrderIds(morningAfter, noLowerBound);

        // then — 입금 대기 주문만 대상이고, 입금 확인된 주문은 빠진다
        assertThat(expired).contains(pendingId, anotherPendingId).doesNotContain(paidId);

        // when
        boolean canceled = orderAutoCancelService.cancelIfExpired(pendingId, morningAfter);

        // then — 주문은 남아 있고 취소 상태·사유가 기록되며, 취소 메일이 대기열에 들어간다
        Order order = orderRepository.findById(pendingId).orElseThrow();
        assertThat(canceled).isTrue();
        assertThat(order.getStatus()).isEqualTo(OrderStatus.CANCELED);
        assertThat(order.getCancelReason()).isEqualTo(OrderAutoCancelService.AUTO_CANCEL_REASON);
        assertThat(order.getCanceledAt()).isNotNull();
        assertThat(mailOutboxRepository.findAll())
                .filteredOn(outbox -> outbox.getOrderNo().equals(order.getOrderNo()))
                .extracting(MailOutbox::getEventType)
                .contains(MailOutboxEventType.CANCELED);

        // then — 이미 취소된 주문은 다시 대상이 되지 않는다
        assertThat(orderAutoCancelService.findExpiredOrderIds(morningAfter, noLowerBound)).doesNotContain(pendingId);
        assertThat(orderAutoCancelService.cancelIfExpired(pendingId, morningAfter)).isFalse();
    }

    @Test
    void 하한이후기한인주문만_대상이된다() {
        // given
        Long orderId = createOrder();
        LocalDateTime deadline = orderRepository.findById(orderId).orElseThrow().getDepositDeadline();
        LocalDateTime morningAfter = deadline.plusHours(9);

        // when & then — 하한이 기한보다 뒤면 제외, 기한과 같거나 앞이면 포함
        assertThat(orderAutoCancelService.findExpiredOrderIds(morningAfter, deadline.plusSeconds(1)))
                .doesNotContain(orderId);
        assertThat(orderAutoCancelService.findExpiredOrderIds(morningAfter, deadline)).contains(orderId);
    }

    @Test
    void 입금기한당일_입금대기주문에만_안내메일을한번적재한다() {
        // given
        Long pendingId = createOrder();
        Long paidId = createOrder();
        adminOrderPaymentService.confirmPaid(paidId);
        LocalDateTime deadline = orderRepository.findById(pendingId).orElseThrow().getDepositDeadline();
        LocalDateTime morning = deadline.toLocalDate().atTime(10, 0);

        // when & then — 하루 전에는 대상이 아니다
        assertThat(orderDepositReminderService.findDueTodayOrderIds(morning.minusDays(1))).doesNotContain(pendingId);
        assertThat(orderDepositReminderService.findDueTodayOrderIds(morning)).contains(pendingId).doesNotContain(paidId);

        // when — 같은 날 두 번 실행돼도
        boolean first = orderDepositReminderService.remindIfDueToday(pendingId, morning);
        boolean second = orderDepositReminderService.remindIfDueToday(pendingId, morning);

        // then
        assertThat(first).isTrue();
        assertThat(second).isFalse();
        assertThat(mailOutboxRepository.findAll())
                .filteredOn(outbox -> outbox.getEventType() == MailOutboxEventType.DEPOSIT_REMINDER)
                .filteredOn(outbox -> outbox.getAggregateId().equals(pendingId))
                .singleElement()
                .satisfies(outbox -> assertThat(outbox.getDepositDeadline()).isEqualTo(deadline));
    }

    private Long createOrder() {
        Project project = projectRepository.save(new Project(
                "테스트 프로젝트", "요약", "설명", "thumb.png", List.of(),
                LocalDate.now().plusDays(7), ProjectStatus.OPEN, ProjectCategory.GOODS
        ));
        ProjectItem item = projectItemRepository.save(new ProjectItem(
                project, "테스트 상품", "요약", "설명", 1000,
                ItemSaleType.NORMAL, ItemStatus.OPEN, ItemType.PHYSICAL, "thumb.png",
                null, null, null, 10
        ));
        return orderCreateService.createOrder(new OrderCreateRequestDto(
                null,
                null,
                "홍길동",
                true,
                true,
                true,
                List.of(new OrderCreateItemRequestDto(item.getId(), 1, null)),
                new OrderCreateBuyerRequestDto(
                        OrderBuyerType.EXTERNAL, null, "홍길동", null, null,
                        "010-1234-5678", "국민", "000-00-000000", null,
                        "auto-" + UUID.randomUUID() + "@example.com"
                ),
                new OrderCreateFulfillmentRequestDto(
                        OrderFulfillmentMethod.PICKUP, "홍길동", "010-1234-5678", true,
                        null, null, null, null
                )
        )).orderId();
    }
}
