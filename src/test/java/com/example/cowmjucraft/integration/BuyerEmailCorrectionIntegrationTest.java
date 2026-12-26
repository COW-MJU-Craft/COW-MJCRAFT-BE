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
import com.example.cowmjucraft.domain.order.entity.OrderBuyerType;
import com.example.cowmjucraft.domain.order.entity.OrderFulfillmentMethod;
import com.example.cowmjucraft.domain.order.entity.OrderPolicy;
import com.example.cowmjucraft.domain.order.repository.MailOutboxRepository;
import com.example.cowmjucraft.domain.order.repository.OrderBuyerRepository;
import com.example.cowmjucraft.domain.order.repository.OrderPolicyRepository;
import com.example.cowmjucraft.domain.order.service.AdminOrderBuyerEmailService;
import com.example.cowmjucraft.domain.order.service.AdminOrderPaymentService;
import com.example.cowmjucraft.domain.order.service.OrderCreateService;
import com.example.cowmjucraft.domain.project.entity.Project;
import com.example.cowmjucraft.domain.project.entity.ProjectCategory;
import com.example.cowmjucraft.domain.project.entity.ProjectStatus;
import com.example.cowmjucraft.domain.project.repository.ProjectRepository;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * 이슈 #212 — 주문자 이메일 정정이 메일 대기열의 유니크 제약
 * {@code (event_type, aggregate_id, aggregate_version)}과 충돌하지 않는지 실제 DB 제약으로 확인한다.
 *
 * <p>단위 테스트는 {@code MailOutboxService}를 mock으로 대체해 이 제약을 거치지 않는다.
 */
@SpringBootTest
class BuyerEmailCorrectionIntegrationTest {

    @Autowired
    private AdminOrderBuyerEmailService adminOrderBuyerEmailService;
    @Autowired
    private AdminOrderPaymentService adminOrderPaymentService;
    @Autowired
    private OrderCreateService orderCreateService;
    @Autowired
    private OrderBuyerRepository orderBuyerRepository;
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
    void correctBuyerEmail_주문생성직후정정_안내메일이다음버전으로적재된다() {
        // given — 주문 생성 시 안내 메일이 버전 1로 이미 적재돼 있다
        Long orderId = createOrder();
        String corrected = uniqueEmail();

        // when
        adminOrderBuyerEmailService.correctBuyerEmail(orderId, corrected);

        // then — 정정이 롤백되지 않고, 정정된 주소로 버전 2가 쌓인다
        assertThat(orderBuyerRepository.findById(orderId).orElseThrow().getEmail()).isEqualTo(corrected);
        List<MailOutbox> viewLinks = outboxes(orderId, MailOutboxEventType.ORDER_VIEW_LINK);
        assertThat(viewLinks).extracting(MailOutbox::getAggregateVersion).containsExactly(1L, 2L);
        assertThat(viewLinks.getLast().getRecipient()).isEqualTo(corrected);
    }

    @Test
    void correctBuyerEmail_같은주문을두번연속정정_모두성공한다() {
        // given
        Long orderId = createOrder();
        String first = uniqueEmail();
        String second = uniqueEmail();

        // when
        adminOrderBuyerEmailService.correctBuyerEmail(orderId, first);
        adminOrderBuyerEmailService.correctBuyerEmail(orderId, second);

        // then
        assertThat(orderBuyerRepository.findById(orderId).orElseThrow().getEmail()).isEqualTo(second);
        List<MailOutbox> viewLinks = outboxes(orderId, MailOutboxEventType.ORDER_VIEW_LINK);
        assertThat(viewLinks).extracting(MailOutbox::getAggregateVersion).containsExactly(1L, 2L, 3L);
        assertThat(viewLinks).extracting(MailOutbox::getRecipient).endsWith(first, second);
    }

    @Test
    void correctBuyerEmail_다른종류메일이있어도_종류별로버전을따로센다() {
        // given — 입금 확인 메일(PAID_CONFIRMED 버전 1)이 같은 주문에 쌓여 있다
        Long orderId = createOrder();
        adminOrderPaymentService.confirmPaid(orderId);

        // when
        adminOrderBuyerEmailService.correctBuyerEmail(orderId, uniqueEmail());

        // then — 안내 메일만 2로 올라가고 입금 확인 메일은 1 그대로다
        assertThat(outboxes(orderId, MailOutboxEventType.ORDER_VIEW_LINK))
                .extracting(MailOutbox::getAggregateVersion).containsExactly(1L, 2L);
        assertThat(outboxes(orderId, MailOutboxEventType.PAID_CONFIRMED))
                .extracting(MailOutbox::getAggregateVersion).containsExactly(1L);
    }

    private List<MailOutbox> outboxes(Long orderId, MailOutboxEventType eventType) {
        return mailOutboxRepository.findAll().stream()
                .filter(outbox -> outbox.getAggregateId().equals(orderId) && outbox.getEventType() == eventType)
                .sorted(Comparator.comparingLong(MailOutbox::getAggregateVersion))
                .toList();
    }

    private String uniqueEmail() {
        return "corrected-" + UUID.randomUUID() + "@example.com";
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
                        "typo-" + UUID.randomUUID() + "@example.com"
                ),
                new OrderCreateFulfillmentRequestDto(
                        OrderFulfillmentMethod.PICKUP, "홍길동", "010-1234-5678", true,
                        null, null, null, null
                )
        )).orderId();
    }
}
